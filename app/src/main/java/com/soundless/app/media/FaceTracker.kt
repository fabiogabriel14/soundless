package com.soundless.app.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.soundless.app.core.FaceSample
import com.soundless.app.core.FaceTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.hypot

/**
 * Encontra o rosto principal ao longo do vídeo com o detector do ML Kit (no aparelho).
 *
 * Leve: um quadro a cada ~0,7 s, para enquadrar e mirar os zooms.
 * Denso (câmera que segue / travar a cabeça): o vídeo é decodificado em sequência e o rosto é
 * procurado ~15 vezes por segundo, sempre a MESMA pessoa (o ML Kit dá um número a cada rosto),
 * com a posição e o tamanho do rosto.
 */
object FaceTracker {
    suspend fun track(context: Context, uri: Uri, range: LongRange, dense: Boolean = false, onProgress: (Float) -> Unit): FaceTrack? =
        HeavyWork.mutex.withLock {
            if (dense) runCatching { trackDense(context, uri, range, onProgress) }.getOrNull() ?: trackSparse(context, uri, range, true, onProgress)
            else trackSparse(context, uri, range, false, onProgress)
        }

    private fun detector(tracking: Boolean): FaceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.06f)
            .apply { if (tracking) enableTracking() }
            .build(),
    )

    /** Escolhe o rosto: o mesmo de antes (pelo número ou pela posição); senão, o maior. */
    private class Picker {
        var id: Int? = null
        var last: FaceSample? = null
        fun pick(faces: List<Face>, w: Float, h: Float, t: Long): FaceSample? {
            if (faces.isEmpty()) return null
            fun sample(f: Face): FaceSample {
                val b = f.boundingBox
                return FaceSample(
                    t,
                    (b.exactCenterX() / w).coerceIn(0f, 1f),
                    ((b.top + b.height() * 0.45f) / h).coerceIn(0f, 1f),
                    (b.height() / h).coerceIn(0.01f, 1f),
                )
            }
            val byId = id?.let { want -> faces.firstOrNull { it.trackingId == want } }
            val prev = last
            val f = byId
                ?: prev?.let { p -> faces.minByOrNull { val s = sample(it); hypot(s.x - p.x, s.y - p.y) }?.takeIf { val s = sample(it); hypot(s.x - p.x, s.y - p.y) < 0.25f } }
                ?: faces.maxBy { it.boundingBox.width() * it.boundingBox.height() }
            id = f.trackingId
            return sample(f).also { last = it }
        }
    }

    /** ~15 quadros por segundo, decodificando em sequência (bem mais rápido que buscar quadro a quadro). */
    private suspend fun trackDense(context: Context, uri: Uri, range: LongRange, onProgress: (Float) -> Unit): FaceTrack? = withContext(Dispatchers.IO) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        val det = detector(tracking = true)
        val picker = Picker()
        val samples = mutableListOf<Pair<Long, FaceSample?>>()
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?: return@withContext null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val rotation = if (fmt.containsKey("rotation-degrees")) fmt.getInteger("rotation-degrees") else rotationOf(context, uri)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            codec = MediaCodec.createDecoderByType(mime).apply { configure(fmt, null, null, 0); start() }
            ex.seekTo(range.first * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val info = MediaCodec.BufferInfo()
            val step = 66L // ~15 por segundo
            var next = range.first
            var inDone = false
            val len = (range.last - range.first).coerceAtLeast(1)
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!inDone) {
                    val ii = codec.dequeueInputBuffer(5_000)
                    if (ii >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(ii)!!, 0)
                        if (n < 0 || ex.sampleTime / 1000 > range.last + 200) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 5_000)
                if (oi >= 0) {
                    val t = info.presentationTimeUs / 1000
                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (!end && t >= next && t >= range.first && info.size > 0) {
                        val img = codec.getOutputImage(oi)
                        if (img != null) {
                            val (nv21, w, h) = grayNv21(img, 360)
                            img.close()
                            val input = InputImage.fromByteArray(nv21, w, h, rotation, InputImage.IMAGE_FORMAT_NV21)
                            val uw = if (rotation % 180 == 0) w.toFloat() else h.toFloat()
                            val uh = if (rotation % 180 == 0) h.toFloat() else w.toFloat()
                            val faces = runCatching { Tasks.await(det.process(input)) }.getOrNull().orEmpty()
                            samples += t to picker.pick(faces, uw, uh, t)
                            onProgress(((t - range.first).toFloat() / len).coerceIn(0f, 1f))
                        }
                        next = t + step
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if (end || t > range.last) break
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
            runCatching { det.close() }
        }
        if (samples.size < 4) return@withContext null
        FaceTrack.fromSamples(samples, precise = true)
    }

    /**
     * Só o brilho (Y), reduzido para ~[target] px no lado maior, em NV21 com cor neutra:
     * o detector de rosto trabalha em tons de cinza, e fica leve.
     */
    private fun grayNv21(img: android.media.Image, target: Int): Triple<ByteArray, Int, Int> {
        val yp = img.planes[0]
        val sw = img.width; val sh = img.height
        val f = maxOf(1, maxOf(sw, sh) / target)
        val w = (sw / f) and 1.inv()
        val h = (sh / f) and 1.inv()
        val out = ByteArray(w * h * 3 / 2)
        val buf = yp.buffer
        val rs = yp.rowStride; val ps = yp.pixelStride
        for (y in 0 until h) {
            val row = y * f * rs
            val o = y * w
            for (x in 0 until w) out[o + x] = buf.get(row + x * f * ps)
        }
        java.util.Arrays.fill(out, w * h, out.size, 128.toByte())
        return Triple(out, w, h)
    }

    private fun rotationOf(context: Context, uri: Uri): Int {
        val m = MediaMetadataRetriever()
        return try {
            m.setDataSource(context, uri)
            m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } catch (_: Exception) { 0 } finally { runCatching { m.release() } }
    }

    /** Leve (ou o plano B do denso): busca quadros soltos pelo MediaMetadataRetriever. */
    private suspend fun trackSparse(context: Context, uri: Uri, range: LongRange, dense: Boolean, onProgress: (Float) -> Unit): FaceTrack? = withContext(Dispatchers.IO) {
        val len = (range.last - range.first).coerceAtLeast(1)
        val step = if (dense) maxOf(200L, len / 1500) else maxOf(700L, len / 120)
        val det = detector(tracking = false)
        val mmr = MediaMetadataRetriever()
        val picker = Picker()
        val samples = mutableListOf<Pair<Long, FaceSample?>>()
        try {
            mmr.setDataSource(context, uri)
            var t = range.first
            while (t <= range.last) {
                currentCoroutineContext().ensureActive()
                val bmp = runCatching {
                    mmr.getScaledFrameAtTime(t * 1000, if (dense) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 360, 360)
                }.getOrNull()
                var found: FaceSample? = null
                if (bmp != null) {
                    val faces = runCatching { Tasks.await(det.process(InputImage.fromBitmap(bmp, 0))) }.getOrNull().orEmpty()
                    found = picker.pick(faces, bmp.width.toFloat(), bmp.height.toFloat(), t)
                    bmp.recycle()
                }
                samples += t to found
                onProgress(((t - range.first).toFloat() / len).coerceIn(0f, 1f))
                t += step
            }
        } finally {
            runCatching { mmr.release() }
            runCatching { det.close() }
        }
        FaceTrack.fromSamples(samples, precise = dense)
    }
}
