package com.soundless.app.engine

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * Converte qualquer taxa para 48 kHz (a taxa da IA), sempre.
 *
 * O SonicAudioProcessor do Media3 ESQUECE a taxa de saída quando é reiniciado
 * (reset), o que acontece ao fechar um vídeo. No vídeo seguinte, se o arquivo for
 * 44,1 kHz, o áudio chegava sem conversão na IA e a prévia parava com
 * "Unhandled input format: 44100 Hz". Aqui a taxa é reaplicada antes de cada
 * configuração e depois de cada reset.
 */
@UnstableApi
class Resampler48k : AudioProcessor {
    private val sonic = SonicAudioProcessor().apply { setOutputSampleRateHz(RATE) }

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        sonic.setOutputSampleRateHz(RATE)
        return sonic.configure(inputAudioFormat)
    }

    override fun isActive() = sonic.isActive
    override fun queueInput(inputBuffer: ByteBuffer) = sonic.queueInput(inputBuffer)
    override fun queueEndOfStream() = sonic.queueEndOfStream()
    override fun getOutput(): ByteBuffer = sonic.output
    override fun isEnded() = sonic.isEnded
    override fun flush() = sonic.flush()
    override fun getDurationAfterProcessorApplied(durationUs: Long) = sonic.getDurationAfterProcessorApplied(durationUs)

    override fun reset() {
        sonic.reset()
        sonic.setOutputSampleRateHz(RATE)
    }

    private companion object {
        const val RATE = 48_000
    }
}
