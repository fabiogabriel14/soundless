package com.soundless.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.CleanSettings
import com.soundless.app.core.Monitor
import android.util.Log
import java.nio.ByteBuffer
import kotlin.math.log10

/** Medidores atualizados pela thread de áudio e lidos pela UI. */
class Meters {
    @Volatile var inputDb = -90f
    @Volatile var outputDb = -90f
    @Volatile var reductionDb = 0f
    @Volatile var gainReductionDb = 0f
    @Volatile var shortTermLufs = -70f
    @Volatile var momentaryLufs = -70f
    @Volatile var speechSnr = 0f

    fun decay() {
        inputDb = (inputDb - 1.5f).coerceAtLeast(-90f)
        outputDb = (outputDb - 1.5f).coerceAtLeast(-90f)
    }
}

/**
 * Estado compartilhado entre quem controla (UI ou exportação) e a thread de áudio.
 * Trocas de [settings] e [monitor] valem a partir do próximo buffer (~10–40 ms).
 */
class LiveState(initial: CleanSettings, val live: Boolean) {
    @Volatile var settings: CleanSettings = initial
    @Volatile var monitor: Monitor = Monitor.Processed
    /** Ganho de normalização de loudness (dB), aplicado antes do limitador. */
    @Volatile var extraGainDb: Float = 0f
    @Volatile var spectrumEnabled: Boolean = false
    /** Perfil do ruído específico aprendido pelo usuário (ou null). */
    @Volatile var noiseProfile: FloatArray? = null
    /** Preenchido se o motor de IA não pôde ser carregado (o áudio segue sem IA). */
    @Volatile var engineError: String? = null
    /** Passa o áudio sem limpeza (ex.: mistura com música separada pela IA). */
    @Volatile var bypass: Boolean = false

    val meters = Meters()
    val specIn = SpectrogramTap()
    val specOut = SpectrogramTap()
}

/**
 * Processador Media3 único, usado na prévia (ExoPlayer), na exportação de vídeo
 * (Transformer) e na renderização offline (WAV, stems, análise).
 *
 * Entrada: PCM 16-bit, 48 kHz (garantido pela [chain]). Saída: 1 ou 2 canais.
 * Cadeia: passa-alta → núcleo nativo (IA + eco + estéreo) → gate → de-esser → EQ → nivelador → ganho → limitador
 */
@UnstableApi
class CleanerProcessor(private val state: LiveState) : BaseAudioProcessor() {

    private var handle = 0L
    private var handleChannels = 0
    private var inChannels = 1
    private var ch = 1

    private var applied: CleanSettings? = null
    private var appliedMonitor: Monitor? = null
    private var appliedExtra = Float.NaN
    private var appliedBypass = false

    private var hpf = Biquad(1)
    private var post = PostChain(1)
    private var meter = LoudnessMeter(1)

    private var inBuf = FloatArray(0)
    private var outBuf = FloatArray(0)

