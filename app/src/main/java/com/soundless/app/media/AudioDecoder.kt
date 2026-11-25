package com.soundless.app.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Formato PCM entregue pelo decodificador. */
data class PcmFormat(val sampleRate: Int, val channels: Int, val float: Boolean) {
    val bytesPerFrame get() = channels * (if (float) 4 else 2)
}

/**
 * Decodifica a primeira faixa de áudio de [uri] entre [startUs] e [endUs] e entrega
 * blocos PCM (ordem nativa) a [onPcm]. O primeiro bloco já começa exatamente em [startUs].
 */
object AudioDecoder {
    suspend fun decode(
        context: Context,
        uri: Uri,
        startUs: Long = 0,
        endUs: Long = Long.MAX_VALUE,
        onFormat: (PcmFormat) -> Unit,
        onPcm: (ByteBuffer, PcmFormat) -> Unit,
    ) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("Sem faixa de áudio")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime).apply { configure(fmt, null, null, 0); start() }

            // sem estouro quando endUs = Long.MAX_VALUE (arquivo inteiro)
            val inputLimitUs = if (endUs > Long.MAX_VALUE - 200_000) Long.MAX_VALUE else endUs + 100_000
            var pcm = PcmFormat(fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE), fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT), false)
            var formatSent = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val idx = codec.dequeueInputBuffer(5_000)
                    if (idx >= 0) {
                        val buf = codec.getInputBuffer(idx)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0 || ex.sampleTime > inputLimitUs) {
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
                        pcm = PcmFormat(
                            of.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                            of.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                            of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT,
                        )
                    }
                    o >= 0 -> {
                        if (!formatSent) { onFormat(pcm); formatSent = true }
                        val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                        val bpf = pcm.bytesPerFrame
                        var from = info.offset
                        var to = info.offset + info.size
                        val t0 = info.presentationTimeUs
                        val frames = info.size / bpf
                        val tEnd = t0 + frames * 1_000_000L / pcm.sampleRate
                        // recorta precisamente o início e o fim do trecho
                        if (t0 < startUs) {
                            val skip = ((startUs - t0) * pcm.sampleRate / 1_000_000L).toInt().coerceIn(0, frames)
                            from += skip * bpf
                        }
                        if (tEnd > endUs) {
                            val keep = ((endUs - t0) * pcm.sampleRate / 1_000_000L).toInt().coerceIn(0, frames)
                            to = info.offset + keep * bpf
                        }
                        if (to > from) {
                            buf.limit(to); buf.position(from)
                            onPcm(buf.slice().order(ByteOrder.nativeOrder()), pcm)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || t0 > endUs) outputDone = true
                    }
                }
            }
            if (!formatSent) onFormat(pcm)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }
}
