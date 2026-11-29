package com.soundless.app.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.soundless.app.core.FaceTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock

/**
 * Encontra o rosto principal ao longo do vídeo com o detector do ML Kit (roda no aparelho,
 * acelerado pelo próprio Android quando há hardware para isso). Amostra um quadro a cada
 * ~0,4 s, pega o maior rosto e devolve o trajeto suavizado.
 */
object FaceTracker {
    /** [dense] = ~5 por segundo, para a câmera que segue (mais preciso, demora mais). */
    suspend fun track(context: Context, uri: Uri, range: LongRange, dense: Boolean = false, onProgress: (Float) -> Unit): FaceTrack? =
        HeavyWork.mutex.withLock { trackLocked(context, uri, range, dense, onProgress) }

    private suspend fun trackLocked(context: Context, uri: Uri, range: LongRange, dense: Boolean, onProgress: (Float) -> Unit): FaceTrack? = withContext(Dispatchers.IO) {
        val len = (range.last - range.first).coerceAtLeast(1)
        // normal: ~1 quadro a cada 0,7 s (no máximo 120); denso: ~5 por segundo (no máximo 1500)
        val step = if (dense) maxOf(200L, len / 1500) else maxOf(700L, len / 120)
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.06f)
                .build(),
        )
        val mmr = MediaMetadataRetriever()
        val samples = mutableListOf<Pair<Long, Pair<Float, Float>?>>()
        try {
            mmr.setDataSource(context, uri)
            var t = range.first
            while (t <= range.last) {
                currentCoroutineContext().ensureActive()
                val bmp = runCatching {
                    mmr.getScaledFrameAtTime(t * 1000, if (dense) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 360, 360)
                }.getOrNull()
                var found: Pair<Float, Float>? = null
                if (bmp != null) {
                    val faces = runCatching { Tasks.await(detector.process(InputImage.fromBitmap(bmp, 0))) }.getOrNull()
                    val f = faces?.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                    if (f != null) {
                        val b = f.boundingBox
                        // centro um pouco acima do meio do rosto (linha dos olhos): enquadra melhor
                        found = (b.exactCenterX() / bmp.width).coerceIn(0f, 1f) to ((b.top + b.height() * 0.42f) / bmp.height).coerceIn(0f, 1f)
                    }
                    bmp.recycle()
                }
                samples += t to found
                onProgress(((t - range.first).toFloat() / len).coerceIn(0f, 1f))
                t += step
            }
        } finally {
            runCatching { mmr.release() }
            runCatching { detector.close() }
        }
        FaceTrack.build(samples)
    }
}
