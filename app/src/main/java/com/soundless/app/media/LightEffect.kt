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
import com.soundless.app.core.StudioLight
import java.nio.ByteBuffer
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Luz de estúdio em tempo real, na placa de vídeo.
 *
 * A IA de recorte diz onde está a pessoa (máscara do vídeo, ~8 por segundo, misturadas
 * entre si). Da máscara saem três camadas: a pessoa nítida, uma versão suavizada (de onde
 * vem o "relevo" do corpo: a borda inclina para fora, o centro fica de frente) e uma bem
 * suavizada (para a sombra macia na parede). Com isso cada luz se comporta como luz:
 * ilumina o lado virado para ela, o recorte contorna a borda do lado de trás, a principal
 * projeta a sombra da pessoa na parede e a luz de fundo pinta um círculo na parede.
 * A conta é feita em luz linear (sem gama), como numa foto de verdade.
 */
@UnstableApi
class LightEffect(
    /** Ajustes lidos a cada quadro (mexer num controle muda na hora). null/desligado = imagem original. */
    private val params: () -> StudioLight?,
    private val clock: ClipClock,
    /** Máscara da pessoa (ALPHA_8, orientação exibida) no instante do original. */
    private val maskAt: (Long) -> Bitmap?,
    private val displayW: Int,
    private val displayH: Int,
    private val rotation: Int,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program()

    private inner class Program : BaseGlShaderProgram(false, 1) {
        private val program = GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }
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
        private var aspect = 1f

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            val inPortrait = inputHeight > inputWidth
            val dispPortrait = displayH > displayW
            val unrot = rotation % 180 != 0 && inPortrait != dispPortrait
            // uv do quadro → uv exibido (y para cima), matriz em colunas
            val m = when {
                !unrot -> floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
                rotation == 90 -> floatArrayOf(0f, 1f, 0f, -1f, 0f, 0f, 1f, 0f, 1f)
                else -> floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 1f, 1f)
            }
            m.copyInto(frameToDisp)
            aspect = if (displayH > 0) displayW.toFloat() / displayH else inputWidth.toFloat() / inputHeight
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            val l = params()?.takeIf { it.on }
            val ms = clock.sourceMs(presentationTimeUs)
            val has = l != null && uploadMask(ms)
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setSamplerTexIdUniform("uMask", if (maskTex != 0) maskTex else inputTexId, 1)
            program.setFloatUniform("uHasMask", if (has) 1f else 0f)
            program.setFloatsUniform("uFrameToDisp", frameToDisp)
            program.setFloatsUniform("uMaskTexel", floatArrayOf(1f / max(1, maskW), 1f / max(1, maskH)))
            program.setFloatUniform("uAspect", aspect)
            val s = l ?: StudioLight()
            program.setFloatUniform("uAmbient", s.ambient.coerceIn(0f, 0.95f))
            // luz principal: direção no plano da imagem + quanto vem de frente
            val ka = Math.toRadians(s.keyAngle.toDouble())
            val side = 1f - s.keyFront.coerceIn(0f, 1f)
            val kx = (cos(ka) * side).toFloat(); val ky = (sin(ka) * side).toFloat(); val kz = s.keyFront.coerceIn(0f, 1f) + 0.15f
            val kn = sqrt(kx * kx + ky * ky + kz * kz)
            program.setFloatsUniform("uKeyDir", floatArrayOf(kx / kn, ky / kn, kz / kn))
            program.setFloatsUniform("uKeyCol", rgb(s.keyColor))
            program.setFloatUniform("uKeyPow", s.keyPower)
            program.setFloatUniform("uKeySoft", s.keySoft)
            program.setFloatsUniform("uFillCol", rgb(s.fillColor))
            program.setFloatUniform("uFillPow", s.fillPower)
            val ra = Math.toRadians(s.rimAngle.toDouble())
            program.setFloatsUniform("uRimDir", floatArrayOf(cos(ra).toFloat(), sin(ra).toFloat()))
            program.setFloatsUniform("uRimCol", rgb(s.rimColor))
            program.setFloatUniform("uRimPow", s.rimPower)
            program.setFloatsUniform("uBackCol", rgb(s.backColor))
            program.setFloatUniform("uBackPow", s.backPower)
            program.setFloatsUniform("uBack", floatArrayOf(s.backX, 1f - s.backY, s.backSize))
            program.setFloatUniform("uShadow", s.shadow)
            program.setFloatUniform("uWall", 0.04f + 0.22f * s.wallDistance)
            program.setFloatUniform("uShadowSoft", s.keySoft)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        /** Sobe a máscara do instante para a placa: R nítida, G suavizada, B bem suavizada. */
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
            val bb = ByteBuffer.wrap(bytes)
            m.copyPixelsToBuffer(bb)
            val row = m.rowBytes
            for (y in 0 until h) for (x in 0 until w) px[y * w + x] = bytes[y * row + x].toInt() and 255
            blur(px, g, w, h, max(2, w / 40))
            blur(px, b, w, h, max(4, w / 12))
            for (i in 0 until w * h) tmp[i] = (255 shl 24) or (px[i] shl 16) or (g[i] shl 8) or b[i]
            val bm = rgba!!
            bm.setPixels(tmp, 0, w, 0, 0, w, h)
            if (maskTex == 0) {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                maskTex = ids[0]
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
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
            runCatching { program.delete() }
            if (maskTex != 0) runCatching { GLES20.glDeleteTextures(1, intArrayOf(maskTex), 0) }
            rgba?.recycle()
        }
    }

    private fun rgb(c: Int): FloatArray {
        // cor da luz em linear
        fun ch(v: Int) = Math.pow((v / 255.0), 2.2).toFloat()
        return floatArrayOf(ch(c shr 16 and 255), ch(c shr 8 and 255), ch(c and 255))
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

        private const val FRAGMENT = """
precision mediump float;
uniform sampler2D uTexSampler;
uniform sampler2D uMask;
uniform float uHasMask;
uniform mat3 uFrameToDisp;
uniform vec2 uMaskTexel;
uniform float uAspect;
uniform float uAmbient;
uniform vec3 uKeyDir;
uniform vec3 uKeyCol;
uniform float uKeyPow;
uniform float uKeySoft;
uniform vec3 uFillCol;
uniform float uFillPow;
uniform vec2 uRimDir;
uniform vec3 uRimCol;
uniform float uRimPow;
uniform vec3 uBackCol;
uniform float uBackPow;
uniform vec3 uBack;
uniform float uShadow;
uniform float uWall;
uniform float uShadowSoft;
varying vec2 vTexSamplingCoord;

vec3 mk(vec2 d) { return texture2D(uMask, vec2(d.x, 1.0 - d.y)).rgb; }

void main() {
  vec4 src = texture2D(uTexSampler, vTexSamplingCoord);
  if (uHasMask < 0.5) { gl_FragColor = src; return; }
  vec2 d = (uFrameToDisp * vec3(vTexSamplingCoord, 1.0)).xy;
  vec3 m = mk(d);
  float person = smoothstep(0.3, 0.7, m.r);

  // relevo do corpo: a borda inclina para fora, o centro fica de frente para a câmera
  vec2 e = uMaskTexel * 3.0;
  float gx = mk(d + vec2(e.x, 0.0)).g - mk(d - vec2(e.x, 0.0)).g;
  float gy = mk(d + vec2(0.0, e.y)).g - mk(d - vec2(0.0, e.y)).g;
  vec2 grad = vec2(gx, gy);
  vec2 nxy = -grad * 2.4;
  float l2 = dot(nxy, nxy);
  if (l2 > 0.85) { nxy *= sqrt(0.85 / l2); l2 = 0.85; }
  vec3 n = vec3(nxy, sqrt(1.0 - l2));

  vec3 lin = pow(src.rgb, vec3(2.2));
  float amb = 1.0 - uAmbient;

  // pessoa: principal (com luz envolvente quando suave), preenchimento do lado oposto, recorte na borda
  float wrap = uKeySoft * 0.7;
  float kd = clamp((dot(n, uKeyDir) + wrap) / (1.0 + wrap), 0.0, 1.0);
  vec3 fillDir = normalize(vec3(-uKeyDir.x, -uKeyDir.y * 0.3, 0.9));
  float fd = clamp((dot(n, fillDir) + 0.6) / 1.6, 0.0, 1.0);
  float edge = clamp(length(grad) * 7.0, 0.0, 1.0);
  float facing = max(dot(normalize(nxy + vec2(1e-5)), uRimDir), 0.0);
  float rim = edge * pow(facing, 1.6) * (1.0 - n.z * 0.5);
  vec3 lp = vec3(amb) + uKeyCol * (uKeyPow * kd * 1.7) + uFillCol * (uFillPow * fd);
  vec3 personLit = lin * lp + uRimCol * (uRimPow * rim) * (0.3 + lin * 1.3);

  // parede: a principal ilumina mais o lado dela; a pessoa bloqueia a luz e deixa sombra
  vec2 kdir = normalize(uKeyDir.xy + vec2(1e-5));
  float side = clamp(0.5 + 0.5 * dot(d * 2.0 - 1.0, kdir), 0.0, 1.0);
  vec2 toLight = kdir * uWall * (1.0 - uKeyDir.z * 0.5);
  float hard = mk(d + toLight * 0.85).g;
  float soft = mk(d + toLight).b;
  float occ = mix(hard, soft, clamp(uShadowSoft, 0.0, 1.0));
  float shadow = clamp(occ * 1.5, 0.0, 1.0) * uShadow * (1.0 - person);
  vec2 p = vec2(d.x * uAspect, d.y);
  vec2 bc = vec2(uBack.x * uAspect, uBack.y);
  float bd = distance(p, bc) / max(uBack.z, 0.05);
  float back = exp(-bd * bd * 2.2);
  vec3 wl = vec3(amb) * (1.0 - shadow * 0.55) + uKeyCol * (uKeyPow * (0.25 + 0.55 * side) * (1.0 - shadow));
  vec3 wallLit = lin * wl + uBackCol * (uBackPow * back) * (lin * 1.4 + 0.1);

  vec3 outLin = mix(wallLit, personLit, person);
  gl_FragColor = vec4(pow(max(outLin, vec3(0.0)), vec3(1.0 / 2.2)), src.a);
}
"""
    }
}
