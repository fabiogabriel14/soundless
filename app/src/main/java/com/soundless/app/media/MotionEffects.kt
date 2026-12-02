package com.soundless.app.media

import android.graphics.Matrix
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.RgbMatrix
import com.soundless.app.core.Camera
import com.soundless.app.core.MotionPlan
import com.soundless.app.core.MotionState

/**
 * Orientação real dos quadros que chegam aos efeitos. Alguns aparelhos entregam o quadro
 * "deitado" (como foi gravado) e só giram na exibição; outros já entregam em pé.
 * Descoberto pelo [MotionEffect] e usado pelas legendas queimadas.
 */
class FrameOrientation {
    @Volatile var known = false
    /** Quadro chega sem a rotação aplicada (90/270). */
    @Volatile var unrotated = false
}

/**
 * Converte o tempo dos quadros em tempo do arquivo original (ms).
 * - Exportação ([clipStartMs] ≠ null): conta a partir do 1º quadro de cada trecho.
 * - Prévia: o tempo dos quadros no player tem um deslocamento interno que muda entre
 *   versões/aparelhos. Calibramos comparando com a posição real do player: o
 *   deslocamento é a menor diferença observada (o quadro sai um pouco antes de ser
 *   exibido). Saltos isolados (durante uma busca) são ignorados.
 */
class ClipClock(
    private val clipStartMs: Long?,
    private val livePositionMs: (() -> Long)? = null,
) {
    private var firstPtsUs = Long.MIN_VALUE
    private var offsetMs = Long.MIN_VALUE
    private var outliers = 0
    /** Últimas diferenças aceitas: o deslocamento é o menor valor da janela (não só "o menor de sempre"). */
    private val window = LongArray(24)
    private var wn = 0
    private var wi = 0

    fun sourceMs(ptsUs: Long): Long {
        if (clipStartMs != null) {
            if (firstPtsUs == Long.MIN_VALUE) firstPtsUs = ptsUs
            return clipStartMs + (ptsUs - firstPtsUs) / 1000
        }
        val pts = ptsUs / 1000
        val live = livePositionMs ?: return if (ptsUs >= OFFSET_US / 2) (ptsUs - OFFSET_US) / 1000 else pts
        val cand = pts - live()
        // deslocamento padrão do player: exato (nada de estimativa que escorrega ao buscar para trás e para frente)
        if (kotlin.math.abs(cand - OFFSET_US / 1000) < 1_500) return pts - OFFSET_US / 1000
        if (offsetMs == Long.MIN_VALUE) {
            offsetMs = cand
            push(cand)
        } else {
            val d = cand - offsetMs
            if (kotlin.math.abs(d) <= 180) {
                outliers = 0
                push(cand)
                var m = Long.MAX_VALUE
                for (k in 0 until wn) m = minOf(m, window[k])
                offsetMs = m
            } else if (++outliers >= 12) {
                // mudou de verdade (novo arquivo / recarregou): recalibra
                offsetMs = cand
                outliers = 0
                wn = 0; wi = 0
                push(cand)
            }
        }
        return pts - offsetMs
    }

    private fun push(v: Long) {
        window[wi] = v
        wi = (wi + 1) % window.size
        if (wn < window.size) wn++
    }

    private companion object {
        const val OFFSET_US = 1_000_000_000_000L
    }
}

/**
 * Câmera virtual: enquadramento no formato escolhido (seguindo o rosto), zoom alternado,
 * impacto, tremida, chicote, aproximação lenta e zoom nas ênfases.
 */
@UnstableApi
class MotionEffect(
    @Volatile var plan: MotionPlan?,
    private val clock: ClipClock,
    /** Tamanho e rotação do vídeo exibido. */
    private val displayW: Int,
    private val displayH: Int,
    private val rotation: Int,
    /** Formato de saída (largura/altura) ou null para manter. */
    private val dstAspect: Float?,
    val orientation: FrameOrientation = FrameOrientation(),
) : MatrixTransformation {
    private val state = MotionState()
    private val m = FloatArray(9)
    private val disp = Matrix()
    private val rot = Matrix()
    private val inv = Matrix()
    private val out = Matrix()

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        val inPortrait = inputHeight > inputWidth
        val dispPortrait = displayH > displayW
        val unrot = rotation % 180 != 0 && inPortrait != dispPortrait
        orientation.unrotated = unrot
        orientation.known = true
        // tamanho de saída no espaço exibido…
        val dw = if (unrot) inputHeight else inputWidth
        val dh = if (unrot) inputWidth else inputHeight
        var ow = dw
        var oh = dh
        val src = dw.toFloat() / dh
        if (dstAspect != null && kotlin.math.abs(dstAspect - src) > 0.01f) {
            if (dstAspect < src) ow = even(dh * dstAspect) else oh = even(dw / dstAspect)
        }
        // …e de volta para o espaço do quadro
        return if (unrot) Size(oh, ow) else Size(ow, oh)
    }

    private fun even(v: Float) = (kotlin.math.round(v / 2f) * 2f).toInt().coerceAtLeast(2)

    override fun getMatrix(presentationTimeUs: Long): Matrix {
        val p = plan
        if (p == null) state.reset() else p.at(clock.sourceMs(presentationTimeUs), state)
        val srcAspect = if (displayH > 0) displayW.toFloat() / displayH else 1f
        Camera.matrix(srcAspect, dstAspect, state, m)
        disp.setValues(m)
        if (!orientation.unrotated) return disp
        // quadro deitado: leva para o espaço exibido, aplica e volta
        if (rotation == 90) rot.setValues(floatArrayOf(0f, 1f, 0f, -1f, 0f, 0f, 0f, 0f, 1f))
        else rot.setValues(floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f))
        rot.invert(inv)
        out.set(rot)
        out.postConcat(disp)
        out.postConcat(inv)
        return out
    }
}

/** Clarão branco nos cortes (efeito Flash e o brilho do chicote). */
@UnstableApi
class FlashEffect(
    @Volatile var plan: MotionPlan?,
    private val clock: ClipClock,
) : RgbMatrix {
    private val state = MotionState()
    private val m = FloatArray(16)

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        val p = plan
        var f = 0f
        if (p != null && !useHdr) {
            p.at(clock.sourceMs(presentationTimeUs), state)
            f = state.flash.coerceIn(0f, 0.95f)
        }
        // cor = cor * (1 − f) + f  (matriz 4×4 em colunas)
        java.util.Arrays.fill(m, 0f)
        m[0] = 1f - f; m[5] = 1f - f; m[10] = 1f - f; m[15] = 1f
        m[12] = f; m[13] = f; m[14] = f
        return m
    }
}
