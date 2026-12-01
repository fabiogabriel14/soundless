package com.soundless.app.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.StabTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.exp

/**
 * Estabilização feita no aparelho: mede o tremido quadro a quadro (casamento de blocos no
 * vídeo reduzido), traça o caminho suave que a câmera "deveria" ter feito e guarda, para
 * cada instante, quanto deslocar a imagem. A prévia e a exportação aplicam a correção com
 * uma leve aproximação, para a borda nunca aparecer.
 */
object Stabilizer {
    private const val STEP_MS = 33
    private const val MAGIC = 0x53544142 // "STAB"
    /** Quanto a imagem pode andar para corrigir (fração do quadro em cada lado). */
    private const val MARGIN = 0.05f
    val ZOOM = 1f / (1f - 2f * MARGIN)

    fun fileFor(context: Context, media: MediaInfo): File {
        val key = MessageDigest.getInstance("SHA-1").digest("stab1|${media.uri}|${media.sizeBytes}|${media.durationMs}".toByteArray())
            .joinToString("") { "%02x".format(it) }.take(24)
        return File(File(context.filesDir, "stab").apply { mkdirs() }, "$key.stab")
    }

    fun load(f: File): StabTrack? = runCatching {
        DataInputStream(f.inputStream().buffered()).use { i ->
            if (i.readInt() != MAGIC) return@use null
            val step = i.readInt(); val n = i.readInt()
            StabTrack(step, FloatArray(n * 2) { i.readFloat() }, ZOOM)
        }
    }.getOrNull()

    suspend fun compute(context: Context, media: MediaInfo, out: File, onProgress: (Float) -> Unit): StabTrack = HeavyWork.mutex.withLock {
        withContext(Dispatchers.Default) { computeLocked(context, media, out, onProgress) }
    }

    private suspend fun computeLocked(context: Context, media: MediaInfo, out: File, onProgress: (Float) -> Unit): StabTrack {
        val dw = media.displayWidth.coerceAtLeast(2)
        val dh = media.displayHeight.coerceAtLeast(2)
        val iw = if (dw >= dh) 192 else (192 * dw / dh).coerceAtLeast(32)
        val ih = if (dw >= dh) (192 * dh / dw).coerceAtLeast(32) else 192
        val total = (media.durationMs / STEP_MS).toInt() + 1
        val raw = FloatArray(total * 2)
        val pixels = IntArray(iw * ih)
        val mot = SceneMotion(iw, ih)
        var tx = 0f; var ty = 0f
        var written = 0
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, media.uri, null)
            val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var nextMs = 0L
            while (written < total) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val ii = c.dequeueInputBuffer(5_000)
                    if (ii >= 0) {
                        val n = ex.readSampleData(c.getInputBuffer(ii)!!, 0)
                        if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val oi = c.dequeueOutputBuffer(info, 5_000)
                if (oi >= 0) {
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    val ms = info.presentationTimeUs / 1000
                    if (ms >= nextMs - STEP_MS / 2 && info.size > 0) {
                        val img = c.getOutputImage(oi)
                        if (img != null) {
                            PersonMasks.yuvToSmall(img, media.rotation, iw, ih, pixels)
                            img.close()
                            // passo grande demais (corte, cena nova) não é tremido: ignora
                            mot.feed(pixels, null, iw, ih)?.let { (dx, dy) -> if (abs(dx) < 0.08f && abs(dy) < 0.08f) { tx += dx; ty += dy } }
                        }
                        while (nextMs <= ms + STEP_MS / 2 && written < total) {
                            raw[written * 2] = tx; raw[written * 2 + 1] = ty
                            written++
                            nextMs += STEP_MS
                        }
                        onProgress(written.toFloat() / total)
                    }
                    c.releaseOutputBuffer(oi, false)
                    if (eos) break
                }
            }
            while (written < total) { raw[written * 2] = tx; raw[written * 2 + 1] = ty; written++ }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
        }
        // caminho suave (gaussiana de ~0,7 s) e a correção = suave − tremido, limitada à margem
        val smooth = gaussian(raw, total, sigma = 700f / STEP_MS)
        val corr = FloatArray(total * 2)
        for (i in 0 until total * 2) corr[i] = (smooth[i] - raw[i]).coerceIn(-MARGIN, MARGIN)
        val part = File(out.parentFile, out.name + ".part")
        DataOutputStream(part.outputStream().buffered()).use { o ->
            o.writeInt(MAGIC); o.writeInt(STEP_MS); o.writeInt(total); for (v in corr) o.writeFloat(v)
        }
        part.renameTo(out)
        return StabTrack(STEP_MS, corr, ZOOM)
    }

    private fun gaussian(t: FloatArray, n: Int, sigma: Float): FloatArray {
        val r = (sigma * 3).toInt().coerceAtLeast(1)
        val kernel = FloatArray(2 * r + 1) { i -> val x = (i - r).toFloat(); exp(-x * x / (2 * sigma * sigma)) }
        val out = FloatArray(n * 2)
        for (i in 0 until n) for (c in 0..1) {
            var s = 0f; var w = 0f
            for (j in -r..r) {
                val k = (i + j).coerceIn(0, n - 1)
                s += t[k * 2 + c] * kernel[j + r]; w += kernel[j + r]
            }
            out[i * 2 + c] = s / w
        }
        return out
    }
}
