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

/**
 * Acabamento dos movimentos, como nos editores profissionais: desfoque de movimento nas
 * entradas e saídas rápidas de zoom (radial) e no chicote (direcional), e separação de cor
 * no glitch e nos impactos. Sem movimento, só copia o quadro (uma amostra).
 */
@UnstableApi
class LookEffect(
    @Volatile var plan: MotionPlan?,
    private val clock: ClipClock,
) : androidx.media3.effect.GlEffect {
    override fun toGlShaderProgram(context: android.content.Context, useHdr: Boolean): androidx.media3.effect.GlShaderProgram =
        LookProgram(this, useHdr)

    internal fun stateAt(presentationTimeUs: Long, out: MotionState): Boolean {
        val p = plan ?: return false
        p.at(clock.sourceMs(presentationTimeUs), out)
        return true
    }
}

@UnstableApi
private class LookProgram(private val fx: LookEffect, useHdr: Boolean) :
    androidx.media3.effect.BaseGlShaderProgram(useHdr, 1) {
    private val program = androidx.media3.common.util.GlProgram(VERT, FRAG)
    private val state = MotionState()

    init {
        program.setBufferAttribute(
            "aFramePosition",
            androidx.media3.common.util.GlUtil.getNormalizedCoordinateBounds(),
            androidx.media3.common.util.GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): androidx.media3.common.util.Size =
        androidx.media3.common.util.Size(inputWidth, inputHeight)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        state.reset()
        fx.stateAt(presentationTimeUs, state)
        program.use()
        program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        program.setFloatsUniform("uBlur", floatArrayOf(state.blurX.coerceIn(-0.2f, 0.2f), state.blurY.coerceIn(-0.2f, 0.2f)))
        program.setFloatUniform("uZoomBlur", state.zoomBlur.coerceIn(0f, 0.25f))
        program.setFloatUniform("uRgb", state.rgb.coerceIn(0f, 0.03f))
        program.bindAttributesAndUniforms()
        android.opengl.GLES20.glDrawArrays(android.opengl.GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun release() {
        super.release()
        runCatching { program.delete() }
    }

    companion object {
        const val VERT = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
}
"""
        const val FRAG = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uBlur;
uniform float uZoomBlur;
uniform float uRgb;
varying vec2 vTexSamplingCoord;
void main() {
  vec2 uv = vTexSamplingCoord;
  vec4 c;
  if (abs(uBlur.x) + abs(uBlur.y) + uZoomBlur < 0.0005) {
    c = texture2D(uTexSampler, uv);
  } else {
    vec4 acc = vec4(0.0);
    for (int i = 0; i < 12; i++) {
      float t = float(i) / 11.0 - 0.5;
      vec2 p = uv + uBlur * t + (uv - vec2(0.5)) * (uZoomBlur * t);
      acc += texture2D(uTexSampler, clamp(p, 0.0, 1.0));
    }
    c = acc / 12.0;
  }
  if (uRgb > 0.0002) {
    c.r = texture2D(uTexSampler, clamp(uv + vec2(uRgb, 0.0), 0.0, 1.0)).r;
    c.b = texture2D(uTexSampler, clamp(uv - vec2(uRgb, 0.0), 0.0, 1.0)).b;
  }
  gl_FragColor = c;
}
"""
    }
}
