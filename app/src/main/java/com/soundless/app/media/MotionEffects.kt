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

/** Converte o tempo dos quadros em tempo do arquivo original (ms). */
class ClipClock(
    /** Onde este trecho começa no original; null = o quadro já está no tempo do original (prévia). */
    private val clipStartMs: Long?,
) {
    private var firstPtsUs = Long.MIN_VALUE

    fun sourceMs(ptsUs: Long): Long {
        if (clipStartMs == null) {
            // o ExoPlayer soma um deslocamento enorme aos tempos de renderização
            val t = if (ptsUs >= OFFSET_US / 2) ptsUs - OFFSET_US else ptsUs
            return t / 1000
        }
        if (firstPtsUs == Long.MIN_VALUE) firstPtsUs = ptsUs
        return clipStartMs + (ptsUs - firstPtsUs) / 1000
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
