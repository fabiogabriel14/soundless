package com.soundless.app.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.soundless.app.core.Camera
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.MotionPlan
import com.soundless.app.core.MotionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Máscara da pessoa em cada instante do vídeo, para o efeito "texto atrás de você".
 * Calculada no aparelho (ML Kit, segmentação de pessoa) uma vez por vídeo e guardada em
 * arquivo: ~8 máscaras por segundo em baixa resolução; entre duas máscaras, mistura.
 */
class PersonMaskFile(private val file: File) {
    val width: Int
    val height: Int
    val stepMs: Int
    val count: Int
    private val raf = RandomAccessFile(file, "r")
    private val frameBytes: Int
    private val a: ByteArray
    private val b: ByteArray
    private var bmp: Bitmap? = null
    private var buf: ByteBuffer? = null
    private var lastMs = Long.MIN_VALUE

    init {
        DataInputStream(file.inputStream().buffered()).use { d ->
            require(d.readInt() == MAGIC)
            width = d.readInt(); height = d.readInt(); stepMs = d.readInt(); count = d.readInt()
        }
        frameBytes = width * height
        a = ByteArray(frameBytes)
        b = ByteArray(frameBytes)
    }

    /** Máscara (ALPHA_8, alfa = pessoa) no instante [ms] do original; reaproveita o mesmo bitmap. */
    @Synchronized
    fun at(ms: Long): Bitmap? {
        if (count == 0) return null
        val bm = bmp ?: Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8).also {
            bmp = it
            buf = ByteBuffer.allocate(it.rowBytes * height)
        }
        val key = ms / 15
        if (key == lastMs) return bm
        lastMs = key
        val pos = ms.toFloat() / stepMs
        val i0 = pos.toInt().coerceIn(0, count - 1)
        val i1 = (i0 + 1).coerceAtMost(count - 1)
        val f = (pos - i0).coerceIn(0f, 1f)
        read(i0, a)
        if (i1 != i0 && f > 0.02f) {
            read(i1, b)
            val k = (f * 256).toInt()
            for (j in 0 until frameBytes) a[j] = (((a[j].toInt() and 0xFF) * (256 - k) + (b[j].toInt() and 0xFF) * k) shr 8).toByte()
        }
        val bb = buf!!
        bb.clear()
        val row = bm.rowBytes
        for (y in 0 until height) {
            bb.position(y * row)
            bb.put(a, y * width, width)
        }
        bb.rewind()
        bm.copyPixelsFromBuffer(bb)
        return bm
    }

    private fun read(i: Int, into: ByteArray) {
        raf.seek(HEADER + i.toLong() * frameBytes)
        raf.readFully(into)
    }

    fun close() = runCatching { raf.close() }

    companion object {
        const val MAGIC = 0x504D534B // "PMSK"
        const val HEADER = 20L
    }
}

/** Máscara pronta para desenhar: bitmap + matriz (pixels da máscara → pixels do quadro). */
class BehindMask(val bitmap: Bitmap, val matrix: Matrix)

object PersonMasks {
    private const val LONG_SIDE = 192
    private const val STEP_MS = 125 // 8 por segundo

    fun fileFor(context: Context, media: MediaInfo): File {
        val key = MessageDigest.getInstance("SHA-1").digest("v1|${media.uri}|${media.sizeBytes}|${media.durationMs}".toByteArray())
            .joinToString("") { "%02x".format(it) }.take(24)
        return File(File(context.filesDir, "masks").apply { mkdirs() }, "$key.pmsk")
    }

    /**
     * Matriz que leva a máscara (espaço do vídeo exibido) ao quadro de saída de [w]x[h],
     * aplicando o mesmo enquadramento/zoom da câmera virtual quando há.
     */
    fun matrix(mw: Int, mh: Int, w: Int, h: Int, srcAspect: Float, dstAspect: Float?, plan: MotionPlan?, sourceMs: Long): Matrix {
        val inM = Matrix().apply { setValues(floatArrayOf(2f / mw, 0f, -1f, 0f, -2f / mh, 1f, 0f, 0f, 1f)) }
        if (plan != null || dstAspect != null) {
            val st = MotionState()
            plan?.at(sourceMs, st)
            val m = FloatArray(9)
            Camera.matrix(srcAspect, dstAspect, st, m)
            inM.postConcat(Matrix().apply { setValues(m) })
        }
        inM.postConcat(Matrix().apply { setValues(floatArrayOf(w / 2f, 0f, w / 2f, 0f, -h / 2f, h / 2f, 0f, 0f, 1f)) })
        return inM
    }

