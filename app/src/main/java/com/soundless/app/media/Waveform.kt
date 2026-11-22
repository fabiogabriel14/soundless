package com.soundless.app.media

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

/** Decodifica o áudio e devolve picos normalizados (0..1) para desenhar a forma de onda. */
object WaveformExtractor {
    suspend fun extract(context: Context, uri: Uri, durationMs: Long, bins: Int = 1200): FloatArray =
        withContext(Dispatchers.Default) {
            val peaks = FloatArray(bins)
            val totalFrames = DoubleArray(1)
            var frameIndex = 0L
            AudioDecoder.decode(
                context, uri,
                onFormat = { totalFrames[0] = durationMs / 1000.0 * it.sampleRate },
                onPcm = { buf, f ->
                    val frames = buf.remaining() / f.bytesPerFrame
                    val total = max(1.0, totalFrames[0])
                    for (i in 0 until frames) {
                        var peak = 0f
                        for (c in 0 until f.channels) {
                            val v = if (f.float) abs(buf.getFloat()) else abs(buf.getShort() / 32768f)
                            if (v > peak) peak = v
                        }
                        val bin = ((frameIndex * bins) / total).toInt().coerceIn(0, bins - 1)
                        if (peak > peaks[bin]) peaks[bin] = peak
                        frameIndex++
                    }
                },
            )
            val m = peaks.maxOrNull()?.takeIf { it > 0f } ?: 1f
            for (i in peaks.indices) peaks[i] = peaks[i] / m
            peaks
        }
}
