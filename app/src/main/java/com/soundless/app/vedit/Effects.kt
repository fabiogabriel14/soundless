package com.soundless.app.vedit

import android.graphics.Matrix
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.RgbMatrix
import com.soundless.app.core.BuiltInPresets
import com.soundless.app.engine.CleanerProcessor
import com.soundless.app.engine.DuckProcessor
import com.soundless.app.engine.LiveState
import com.soundless.app.engine.Resampler48k
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Onde um clipe está na linha do tempo, para converter o tempo dos quadros em
 * "tempo dentro do clipe". O tempo que chega aos efeitos pode ser o da composição,
 * o do arquivo ou o do próprio item, conforme o caminho (prévia/exportação): os três
 * casos são reconhecidos pela faixa em que caem.
 */
class ClipTiming(
    val timelineStartMs: Long,
    val durationMs: Long,
    val srcStartMs: Long,
    val speed: Float,
) {
    fun relMs(ptsUs: Long): Long {
        var p = ptsUs
        if (p >= 500_000_000_000L) p -= 1_000_000_000_000L
        val ms = p / 1000
        val srcDur = (durationMs * speed).toLong()
        return when {
            ms in (timelineStartMs - 60)..(timelineStartMs + durationMs + 250) -> ms - timelineStartMs
            ms in (srcStartMs - 60)..(srcStartMs + srcDur + 250) -> ((ms - srcStartMs) / speed).toLong()
            ms in -60..(durationMs + 250) -> ms
            else -> ms - timelineStartMs
        }.coerceIn(0, durationMs)
    }

    fun srcMs(rel: Long) = srcStartMs + (rel * speed).toLong()
}

/** Estado visual de um clipe num instante: movimento e esmaecimento. */
class ClipState {
    var scale = 1f
    var tx = 0f
    var ty = 0f
    var rot = 0f
    /** Mistura com preto (−) ou branco (+), −1..1. */
    var fade = 0f

    fun reset() { scale = 1f; tx = 0f; ty = 0f; rot = 0f; fade = 0f }
}

