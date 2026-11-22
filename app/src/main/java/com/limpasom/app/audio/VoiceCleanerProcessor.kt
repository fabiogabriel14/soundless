package com.limpasom.app.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.log10

/**
 * Processador Media3 usado na prévia (ExoPlayer) e na exportação (Transformer).
 * Espera PCM 16-bit a 48 kHz (garantido pelo Sonic antes dele na cadeia).
 *
 * Cadeia: downmix mono → passa-alta → IA (nativo) → gate → EQ → nivelador → ganho → limitador → N canais
 */
@UnstableApi
class VoiceCleanerProcessor(
    private val live: LiveSettings,
    private val meters: Meters? = null,
) : BaseAudioProcessor() {

    private var handle = 0L
    private var channels = 1
    private var applied: CleanSettings? = null
    private var appliedOriginal = false

    private val hpf = Biquad()
    private val post = PostChain()

    private var mono = FloatArray(0)
    private var out = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            inputAudioFormat.sampleRate != NativeDenoiser.SAMPLE_RATE
        ) throw UnhandledAudioFormatException(inputAudioFormat)
        channels = inputAudioFormat.channelCount
        if (handle == 0L) handle = NativeDenoiser.nativeCreate()
        applied = null
        return inputAudioFormat
    }

    private fun syncSettings() {
        val s = live.value
        val original = live.compareOriginal
        if (s === applied && original == appliedOriginal) return
        NativeDenoiser.apply(handle, s, original)
        if (s.highPassHz > CleanSettings.HPF_OFF + 1) hpf.highPass(s.highPassHz.toDouble()) else hpf.off()
        post.configure(s)
        applied = s
        appliedOriginal = original
    }

    private fun ensure(n: Int) {
        if (mono.size < n) mono = FloatArray(n)
        val cap = n + 8192
        if (out.size < cap) out = FloatArray(cap)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val frames = bytes / (2 * channels)
        ensure(frames)
        syncSettings()
        val original = appliedOriginal

        var pos = inputBuffer.position()
        var inEnergy = 0.0
        for (i in 0 until frames) {
            var acc = 0f
            for (c in 0 until channels) {
                acc += inputBuffer.getShort(pos)
                pos += 2
            }
            val x = acc / channels / 32768f
            inEnergy += x * x
            mono[i] = if (original) x else hpf.process(x)
        }
        inputBuffer.position(inputBuffer.limit())

        val n = NativeDenoiser.nativeProcess(handle, mono, frames, out, false)
        emit(n, original, inEnergy / frames)
    }

    override fun onQueueEndOfStream() {
        if (handle == 0L) return
        ensure(0)
        val n = NativeDenoiser.nativeProcess(handle, mono, 0, out, true)
        emit(n, appliedOriginal, -1.0)
    }

    private fun emit(n: Int, original: Boolean, inMeanSquare: Double) {
        if (meters != null && n > 0) {
            var e = 0.0
            for (i in 0 until n) e += out[i] * out[i]
            val denoisedDb = 10f * log10((e / n).coerceAtLeast(1e-10)).toFloat()
            if (inMeanSquare >= 0) {
                val inDb = 10f * log10(inMeanSquare.coerceAtLeast(1e-10)).toFloat()
                meters.inputDb = 0.7f * meters.inputDb + 0.3f * inDb
                val red = if (original) 0f else (inDb - denoisedDb).coerceIn(0f, 60f)
                meters.reductionDb = 0.8f * meters.reductionDb + 0.2f * red
            }
        }
        if (!original) post.process(out, n)

        val buffer = replaceOutputBuffer(n * channels * 2)
        var peakE = 0.0
        for (i in 0 until n) {
            val v = out[i]
            peakE += v * v
            val s = (v * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            for (c in 0 until channels) buffer.putShort(s)
        }
        buffer.flip()
        if (meters != null && n > 0) {
            val outDb = 10f * log10((peakE / n).coerceAtLeast(1e-10)).toFloat()
            meters.outputDb = 0.7f * meters.outputDb + 0.3f * outDb
            meters.gainReductionDb = if (original) 0f else post.gainReductionDb
        }
    }

    override fun onFlush() {
        if (handle != 0L) NativeDenoiser.nativeReset(handle)
        hpf.reset()
        post.reset()
    }

    override fun onReset() {
        if (handle != 0L) {
            NativeDenoiser.nativeDestroy(handle)
            handle = 0L
        }
        applied = null
    }

    companion object {
        /** Cadeia completa: reamostra para 48 kHz e limpa. */
        fun chain(live: LiveSettings, meters: Meters? = null): List<AudioProcessor> = listOf(
            SonicAudioProcessor().apply { setOutputSampleRateHz(NativeDenoiser.SAMPLE_RATE) },
            VoiceCleanerProcessor(live, meters),
        )
    }
}