    // ruído específico aprendido (subtração espectral antes da IA)
    private var sub: SpectralSubtractor? = null
    private var subOn = false
    private var subBuf = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            inputAudioFormat.sampleRate != NativeDenoiser.SAMPLE_RATE
        ) throw UnhandledAudioFormatException(inputAudioFormat)
        inChannels = inputAudioFormat.channelCount
        ch = inChannels.coerceIn(1, 2)
        if (handle == 0L || handleChannels != ch) {
            if (handle != 0L) runCatching { NativeDenoiser.nativeDestroy(handle) }
            handle = try {
                NativeDenoiser.nativeCreate(ch)
            } catch (t: Throwable) {
                Log.e(TAG, "Motor de IA indisponível", t)
                0L
            }
            state.engineError = if (handle == 0L) "O motor de IA não carregou neste aparelho. O áudio está passando sem redução de ruído." else null
            handleChannels = ch
            hpf = Biquad(ch)
            post = PostChain(ch)
            meter = LoudnessMeter(ch)
        }
        sub = SpectralSubtractor(ch)
        subOn = false
        applied = null
        return AudioFormat(inputAudioFormat.sampleRate, ch, C.ENCODING_PCM_16BIT)
    }

    private fun sync() {
        val s = state.settings
        val m = state.monitor
        val bypass = state.bypass
        val extra = state.extraGainDb
        if (s === applied && m == appliedMonitor && extra == appliedExtra && bypass == appliedBypass) return
        // bypass (música na mistura): a limpeza de ruído sai, mas o Mixer continua valendo
        if (handle != 0L) NativeDenoiser.apply(handle, s, if (bypass && m == Monitor.Processed) Monitor.Original else m)
        if (s.highPassHz > CleanSettings.HPF_OFF + 1 && !bypass) hpf.c.highPass(s.highPassHz.toDouble()) else hpf.c.off()
        post.configure(s)
        post.extraGain = dbToLin(extra)
        applied = s; appliedMonitor = m; appliedExtra = extra; appliedBypass = bypass
    }

    private fun ensure(frames: Int) {
        val need = (frames + NoiseProfile.N * 2) * ch
        if (inBuf.size < need) inBuf = FloatArray(need)
        if (subBuf.size < need) subBuf = FloatArray(need)
        val cap = (frames + 8192) * ch
        if (outBuf.size < cap) outBuf = FloatArray(cap)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val frames = bytes / (2 * inChannels)
        ensure(frames)
        sync()
        val monitor = appliedMonitor ?: Monitor.Processed
        val raw = monitor == Monitor.Original

        var pos = inputBuffer.position()
        var inE = 0.0
        val spec = state.live && state.spectrumEnabled
        for (f in 0 until frames) {
            if (inChannels <= 2) {
                for (c in 0 until ch) {
                    val x = inputBuffer.getShort(pos) / 32768f
                    pos += 2
                    inE += x * x
                    inBuf[f * ch + c] = if (raw) x else hpf.process(x, c)
                }
            } else {
                // multicanal (5.1 etc.): mixa para estéreo simples
                var l = 0f; var r = 0f
                for (c in 0 until inChannels) {
                    val x = inputBuffer.getShort(pos) / 32768f
                    pos += 2
                    if (c % 2 == 0) l += x else r += x
                }
                l /= (inChannels + 1) / 2; r /= inChannels / 2
                inE += (l * l + r * r) / 2
                inBuf[f * 2] = if (raw) l else hpf.process(l, 0)
                inBuf[f * 2 + 1] = if (raw) r else hpf.process(r, 1)
            }
            if (spec) {
                var m = 0f
                for (c in 0 until ch) m += inBuf[f * ch + c]
                state.specIn.push(m / ch)
            }
        }
        inputBuffer.position(inputBuffer.limit())

        // ruído específico: só a parte que bate com o perfil aprendido sai
        var feed = frames
        val profile = state.noiseProfile
        val strength = applied?.profileReduction ?: 0f
        val wantSub = !raw && !appliedBypass && profile != null && strength > 0.01f
        if (wantSub != subOn) { sub?.reset(); subOn = wantSub }
        if (wantSub && profile != null) {
            feed = sub!!.process(inBuf, frames, profile, strength, subBuf)
            System.arraycopy(subBuf, 0, inBuf, 0, feed * ch)
        }

        val n = if (handle != 0L) {
            NativeDenoiser.nativeProcess(handle, inBuf, feed, outBuf, false)
        } else {
            System.arraycopy(inBuf, 0, outBuf, 0, feed * ch) // sem IA: segue o resto da cadeia
            feed
        }
        emit(n, monitor, inE / (frames * ch).coerceAtLeast(1))
    }

    override fun onQueueEndOfStream() {
        ensure(0)
        var extra = 0
        val profile = state.noiseProfile
        if (subOn && profile != null) {
            extra = sub!!.flush(profile, applied?.profileReduction ?: 0f, subBuf)
            System.arraycopy(subBuf, 0, inBuf, 0, extra * ch)
        }
        if (handle == 0L) {
            if (extra > 0) {
                System.arraycopy(inBuf, 0, outBuf, 0, extra * ch)
                emit(extra, appliedMonitor ?: Monitor.Processed, -1.0)
            }
            return
        }
        val n = NativeDenoiser.nativeProcess(handle, inBuf, extra, outBuf, true)
        emit(n, appliedMonitor ?: Monitor.Processed, -1.0)
    }

    private fun emit(frames: Int, monitor: Monitor, inMeanSquare: Double) {
        val live = state.live
        val meters = state.meters
        val samples = frames * ch
        if (live && frames > 0 && inMeanSquare >= 0) {
            var e = 0.0
            for (i in 0 until samples) e += outBuf[i] * outBuf[i]
            val denoisedDb = 10f * log10((e / samples).coerceAtLeast(1e-10)).toFloat()
            val inDb = 10f * log10(inMeanSquare.coerceAtLeast(1e-10)).toFloat()
            meters.inputDb = 0.7f * meters.inputDb + 0.3f * inDb
            val red = if (monitor == Monitor.Processed) (inDb - denoisedDb).coerceIn(0f, 60f) else 0f
            meters.reductionDb = 0.85f * meters.reductionDb + 0.15f * red
            if (handle != 0L) meters.speechSnr = NativeDenoiser.nativeLastSnr(handle)
        }
        // "Removido" é ouvido cru, sem EQ/dinâmica, para julgar o que a IA tirou.
        if (monitor == Monitor.Processed) post.process(outBuf, frames)

        val out = replaceOutputBuffer(samples * 2)
        var e = 0.0
        val spec = live && state.spectrumEnabled
        for (f in 0 until frames) {
            var m = 0f
            for (c in 0 until ch) {
                val v = outBuf[f * ch + c]
                e += v * v
                m += v
                out.putShort((v * 32767f).toInt().coerceIn(-32768, 32767).toShort())
            }
            if (spec) state.specOut.push(m / ch)
        }
        out.flip()
        if (live && frames > 0) {
            meter.process(outBuf, frames)
            meters.outputDb = 0.7f * meters.outputDb + 0.3f * 10f * log10((e / samples).coerceAtLeast(1e-10)).toFloat()
            meters.gainReductionDb = if (monitor == Monitor.Processed) post.gainReductionDb else 0f
            meters.shortTermLufs = meter.shortTermLufs
            meters.momentaryLufs = meter.momentaryLufs
        }
    }

    override fun onFlush() {
        sub?.reset()
        if (handle != 0L) NativeDenoiser.nativeReset(handle)
        hpf.reset()
        post.reset()
        meter.reset()
    }

    override fun onReset() {
        if (handle != 0L) {
            NativeDenoiser.nativeDestroy(handle)
            handle = 0L
            handleChannels = 0
        }
        applied = null
    }

    companion object {
        private const val TAG = "Soundless"

        /** Cadeia completa: garante PCM 16-bit, reamostra para 48 kHz e limpa. */
        /** Áudio original silenciado (o som vem de outra faixa, ex.: IA de áudio). */
        fun muted(): List<AudioProcessor> = listOf(ToInt16PcmAudioProcessor(), Resampler48k(), MuteProcessor())

        fun chain(state: LiveState): List<AudioProcessor> = listOf(
            ToInt16PcmAudioProcessor(),
            Resampler48k(),
            CleanerProcessor(state),
        )
    }
}

/** Zera o áudio (mantém formato e duração). */
@UnstableApi
class MuteProcessor : BaseAudioProcessor() {
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat = inputAudioFormat

    override fun queueInput(inputBuffer: ByteBuffer) {
        val n = inputBuffer.remaining()
        if (n == 0) return
        val out = replaceOutputBuffer(n)
        for (i in 0 until n) out.put(0.toByte())
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }
}