/** Calcula transições e animações de um clipe (mesma conta na prévia e na exportação). */
class ClipAnimator(
    private val timing: ClipTiming,
    private val transIn: TransitionKind?,
    private val transInMs: Int,
    /** Transição do PRÓXIMO clipe: a metade de saída acontece no fim deste. */
    private val transOut: TransitionKind?,
    private val transOutMs: Int,
    private val animIn: Anim?,
    private val animOut: Anim?,
) {
    private fun ease(t: Float) = 1f - (1f - t) * (1f - t) * (1f - t)
    private fun easeIn(t: Float) = t * t * t

    fun at(rel: Long, s: ClipState) {
        s.reset()
        val dur = timing.durationMs
        // transição de entrada (segunda metade da transição)
        if (transIn != null) {
            val half = (transInMs / 2).coerceAtLeast(60)
            if (rel < half) applyTransition(transIn, 1f - rel.toFloat() / half, incoming = true, s)
        }
        if (transOut != null) {
            val half = (transOutMs / 2).coerceAtLeast(60)
            val left = dur - rel
            if (left < half) applyTransition(transOut, 1f - left.toFloat() / half, incoming = false, s)
        }
        animIn?.let { a -> if (rel < a.durMs) applyAnim(a.kind, 1f - ease(rel.toFloat() / a.durMs), s) }
        animOut?.let { a ->
            val left = dur - rel
            if (left < a.durMs) applyAnim(a.kind, easeIn(1f - left.toFloat() / a.durMs), s)
        }
    }

    /** [k] = 0 (sem efeito) .. 1 (efeito máximo, no ponto de corte). */
    private fun applyTransition(kind: TransitionKind, k0: Float, incoming: Boolean, s: ClipState) {
        val k = k0.coerceIn(0f, 1f)
        val dir = if (incoming) 1f else -1f
        when (kind) {
            TransitionKind.Dissolve -> s.fade = minOf(s.fade, -k * 0.85f)
            TransitionKind.Black -> s.fade = minOf(s.fade, -k)
            TransitionKind.White -> s.fade = maxOf(s.fade, k)
            TransitionKind.ZoomIn -> { s.scale *= 1f + 0.6f * k; s.fade = maxOf(s.fade, k * 0.35f) }
            TransitionKind.ZoomOut -> { s.scale *= 1f - 0.35f * k; s.fade = minOf(s.fade, -k * 0.6f) }
            TransitionKind.SlideLeft -> s.tx += dir * 2f * k * k
            TransitionKind.SlideRight -> s.tx -= dir * 2f * k * k
            TransitionKind.SlideUp -> s.ty -= dir * 2f * k * k
            TransitionKind.Spin -> { s.rot += dir * 180f * k * k; s.scale *= 1f - 0.5f * k; s.fade = minOf(s.fade, -k * 0.5f) }
            TransitionKind.Shake -> {
                val a = 0.06f * k
                s.tx += a * sin(k * 2f * PI.toFloat() * 7f)
                s.ty += a * sin(k * 2f * PI.toFloat() * 5f + 1f)
                s.scale *= 1f + 0.15f * k
            }
            TransitionKind.Pull -> { s.scale *= 1f + 0.35f * k; s.tx += dir * 0.6f * k * k; s.fade = maxOf(s.fade, k * 0.2f) }
        }
    }

    /** [k] = 0 (posição final) .. 1 (início da entrada / fim da saída). */
    private fun applyAnim(kind: AnimKind, k: Float, s: ClipState) {
        when (kind) {
            AnimKind.Fade -> s.fade = minOf(s.fade, -k)
            AnimKind.ZoomIn -> { s.scale *= 1f - 0.4f * k; s.fade = minOf(s.fade, -k * 0.6f) }
            AnimKind.ZoomOut -> { s.scale *= 1f + 0.5f * k; s.fade = minOf(s.fade, -k * 0.6f) }
            AnimKind.SlideLeft -> s.tx += 2f * k
            AnimKind.SlideRight -> s.tx -= 2f * k
            AnimKind.SlideUp -> s.ty -= 2f * k
            AnimKind.SlideDown -> s.ty += 2f * k
            AnimKind.Spin -> { s.rot += 270f * k; s.scale *= 1f - 0.6f * k; s.fade = minOf(s.fade, -k * 0.5f) }
            AnimKind.Bounce -> s.ty -= 0.5f * k * abs(sin(k * PI.toFloat() * 2f))
            AnimKind.Pop -> { s.scale *= 1f - 0.7f * k + 0.15f * sin((1f - k) * PI.toFloat()); s.fade = minOf(s.fade, -k * 0.4f) }
        }
    }
}

/**
 * Movimento do clipe na tela: zoom/posição escolhidos pelo usuário + transições e
 * animações. Atua no quadro já do tamanho da tela (depois da Presentation).
 */
@UnstableApi
class ClipMotion(
    private val timing: ClipTiming,
    private val animator: ClipAnimator,
    private val zoom: Float,
    private val offX: Float,
    private val offY: Float,
    private val canvasAspect: Float,
) : MatrixTransformation {
    private val st = ClipState()
    private val m = Matrix()

    override fun getMatrix(presentationTimeUs: Long): Matrix {
        animator.at(timing.relMs(presentationTimeUs), st)
        m.reset()
        val s = zoom * st.scale
        m.postScale(s, s)
        m.postTranslate(offX * 2f, -offY * 2f)
        if (st.rot != 0f) {
            // gira em pixels (não em NDC), para não distorcer
            m.postScale(canvasAspect, 1f)
            m.postRotate(st.rot)
            m.postScale(1f / canvasAspect, 1f)
        }
        m.postTranslate(st.tx, st.ty)
        return m
    }
}

