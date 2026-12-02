package com.soundless.app.media

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.soundless.app.core.PortraitBlur
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Fundo desfocado (efeito retrato), na placa de vídeo, em tempo real.
 *
 * Como numa lente clara de verdade:
 *  1. o quadro é reduzido a 1/4 e a pessoa é tirada dele (a máscara da IA, um pouco
 *     alargada) — assim a pessoa nunca "vaza" para o fundo desfocado (sem auréola);
 *  2. desfoque em disco (como o diafragma da lente), com as luzes fortes pesando mais:
 *     pontos de luz viram bolinhas (bokeh) em vez de sumirem;
 *  3. uma segunda passada fecha as falhas e preenche o fundo atrás da borda da pessoa;
 *  4. composição no tamanho cheio: a borda da máscara (que é pequena, ~256 px) é refinada
 *     pela cor do próprio quadro — compara o pixel com a cor da pessoa logo para dentro e
 *     com a do fundo logo para fora, o que acerta cabelo e contorno —, a cor do fundo
 *     antigo que vazou na borda é retirada e um grão leve volta ao fundo (o desfoque apaga o
 *     ruído da câmera e o fundo ficaria com cara de colado).
 */
@UnstableApi
class BokehEffect(
    /** Ajustes lidos a cada quadro (mexer no controle muda na hora). null/desligado = original. */
    private val params: () -> PortraitBlur?,
    private val clock: ClipClock,
    /** Máscara da pessoa (ALPHA_8, orientação exibida) no instante do original. */
    private val maskAt: (Long) -> Bitmap?,
    private val displayW: Int,
    private val displayH: Int,
    private val rotation: Int,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program()

    private inner class Program : BaseGlShaderProgram(false, 1) {
        private val prep = prog(PREP)
        private val disc = prog(DISC)
        private val comp = prog(COMPOSITE)
        private var maskTex = 0
        private var maskW = 0
        private var maskH = 0
        private var lastKey = Long.MIN_VALUE
        private var rgba: Bitmap? = null
        private var bytes: ByteArray = ByteArray(0)
        private var px: IntArray = IntArray(0)
        private var tmp: IntArray = IntArray(0)
        private var g: IntArray = IntArray(0)
        private var b: IntArray = IntArray(0)
        private val frameToDisp = FloatArray(9)
        private var unrot = false
        private var inW = 1
        private var inH = 1
        private var qw = 1
        private var qh = 1
        /** 0 e 1: fundo (ida e volta) · 2: quadro reduzido, guia de cor para o recorte. */
        private val tex = IntArray(3)
        private val fbo = IntArray(3)
        private val down = prog(DOWN)
        private val dispToFrame = FloatArray(9)

        private fun prog(frag: String) = GlProgram(VERTEX, frag).apply {
            setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            val inPortrait = inputHeight > inputWidth
            val dispPortrait = displayH > displayW
            unrot = rotation % 180 != 0 && inPortrait != dispPortrait
            // uv do quadro → uv exibido (y para cima), matriz em colunas
            val m = when {
                !unrot -> floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
                rotation == 90 -> floatArrayOf(0f, 1f, 0f, -1f, 0f, 0f, 1f, 0f, 1f)
                else -> floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 1f, 1f)
            }
            m.copyInto(frameToDisp)
            // inversa (as matrizes são rotações de 90°: a inversa é a transposta da parte 2x2)
            val inv = when {
                !unrot -> floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
                rotation == 90 -> floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 1f, 1f)
                else -> floatArrayOf(0f, 1f, 0f, -1f, 0f, 0f, 1f, 0f, 1f)
            }
            inv.copyInto(dispToFrame)
            inW = inputWidth; inH = inputHeight
            val nqw = max(1, (inputWidth + 3) / 4)
            val nqh = max(1, (inputHeight + 3) / 4)
            if (nqw != qw || nqh != qh || tex[0] == 0) { qw = nqw; qh = nqh; makeTargets() }
            return Size(inputWidth, inputHeight)
        }

        private fun makeTargets() {
            if (tex[0] != 0) { GLES20.glDeleteTextures(3, tex, 0); GLES20.glDeleteFramebuffers(3, fbo, 0) }
            GLES20.glGenTextures(3, tex, 0)
            GLES20.glGenFramebuffers(3, fbo, 0)
            val prev = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prev, 0)
            for (i in 0..2) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[i])
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, qw, qh, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
                texParams()
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[i])
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex[i], 0)
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prev[0])
        }

        private fun texParams() {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            val p = params()?.takeIf { it.on }
            val ms = clock.sourceMs(presentationTimeUs)
            val has = p != null && uploadMask(ms)
            if (p == null || !has) {
                comp.use()
                comp.setSamplerTexIdUniform("uTex", inputTexId, 0)
                comp.setSamplerTexIdUniform("uMask", inputTexId, 1)
                comp.setSamplerTexIdUniform("uBlur", inputTexId, 2)
                comp.setSamplerTexIdUniform("uSmall", inputTexId, 3)
                comp.setFloatsUniform("uDispToFrame", dispToFrame)
                comp.setFloatsUniform("uMaskSize", floatArrayOf(1f, 1f))
                comp.setFloatUniform("uOn", 0f)
                setCommon(comp)
                comp.setFloatUniform("uGrain", 0f)
                comp.setFloatsUniform("uSeed", floatArrayOf(0f, 0f))
                comp.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                return
            }
            val amount = p.amount.coerceIn(0f, 1f)
            // raio do disco: até ~6% do lado menor do quadro (uma lente f/1.4 com a pessoa perto)
            val minSide = min(inW, inH).toFloat()
            val rPx = minSide * (0.008f + 0.055f * amount)
            val rUv = floatArrayOf(rPx / inW, rPx / inH)
            // largura da "borda proibida" em volta da pessoa (o fundo atrás dela é inventado a partir de fora)
            val stepF = maskStepF()
            val fill = floatArrayOf(max(rUv[0] * 0.45f, stepF[0] * 5f), max(rUv[1] * 0.45f, stepF[1] * 5f))

            val prevFbo = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
            val vp = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, vp, 0)
            GLES20.glViewport(0, 0, qw, qh)

            // 0) quadro reduzido (sem tirar nada): a cor de referência para encaixar o recorte nas bordas
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[2])
            down.use()
            down.setSamplerTexIdUniform("uTex", inputTexId, 0)
            down.setFloatsUniform("uSrcTexel", floatArrayOf(1f / inW, 1f / inH))
            down.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            // 1) reduz, tira a pessoa e marca as luzes fortes
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
            prep.use()
            prep.setSamplerTexIdUniform("uTex", inputTexId, 0)
            prep.setSamplerTexIdUniform("uMask", maskTex, 1)
            prep.setFloatsUniform("uFrameToDisp", frameToDisp)
            prep.setFloatsUniform("uSrcTexel", floatArrayOf(1f / inW, 1f / inH))
            prep.setFloatUniform("uHi", p.highlights.coerceIn(0f, 1f))
            prep.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            // 2) disco grande (a lente)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[1])
            disc.use()
            disc.setSamplerTexIdUniform("uTex", tex[0], 0)
            disc.setFloatsUniform("uRadius", rUv)
            disc.setFloatUniform("uGain", 3f)
            disc.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            // 3) disco menor: fecha as falhas e preenche atrás da borda da pessoa
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
            disc.use()
            disc.setSamplerTexIdUniform("uTex", tex[1], 0)
            disc.setFloatsUniform("uRadius", fill)
            disc.setFloatUniform("uGain", 8f)
            disc.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            // 4) composição no quadro de saída
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo[0])
            GLES20.glViewport(vp[0], vp[1], vp[2], vp[3])
            comp.use()
            comp.setSamplerTexIdUniform("uTex", inputTexId, 0)
            comp.setSamplerTexIdUniform("uMask", maskTex, 1)
            comp.setSamplerTexIdUniform("uBlur", tex[0], 2)
            comp.setSamplerTexIdUniform("uSmall", tex[2], 3)
            comp.setFloatsUniform("uDispToFrame", dispToFrame)
            comp.setFloatsUniform("uMaskSize", floatArrayOf(maskW.toFloat(), maskH.toFloat()))
            comp.setFloatUniform("uOn", 1f)
            setCommon(comp)
            comp.setFloatUniform("uGrain", 0.018f * (0.4f + amount))
            val seed = ((presentationTimeUs / 33_333) % 997).toFloat()
            comp.setFloatsUniform("uSeed", floatArrayOf(seed * 0.73f, seed * 1.37f))
            comp.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        /** Tamanho de um pixel da máscara medido no uv do quadro (eixos trocam quando o quadro vem deitado). */
        private fun maskStepF(): FloatArray {
            val mw = max(1, maskW).toFloat(); val mh = max(1, maskH).toFloat()
            return if (unrot) floatArrayOf(1f / mh, 1f / mw) else floatArrayOf(1f / mw, 1f / mh)
        }

        private fun setCommon(pr: GlProgram) {
            pr.setFloatsUniform("uFrameToDisp", frameToDisp)
        }

        /** Sobe a máscara do instante: R = recorte, G = levemente suavizada (direção da borda), B = alargada. */
        private fun uploadMask(ms: Long): Boolean {
            val key = ms / 33
            if (key == lastKey && maskTex != 0) return true
            val m = maskAt(ms) ?: return maskTex != 0
            val w = m.width; val h = m.height
            if (w != maskW || h != maskH) {
                maskW = w; maskH = h
                bytes = ByteArray(m.rowBytes * h); px = IntArray(w * h); tmp = IntArray(w * h); g = IntArray(w * h); b = IntArray(w * h)
                rgba?.recycle()
                rgba = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            }
            m.copyPixelsToBuffer(ByteBuffer.wrap(bytes))
            val row = m.rowBytes
            for (y in 0 until h) for (x in 0 until w) px[y * w + x] = bytes[y * row + x].toInt() and 255
            blur(px, g, w, h, max(1, w / 110))
            blur(px, b, w, h, max(2, w / 45))
            for (i in 0 until w * h) tmp[i] = (255 shl 24) or (px[i] shl 16) or (g[i] shl 8) or b[i]
            val bm = rgba!!
            bm.setPixels(tmp, 0, w, 0, 0, w, h)
            if (maskTex == 0) {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                maskTex = ids[0]
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
            texParams()
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bm, 0)
            lastKey = key
            return true
        }

        /** Desfoque de caixa duas vezes (≈ gaussiano), separável. */
        private fun blur(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
            boxH(src, tmp, w, h, r); boxV(tmp, dst, w, h, r)
            boxH(dst, tmp, w, h, r); boxV(tmp, dst, w, h, r)
        }

        private fun boxH(s: IntArray, d: IntArray, w: Int, h: Int, r: Int) {
            val n = 2 * r + 1
            for (y in 0 until h) {
                val o = y * w
                var acc = 0
                for (k in -r..r) acc += s[o + k.coerceIn(0, w - 1)]
                for (x in 0 until w) {
                    d[o + x] = acc / n
                    acc += s[o + (x + r + 1).coerceAtMost(w - 1)] - s[o + (x - r).coerceAtLeast(0)]
                }
            }
        }

        private fun boxV(s: IntArray, d: IntArray, w: Int, h: Int, r: Int) {
            val n = 2 * r + 1
            for (x in 0 until w) {
                var acc = 0
                for (k in -r..r) acc += s[k.coerceIn(0, h - 1) * w + x]
                for (y in 0 until h) {
                    d[y * w + x] = acc / n
                    acc += s[(y + r + 1).coerceAtMost(h - 1) * w + x] - s[(y - r).coerceAtLeast(0) * w + x]
                }
            }
        }

        override fun release() {
            super.release()
            runCatching { prep.delete(); disc.delete(); comp.delete(); down.delete() }
            if (maskTex != 0) runCatching { GLES20.glDeleteTextures(1, intArrayOf(maskTex), 0) }
            if (tex[0] != 0) runCatching { GLES20.glDeleteTextures(3, tex, 0); GLES20.glDeleteFramebuffers(3, fbo, 0) }
            rgba?.recycle()
        }
    }

    companion object {
        private const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
}
"""

        private const val HEAD = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying vec2 vTexSamplingCoord;
"""

        private const val MASK = """
uniform sampler2D uMask;
uniform mat3 uFrameToDisp;
vec3 mk(vec2 uv) { vec2 d = (uFrameToDisp * vec3(uv, 1.0)).xy; return texture2D(uMask, vec2(d.x, 1.0 - d.y)).rgb; }
"""

        /** 1/4 do tamanho: cor média 4x4, sem a pessoa; alfa = peso (luz forte pesa até 4x). */
        private const val PREP = HEAD + MASK + """
uniform sampler2D uTex;
uniform vec2 uSrcTexel;
uniform float uHi;
void main() {
  vec2 uv = vTexSamplingCoord;
  vec2 o = uSrcTexel;
  vec3 c0 = texture2D(uTex, uv + vec2(-o.x, -o.y)).rgb;
  vec3 c1 = texture2D(uTex, uv + vec2( o.x, -o.y)).rgb;
  vec3 c2 = texture2D(uTex, uv + vec2(-o.x,  o.y)).rgb;
  vec3 c3 = texture2D(uTex, uv + vec2( o.x,  o.y)).rgb;
  vec3 c = (c0 + c1 + c2 + c3) * 0.25;
  vec3 lw = vec3(0.299, 0.587, 0.114);
  float l = max(max(dot(c0, lw), dot(c1, lw)), max(dot(c2, lw), dot(c3, lw)));
  vec3 m = mk(uv);
  float person = max(smoothstep(0.2, 0.5, m.r), smoothstep(0.28, 0.5, m.b));
  float hi = smoothstep(0.7, 0.97, l) * uHi;
  // a luz forte "estoura" um pouco na lente, como num bokeh de verdade
  c = mix(c, min(c * 1.25 + 0.03, vec3(1.0)), hi);
  float w = (1.0 - person) * (0.25 + 0.75 * hi);
  gl_FragColor = vec4(c, w);
}
"""

        /** Disco (abertura da lente): 48 amostras na espiral dourada, média ponderada pelo alfa. */
        private const val DISC = HEAD + """
uniform sampler2D uTex;
uniform vec2 uRadius;
uniform float uGain;
void main() {
  vec2 uv = vTexSamplingCoord;
  vec3 acc = vec3(0.0);
  float ws = 0.0;
  for (int i = 0; i < 48; i++) {
    float fi = float(i);
    float r = sqrt((fi + 0.5) / 48.0);
    float a = fi * 2.39996323;
    vec4 s = texture2D(uTex, uv + vec2(cos(a), sin(a)) * r * uRadius);
    acc += s.rgb * s.a;
    ws += s.a;
  }
  vec4 me = texture2D(uTex, uv);
  vec3 col = ws > 0.0005 ? acc / ws : me.rgb;
  gl_FragColor = vec4(col, clamp(ws / 48.0 * uGain, 0.0, 1.0));
}
"""

        /** Quadro reduzido a 1/4 (média 4x4), sem mexer em nada. */
        private const val DOWN = HEAD + """
uniform sampler2D uTex;
uniform vec2 uSrcTexel;
void main() {
  vec2 uv = vTexSamplingCoord;
  vec2 o = uSrcTexel;
  vec3 c = texture2D(uTex, uv + vec2(-o.x, -o.y)).rgb + texture2D(uTex, uv + vec2(o.x, -o.y)).rgb
         + texture2D(uTex, uv + vec2(-o.x, o.y)).rgb + texture2D(uTex, uv + vec2(o.x, o.y)).rgb;
  gl_FragColor = vec4(c * 0.25, 1.0);
}
"""

        /**
         * Composição. Na faixa da borda, o recorte é encaixado no quadro de verdade
         * (sobreamostragem bilateral conjunta): cada pixel olha os 6x6 pontos da máscara em
         * volta e dá mais peso aos de cor parecida com a dele. Assim a borda segue o contorno
         * real do ombro e do cabelo, e não o desenho borrado da máscara pequena.
         */
        private const val COMPOSITE = HEAD + MASK + """
uniform sampler2D uTex;
uniform sampler2D uBlur;
uniform sampler2D uSmall;
uniform mat3 uDispToFrame;
uniform vec2 uMaskSize;
uniform float uOn;
uniform float uGrain;
uniform vec2 uSeed;
void main() {
  vec2 uv = vTexSamplingCoord;
  vec4 src = texture2D(uTex, uv);
  if (uOn < 0.5) { gl_FragColor = src; return; }
  vec2 d = (uFrameToDisp * vec3(uv, 1.0)).xy;
  vec2 t = vec2(d.x, 1.0 - d.y);
  vec3 m = texture2D(uMask, t).rgb;
  float a = m.r;
  if (m.g > 0.004 && m.g < 0.996) {
    vec2 T = t * uMaskSize - 0.5;
    vec2 base = floor(T);
    float acc = 0.0;
    float ws = 0.0;
    for (int j = -2; j <= 3; j++) {
      for (int i = -2; i <= 3; i++) {
        vec2 q = base + vec2(float(i), float(j));
        vec2 qt = (q + 0.5) / uMaskSize;
        vec2 dq = T - q;
        float mq = texture2D(uMask, qt).r;
        vec2 f = (uDispToFrame * vec3(qt.x, 1.0 - qt.y, 1.0)).xy;
        vec3 cq = texture2D(uSmall, f).rgb;
        vec3 dc = cq - src.rgb;
        float w = exp(-dot(dq, dq) * 0.255 - dot(dc, dc) * 139.0) + 0.00001;
        acc += mq * w;
        ws += w;
      }
    }
    a = acc / ws;
  }
  vec3 bk = texture2D(uBlur, uv).rgb;
  float n = fract(sin(dot(uv * 1000.0 + uSeed, vec2(12.9898, 78.233))) * 43758.5453) - 0.5;
  bk += n * uGrain;
  gl_FragColor = vec4(mix(bk, src.rgb, clamp(a, 0.0, 1.0)), src.a);
}
"""
    }
}
