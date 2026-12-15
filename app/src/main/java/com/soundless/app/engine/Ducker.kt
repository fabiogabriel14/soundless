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
class DuckProcessor(private val envelope: DuckEnvelope, private val delayMs: Long = 0) : BaseAudioProcessor() {
    private var rate = 48_000
    private var channels = 2
    private var frames = 0L
    /** Atraso para a música entrar no ponto escolhido do vídeo (anel de amostras). */
    private var ring = ShortArray(0)
    private var ringPos = 0

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw UnhandledAudioFormatException(inputAudioFormat)
        rate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        return inputAudioFormat
    }

    override fun onFlush() {
        val n = (delayMs.coerceIn(0, 10 * 60_000) * rate / 1000).toInt() * channels
        ring = ShortArray(n); ringPos = 0; frames = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        val inS = inputBuffer.order(ByteOrder.nativeOrder())
        val n = bytes / 2 / channels
        val delayed = ring.isNotEmpty()
        for (f in 0 until n) {
            val g = envelope.at((frames + f) * 1000 / rate)
            for (c in 0 until channels) {
                var s = inS.short
                if (delayed) { val o = ring[ringPos]; ring[ringPos] = s; s = o; ringPos = if (ringPos + 1 == ring.size) 0 else ringPos + 1 }
                val v = (s * g).toInt().coerceIn(-32768, 32767)
                out.putShort(v.toShort())
            }
        }
        frames += n
        out.flip()
    }

    companion object {
        /** Cadeia da música: 16-bit, 48 kHz, estéreo, com o volume automático. */
        fun chain(envelope: DuckEnvelope, delayMs: Long = 0, fx: com.soundless.app.core.MusicFx = com.soundless.app.core.MusicFx.None): List<AudioProcessor> = listOf(
            ToInt16PcmAudioProcessor(),
            Resampler48k(),
            stereo(),
            MusicFxProcessor().also { it.effect = fx },
            DuckProcessor(envelope, delayMs),
        )

        /** Converte mono/estéreo para estéreo (as duas trilhas precisam do mesmo formato para mixar). */
        fun stereo(): ChannelMixingAudioProcessor = ChannelMixingAudioProcessor().apply {
            putChannelMixingMatrix(ChannelMixingMatrix.create(1, 2))
            putChannelMixingMatrix(ChannelMixingMatrix.create(2, 2))
        }
    }
}

/**
 * Efeito de cor da música (filtros biquad por canal). Serve na prévia e na exportação;
 * [effect] pode mudar enquanto toca.
 */
@UnstableApi
class MusicFxProcessor : BaseAudioProcessor() {
    @Volatile var effect: com.soundless.app.core.MusicFx = com.soundless.app.core.MusicFx.None
    private var rate = 48_000
    private var channels = 2
    private var built: com.soundless.app.core.MusicFx? = null
    private var stages: Array<Array<MusicBiquad>> = emptyArray()

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw UnhandledAudioFormatException(inputAudioFormat)
        rate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        built = null
        return inputAudioFormat
    }

    private fun build(fx: com.soundless.app.core.MusicFx) {
        val r = rate.toFloat()
        fun ch(f: () -> Array<MusicBiquad>) = Array(channels) { f() }
        stages = when (fx) {
            com.soundless.app.core.MusicFx.None -> emptyArray()
            com.soundless.app.core.MusicFx.Muffled -> ch { arrayOf(MusicBiquad.lowPass(r, 650f, 0.7f), MusicBiquad.lowPass(r, 900f, 0.6f)) }
            com.soundless.app.core.MusicFx.Radio -> ch { arrayOf(MusicBiquad.highPass(r, 450f, 0.7f), MusicBiquad.lowPass(r, 3200f, 0.9f), MusicBiquad.peak(r, 1500f, 1f, 4f)) }
            com.soundless.app.core.MusicFx.Bass -> ch { arrayOf(MusicBiquad.lowShelf(r, 140f, 6f)) }
            com.soundless.app.core.MusicFx.Bright -> ch { arrayOf(MusicBiquad.highShelf(r, 5000f, 5f)) }
        }
        built = fx
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val fx = effect
        if (fx != built) build(fx)
        val out = replaceOutputBuffer(bytes)
        val inS = inputBuffer.order(ByteOrder.nativeOrder())
        val n = bytes / 2 / channels
        val st = stages
        for (f in 0 until n) for (c in 0 until channels) {
            var x = inS.short / 32768f
            if (st.isNotEmpty()) for (b in st[c]) x = b.process(x)
            out.putShort((x * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        }
        out.flip()
    }
}

/** Filtro biquad (fórmulas do RBJ Audio EQ Cookbook). */
class MusicBiquad(private val b0: Float, private val b1: Float, private val b2: Float, private val a1: Float, private val a2: Float) {
    private var z1 = 0f
    private var z2 = 0f
    fun process(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    companion object {
        private fun make(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
            MusicBiquad((b0 / a0).toFloat(), (b1 / a0).toFloat(), (b2 / a0).toFloat(), (a1 / a0).toFloat(), (a2 / a0).toFloat())

        fun lowPass(rate: Float, f: Float, q: Float): MusicBiquad {
            val w = 2 * Math.PI * f / rate; val c = kotlin.math.cos(w); val al = kotlin.math.sin(w) / (2 * q)
            return make((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al)
        }
        fun highPass(rate: Float, f: Float, q: Float): MusicBiquad {
            val w = 2 * Math.PI * f / rate; val c = kotlin.math.cos(w); val al = kotlin.math.sin(w) / (2 * q)
            return make((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al)
        }
        fun peak(rate: Float, f: Float, q: Float, db: Float): MusicBiquad {
            val a = Math.pow(10.0, db / 40.0); val w = 2 * Math.PI * f / rate; val c = kotlin.math.cos(w); val al = kotlin.math.sin(w) / (2 * q)
            return make(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
        }
        fun lowShelf(rate: Float, f: Float, db: Float): MusicBiquad {
            val a = Math.pow(10.0, db / 40.0); val w = 2 * Math.PI * f / rate; val c = kotlin.math.cos(w); val s = kotlin.math.sin(w)
            val al = s / 2 * Math.sqrt(2.0); val sa = 2 * Math.sqrt(a) * al
            return make(a * ((a + 1) - (a - 1) * c + sa), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - sa),
                (a + 1) + (a - 1) * c + sa, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - sa)
        }
        fun highShelf(rate: Float, f: Float, db: Float): MusicBiquad {
            val a = Math.pow(10.0, db / 40.0); val w = 2 * Math.PI * f / rate; val c = kotlin.math.cos(w); val s = kotlin.math.sin(w)
            val al = s / 2 * Math.sqrt(2.0); val sa = 2 * Math.sqrt(a) * al
            return make(a * ((a + 1) + (a - 1) * c + sa), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - sa),
                (a + 1) - (a - 1) * c + sa, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - sa)
        }
    }
}