/** Esmaecimento para preto/branco das transições e animações. */
@UnstableApi
class ClipFade(private val timing: ClipTiming, private val animator: ClipAnimator) : RgbMatrix {
    private val st = ClipState()
    private val m = FloatArray(16)

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        animator.at(timing.relMs(presentationTimeUs), st)
        val f = st.fade.coerceIn(-1f, 1f)
        java.util.Arrays.fill(m, 0f)
        if (f >= 0f) {
            m[0] = 1f - f; m[5] = 1f - f; m[10] = 1f - f; m[12] = f; m[13] = f; m[14] = f
        } else {
            val k = 1f + f
            m[0] = k; m[5] = k; m[10] = k
        }
        m[15] = 1f
        return m
    }
}

/**
 * Estabilização: desloca e amplia levemente cada quadro para seguir o caminho suavizado
 * da câmera (calculado pelo [Stabilizer]). Atua no quadro original, antes do enquadramento.
 */
@UnstableApi
class StabEffect(
    private val timing: ClipTiming,
    private val path: StabPath,
    private val displayW: Int,
    private val displayH: Int,
    private val rotation: Int,
) : MatrixTransformation {
    private val m = Matrix()
    private var unrotated = false

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        unrotated = rotation % 180 != 0 && (inputHeight > inputWidth) != (displayH > displayW)
        return Size(inputWidth, inputHeight)
    }

    override fun getMatrix(presentationTimeUs: Long): Matrix {
        val src = timing.srcMs(timing.relMs(presentationTimeUs))
        val (dx, dy) = path.at(src)
        var x = dx * 2f
        var y = -dy * 2f
        if (unrotated) {
            // vetor no quadro exibido → quadro gravado
            val t = x
            if (rotation == 90) { x = -y; y = t } else { x = y; y = -t }
        }
        m.reset()
        m.postScale(path.zoom, path.zoom)
        m.postTranslate(x * path.zoom, y * path.zoom)
        return m
    }
}

/** Velocidade constante. */
@UnstableApi
class ConstantSpeed(private val speed: Float) : SpeedProvider {
    override fun getSpeed(timeUs: Long) = speed
    override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
}

/** Volume e fades de entrada/saída (PCM 16 bits). */
@UnstableApi
class VolumeProcessor(
    private val gain: Float,
    private val fadeInMs: Int,
    private val fadeOutMs: Int,
    private val durationMs: Long,
) : BaseAudioProcessor() {
    private var rate = 48_000
    private var ch = 2
    private var frames = 0L

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw UnhandledAudioFormatException(inputAudioFormat)
        rate = inputAudioFormat.sampleRate
        ch = inputAudioFormat.channelCount
        frames = 0
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        val buf = inputBuffer.order(ByteOrder.nativeOrder())
        val n = bytes / 2 / ch
        val total = durationMs * rate / 1000
        for (f in 0 until n) {
            val t = frames + f
            var g = gain
            if (fadeInMs > 0 && t >= 0) g *= ((t * 1000f / rate) / fadeInMs).coerceIn(0f, 1f)
            if (fadeOutMs > 0 && t >= 0) g *= (((total - t) * 1000f / rate) / fadeOutMs).coerceIn(0f, 1f)
            for (c in 0 until ch) out.putShort((buf.short * g).toInt().coerceIn(-32768, 32767).toShort())
        }
        frames += n
        out.flip()
    }

    override fun onFlush() {
        // depois de uma busca não sabemos mais a posição: sem fades até reconfigurar
        frames = Long.MIN_VALUE / 4
    }
}

/** Cadeia de áudio de um item: tudo sai em 48 kHz estéreo 16 bits (para mixar as faixas). */
@UnstableApi
object AudioChain {
    fun build(gain: Float, fadeInMs: Int, fadeOutMs: Int, durationMs: Long, denoise: Boolean): List<AudioProcessor> {
        val list = mutableListOf<AudioProcessor>(ToInt16PcmAudioProcessor(), Resampler48k())
        if (denoise) list += CleanerProcessor(LiveState(BuiltInPresets.default.settings, live = false))
        list += VolumeProcessor(gain, fadeInMs, fadeOutMs, durationMs)
        list += DuckProcessor.stereo()
        return list
    }
}