    /**
     * Calcula as máscaras do vídeo todo: decodifica na sequência (rápido, pelo hardware),
     * reduz cada quadro usado para ~256 px e roda a segmentação de pessoa.
     */
    suspend fun compute(context: Context, media: MediaInfo, out: File, onProgress: (Float) -> Unit) = HeavyWork.mutex.withLock {
        kotlinx.coroutines.withContext(Dispatchers.Default) { computeLocked(context, media, out, onProgress) }
    }

    private suspend fun computeLocked(context: Context, media: MediaInfo, out: File, onProgress: (Float) -> Unit) {
        val dw = media.displayWidth.coerceAtLeast(2)
        val dh = media.displayHeight.coerceAtLeast(2)
        val mw: Int
        val mh: Int
        if (dw >= dh) { mw = LONG_SIDE; mh = (LONG_SIDE * dh / dw).coerceAtLeast(16) } else { mh = LONG_SIDE; mw = (LONG_SIDE * dw / dh).coerceAtLeast(16) }
        // entrada da segmentação: ~256 px no lado maior
        val iw = if (dw >= dh) 256 else (256 * dw / dh)
        val ih = if (dw >= dh) (256 * dh / dw) else 256
        val total = (media.durationMs / STEP_MS).toInt() + 1
        val part = File(out.parentFile, out.name + ".part")
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.STREAM_MODE).enableRawSizeMask().build(),
        )
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        val pixels = IntArray(iw * ih)
        val small = Bitmap.createBitmap(iw, ih, Bitmap.Config.ARGB_8888)
        val maskBytes = ByteArray(mw * mh)
        var written = 0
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
            DataOutputStream(part.outputStream().buffered(1 shl 16)).use { o ->
                o.writeInt(PersonMaskFile.MAGIC); o.writeInt(mw); o.writeInt(mh); o.writeInt(STEP_MS); o.writeInt(total)
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var nextMs = 0L
                var lastMask: ByteArray? = null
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
                        if (ms >= nextMs && info.size > 0) {
                            val img = c.getOutputImage(oi)
                            if (img != null) {
                                yuvToSmall(img, media.rotation, iw, ih, pixels)
                                img.close()
                                small.setPixels(pixels, 0, iw, 0, 0, iw, ih)
                                val seg = runCatching { Tasks.await(segmenter.process(InputImage.fromBitmap(small, 0))) }.getOrNull()
                                if (seg != null) {
                                    resample(seg.buffer, seg.width, seg.height, mw, mh, maskBytes)
                                    lastMask = maskBytes.copyOf()
                                }
                            }
                            // um quadro de máscara para cada passo até este instante
                            while (nextMs <= ms && written < total) {
                                o.write(lastMask ?: ByteArray(mw * mh))
                                written++
                                nextMs += STEP_MS
                            }
                            onProgress(written.toFloat() / total)
                        }
                        c.releaseOutputBuffer(oi, false)
                        if (eos) break
                    }
                }
                // completa até o fim (vídeo com áudio mais longo que a imagem)
                while (written < total) { o.write(lastMask ?: ByteArray(mw * mh)); written++ }
            }
            part.renameTo(out)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
            runCatching { segmenter.close() }
            small.recycle()
            if (part.exists()) part.delete()
        }
    }

    /** Converte o quadro YUV em RGB pequeno, já na orientação de exibição. */
    private fun yuvToSmall(img: android.media.Image, rotation: Int, iw: Int, ih: Int, out: IntArray) {
        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        val yB = yP.buffer; val uB = uP.buffer; val vB = vP.buffer
        val fw = img.width; val fh = img.height
        val rot = ((rotation % 360) + 360) % 360
        for (y in 0 until ih) for (x in 0 until iw) {
            // ponto (x, y) da imagem exibida → ponto no quadro decodificado
            val nx = (x + 0.5f) / iw
            val ny = (y + 0.5f) / ih
            val (sx, sy) = when (rot) {
                90 -> ny to (1f - nx)
                180 -> (1f - nx) to (1f - ny)
                270 -> (1f - ny) to nx
                else -> nx to ny
            }
            val px = (sx * fw).toInt().coerceIn(0, fw - 1)
            val py = (sy * fh).toInt().coerceIn(0, fh - 1)
            val yy = (yB.get(py * yP.rowStride + px * yP.pixelStride).toInt() and 0xFF) - 16
            val ci = (py / 2) * uP.rowStride + (px / 2) * uP.pixelStride
            val u = (uB.get(ci).toInt() and 0xFF) - 128
            val v = (vB.get((py / 2) * vP.rowStride + (px / 2) * vP.pixelStride).toInt() and 0xFF) - 128
            val c = 1.164f * yy
            val r = (c + 1.596f * v).toInt().coerceIn(0, 255)
            val g = (c - 0.392f * u - 0.813f * v).toInt().coerceIn(0, 255)
            val b = (c + 2.017f * u).toInt().coerceIn(0, 255)
            out[y * iw + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    /** Máscara da segmentação (floats) → bytes do tamanho da nossa máscara, com borda suave. */
    private fun resample(src: ByteBuffer, sw: Int, sh: Int, mw: Int, mh: Int, out: ByteArray) {
        val fb = src.asFloatBuffer()
        for (y in 0 until mh) for (x in 0 until mw) {
            val fx = (x + 0.5f) / mw * sw - 0.5f
            val fy = (y + 0.5f) / mh * sh - 0.5f
            val x0 = fx.toInt().coerceIn(0, sw - 1); val y0 = fy.toInt().coerceIn(0, sh - 1)
            val x1 = (x0 + 1).coerceAtMost(sw - 1); val y1 = (y0 + 1).coerceAtMost(sh - 1)
            val tx = (fx - x0).coerceIn(0f, 1f); val ty = (fy - y0).coerceIn(0f, 1f)
            val v = (fb.get(y0 * sw + x0) * (1 - tx) + fb.get(y0 * sw + x1) * tx) * (1 - ty) +
                (fb.get(y1 * sw + x0) * (1 - tx) + fb.get(y1 * sw + x1) * tx) * ty
            // limiar suave: borda limpa sem serrilhado
            val k = ((v - 0.35f) / 0.4f).coerceIn(0f, 1f)
            out[y * mw + x] = (k * k * (3 - 2 * k) * 255).toInt().toByte()
        }
    }
}

/** Estado do cálculo da máscara para o vídeo aberto. */
sealed interface MaskState {
    data object None : MaskState
    data class Running(val progress: Float) : MaskState
    data class Ready(val file: PersonMaskFile) : MaskState
    data class Failed(val message: String) : MaskState
}

/** Calcula/abre a máscara do vídeo atual (compartilhado entre prévia e exportação). */
class PersonMaskService(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<MaskState>(MaskState.None)
    val state: StateFlow<MaskState> = _state.asStateFlow()
    private var media: MediaInfo? = null
    private var job: Job? = null

    /** Troca de vídeo: abre a máscara se já existir. */
    @Synchronized
    fun attach(m: MediaInfo?) {
        if (m?.uri == media?.uri) return
        job?.cancel()
        (state.value as? MaskState.Ready)?.file?.close()
        media = m
        _state.value = if (m != null && m.hasVideo) PersonMasks.fileFor(context, m).takeIf { it.exists() }
            ?.let { f -> runCatching { MaskState.Ready(PersonMaskFile(f)) }.getOrNull() } ?: MaskState.None else MaskState.None
    }

    /** Garante a máscara (calcula em segundo plano se preciso). */
    @Synchronized
    fun ensure() {
        val m = media ?: return
        if (!m.hasVideo || state.value is MaskState.Ready || state.value is MaskState.Running) return
        val f = PersonMasks.fileFor(context, m)
        _state.value = MaskState.Running(0f)
        job = scope.launch {
            val r = runCatching {
                PersonMasks.compute(context, m, f) { p -> _state.value = MaskState.Running(p) }
                PersonMaskFile(f)
            }
            _state.value = r.fold({ MaskState.Ready(it) }, { MaskState.Failed(it.message ?: "Não consegui analisar o vídeo.") })
        }
    }

    /** Para a exportação: espera a máscara ficar pronta (calcula se preciso). */
    suspend fun await(m: MediaInfo, onProgress: (Float) -> Unit): PersonMaskFile? {
        val f = PersonMasks.fileFor(context, m)
        if (!f.exists()) runCatching { PersonMasks.compute(context, m, f, onProgress) }
        return runCatching { PersonMaskFile(f) }.getOrNull()
    }
}
