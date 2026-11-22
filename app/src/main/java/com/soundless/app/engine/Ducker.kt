package com.soundless.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.DuckEnvelope
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Aplica a curva de volume da música de fundo ([DuckEnvelope]) amostra a amostra.
 * O relógio conta o tempo do vídeo final e não volta atrás quando a música dá a volta
 * (a sequência da música repete até o vídeo acabar).
 */
@UnstableApi
class DuckProcessor(private val envelope: DuckEnvelope) : BaseAudioProcessor() {
    private var rate = 48_000
    private var channels = 2
    private var frames = 0L

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw UnhandledAudioFormatException(inputAudioFormat)
        rate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        val inS = inputBuffer.order(ByteOrder.nativeOrder())
        val n = bytes / 2 / channels
        for (f in 0 until n) {
            val g = envelope.at((frames + f) * 1000 / rate)
            for (c in 0 until channels) {
                val v = (inS.short * g).toInt().coerceIn(-32768, 32767)
                out.putShort(v.toShort())
            }
        }
        frames += n
        out.flip()
    }

    companion object {
        /** Cadeia da música: 16-bit, 48 kHz, estéreo, com o volume automático. */
        fun chain(envelope: DuckEnvelope): List<AudioProcessor> = listOf(
            ToInt16PcmAudioProcessor(),
            SonicAudioProcessor().apply { setOutputSampleRateHz(48_000) },
            stereo(),
            DuckProcessor(envelope),
        )

        /** Converte mono/estéreo para estéreo (as duas trilhas precisam do mesmo formato para mixar). */
        fun stereo(): ChannelMixingAudioProcessor = ChannelMixingAudioProcessor().apply {
            putChannelMixingMatrix(ChannelMixingMatrix.create(1, 2))
            putChannelMixingMatrix(ChannelMixingMatrix.create(2, 2))
        }
    }
}
