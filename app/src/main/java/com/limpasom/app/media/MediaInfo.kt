package com.limpasom.app.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max

data class MediaInfo(
    val uri: Uri,
    val name: String,
    val hasVideo: Boolean,
    val durationMs: Long,
    val sampleRate: Int,
    val channels: Int,
)

object MediaProbe {
    fun probe(context: Context, uri: Uri): MediaInfo {
        var name = "arquivo"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) name = it.getString(0) ?: name
        }
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            var hasVideo = false
            var dur = 0L
            var sr = 0
            var ch = 0
            var hasAudio = false
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (f.containsKey(MediaFormat.KEY_DURATION)) dur = max(dur, f.getLong(MediaFormat.KEY_DURATION) / 1000)
                if (mime.startsWith("video/")) hasVideo = true
                if (mime.startsWith("audio/") && !hasAudio) {
                    hasAudio = true
                    sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }
            if (!hasAudio) throw IllegalArgumentException("Este arquivo não tem faixa de áudio.")
            return MediaInfo(uri, name, hasVideo, dur, sr, ch)
        } finally {
            ex.release()
        }
    }
}

/** Decodifica o áudio e devolve picos normalizados (0..1) para desenhar a forma de onda. */
object WaveformExtractor {
    suspend fun extract(context: Context, uri: Uri, durationMs: Long, bins: Int = 900): FloatArray =
        withContext(Dispatchers.Default) {
            val peaks = FloatArray(bins)
            val ex = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                ex.setDataSource(context, uri, null)
                val track = (0 until ex.trackCount).first {
                    ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                }
                ex.selectTrack(track)
                val fmt = ex.getTrackFormat(track)
                val mime = fmt.getString(MediaFormat.KEY_MIME)!!
                codec = MediaCodec.createDecoderByType(mime).apply { configure(fmt, null, null, 0); start() }
                val totalUs = max(1L, durationMs * 1000)
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var isFloat = false
                while (!outputDone) {
                    coroutineContext.ensureActive()
                    if (!inputDone) {
                        val idx = codec.dequeueInputBuffer(5_000)
                        if (idx >= 0) {
                            val buf = codec.getInputBuffer(idx)!!
                            val size = ex.readSampleData(buf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(idx, 0, size, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 5_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = codec.outputFormat
                            channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        }
                        o >= 0 -> {
                            val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val bytesPerSample = if (isFloat) 4 else 2
                            val frames = info.size / (bytesPerSample * channels)
                            val startUs = info.presentationTimeUs
                            var p = info.offset
                            for (f in 0 until frames) {
                                var peak = 0f
                                for (c in 0 until channels) {
                                    val v = if (isFloat) abs(buf.getFloat(p)) else abs(buf.getShort(p) / 32768f)
                                    if (v > peak) peak = v
                                    p += bytesPerSample
                                }
                                val t = startUs + f * 1_000_000L / sampleRate
                                val bin = ((t * bins) / totalUs).toInt().coerceIn(0, bins - 1)
                                if (peak > peaks[bin]) peaks[bin] = peak
                            }
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                ex.release()
            }
            val m = peaks.maxOrNull()?.takeIf { it > 0f } ?: 1f
            for (i in peaks.indices) peaks[i] = peaks[i] / m
            peaks
        }
}
