package com.soundless.app.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Posição do rosto ao longo do tempo (centro, 0..1 do quadro exibido), já suavizada. */
class FaceTrack(private val times: LongArray, private val xs: FloatArray, private val ys: FloatArray) {
    val isEmpty get() = times.isEmpty()
    val startMs get() = times.firstOrNull() ?: 0L
    val endMs get() = times.lastOrNull() ?: 0L
    /** Detecções por segundo (o trajeto denso serve para a câmera que segue). */
    val density get() = if (times.size < 2) 0f else times.size * 1000f / (times.last() - times.first()).coerceAtLeast(1)

    fun at(ms: Long): Pair<Float, Float>? {
        if (times.isEmpty()) return null
        if (ms <= times.first()) return xs.first() to ys.first()
        if (ms >= times.last()) return xs.last() to ys.last()
        var lo = 0
        var hi = times.lastIndex
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (times[mid] <= ms) lo = mid else hi = mid
        }
        val k = ((ms - times[lo]).toFloat() / (times[hi] - times[lo]).coerceAtLeast(1)).coerceIn(0f, 1f)
        return (xs[lo] + (xs[hi] - xs[lo]) * k) to (ys[lo] + (ys[hi] - ys[lo]) * k)
    }

    companion object {
        /**
         * Monta o trajeto a partir das detecções (null = sem rosto naquele instante):
         * preenche buracos, tira tremores (mediana de 5) e suaviza com zona morta,
         * para o enquadramento não ficar "nervoso".
         */
        fun build(samples: List<Pair<Long, Pair<Float, Float>?>>): FaceTrack? {
            val found = samples.filter { it.second != null }
            if (found.size < 2 && samples.size > 4) return null
            if (found.isEmpty()) return null
            val t = samples.map { it.first }.toLongArray()
            val x = FloatArray(t.size)
            val y = FloatArray(t.size)
            // preenche com o vizinho conhecido mais próximo
            for (i in t.indices) {
                val p = samples[i].second ?: found.minBy { abs(it.first - t[i]) }.second!!
                x[i] = p.first; y[i] = p.second
            }
            fun median5(a: FloatArray) = FloatArray(a.size) { i ->
                val w = (max(0, i - 2)..min(a.lastIndex, i + 2)).map { a[it] }.sorted()
                w[w.size / 2]
            }
            val mx = median5(x)
            val my = median5(y)
            // seguidor com zona morta: só anda quando o rosto sai ~4% do centro atual
            val sx = FloatArray(t.size)
            val sy = FloatArray(t.size)
            sx[0] = mx[0]; sy[0] = my[0]
            for (i in 1 until t.size) {
                val dx = mx[i] - sx[i - 1]
                val dy = my[i] - sy[i - 1]
                sx[i] = sx[i - 1] + if (abs(dx) > 0.04f) dx * 0.55f else dx * 0.12f
                sy[i] = sy[i - 1] + if (abs(dy) > 0.04f) dy * 0.55f else dy * 0.12f
            }
            return FaceTrack(t, sx, sy)
        }
    }
}

/** Estado da câmera virtual num instante. Coordenadas do quadro EXIBIDO. */
class MotionState {
    /** Zoom (≥ 1) em volta de (ax, ay), em 0..1 do quadro de saída. */
    var scale = 1f
    var ax = 0.5f
    var ay = 0.42f
    /** Deslocamento extra (tremida/chicote) em coordenadas NDC (−1..1). */
    var jx = 0f
    var jy = 0f
    /** Clarão branco 0..1. */
    var flash = 0f
    /** Escurecimento 0..1 (transição Escurecer). */
    var dark = 0f
    /** Luz quente 0..1 (transição Flare). */
    var flare = 0f
    /** Centro do enquadramento (formato diferente do original). */
    var fx = 0.5f
    var fy = 0.42f

    /** Zoom da câmera que segue (recorte centrado no rosto, ≥ 1). */
    var follow = 1f

    fun reset() {
        scale = 1f; ax = 0.5f; ay = 0.42f; jx = 0f; jy = 0f; flash = 0f; dark = 0f; flare = 0f; fx = 0.5f; fy = 0.42f; follow = 1f
    }
}

/**
 * Plano de movimento de câmera para o vídeo inteiro: zoom alternado, efeitos de entrada
 * em cada corte, aproximação lenta, zoom nas ênfases e o enquadramento que segue o rosto.
 * Tudo em função do tempo do ORIGINAL, então a prévia e a exportação ficam idênticas.
 */
class MotionPlan(
    val segments: List<LongRange>,
    val edit: VideoEdit,
    /** Palavras de ênfase (início..fim), para o zoom de ênfase. */
    private val impacts: List<LongRange>,
    private val face: FaceTrack?,
    /** Inícios de trecho que são cortes de verdade ou emendas de clipes (não só começo de frase). */
    private val hardStarts: Set<Long> = emptySet(),
    /** Transição escolhida em cada emenda de clipes (início do clipe → efeito). */
    private val junctionKinds: Map<Long, Transition> = emptyMap(),
    /** Correção de tremido (estabilização). */
    private val stab: StabTrack? = null,
) {
    /** Efeito de entrada de cada trecho (o "Automático" varia sem repetir). */
    private val kinds: List<Transition> = segments.indices.map { i ->
        junctionKinds[segments[i].first] ?: when (edit.transition) {
            Transition.Mix -> {
                val cycle = listOf(Transition.PunchIn, Transition.Impact, Transition.PunchIn, Transition.Flash, Transition.Whip, Transition.PunchIn, Transition.Shake)
                cycle[(i * 5 + i / 7) % cycle.size]
            }
            else -> edit.transition
        }
    }

    /**
     * Trajeto do rosto para a câmera que segue: grade de 40 ms suavizada para frente e para
     * trás (sem atraso), com zona morta proporcional à firmeza — parado parece tripé, e
     * quando a pessoa anda a câmera acompanha sem tranco.
     */
    private val followPath: Triple<Long, FloatArray, FloatArray>? = run {
        if (!edit.followCam || face == null || face.isEmpty) return@run null
        val t0 = face.startMs
        val n = ((face.endMs - t0) / GRID).toInt() + 2
        val x = FloatArray(n); val y = FloatArray(n)
        for (i in 0 until n) { val p = face.at(t0 + i * GRID)!!; x[i] = p.first; y[i] = p.second }
        val tau = 0.12f + 1.4f * edit.followSmooth.coerceIn(0f, 1f) // segundos
        val a = 1f - kotlin.math.exp(-(GRID / 1000f) / tau)
        val dead = 0.01f + 0.05f * edit.followSmooth.coerceIn(0f, 1f)
        fun pass(v: FloatArray, range: IntProgression) {
            var cur = v[range.first]
            for (i in range) {
                val d = v[i] - cur
                // dentro da zona morta, quase parado; fora, segue
                cur += if (abs(d) < dead) d * a * 0.15f else (d - kotlin.math.sign(d) * dead) * a + kotlin.math.sign(d) * dead * a * 0.15f
                v[i] = cur
            }
        }
        for (v in listOf(x, y)) { pass(v, 0 until n); pass(v, (n - 1) downTo 0) }
        Triple(t0, x, y)
    }

    private fun followAt(ms: Long): Pair<Float, Float>? {
        val p = followPath ?: return null
        val pos = ((ms - p.first).toFloat() / GRID).coerceIn(0f, (p.second.size - 1).toFloat())
        val i = pos.toInt().coerceAtMost(p.second.size - 2).coerceAtLeast(0)
        val k = pos - i
        return (p.second[i] + (p.second[i + 1] - p.second[i]) * k) to (p.third[i] + (p.third[i + 1] - p.third[i]) * k)
    }

    private fun segmentIndex(ms: Long): Int {
        if (segments.isEmpty()) return -1
        var lo = 0
        var hi = segments.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (segments[mid].first <= ms) lo = mid else hi = mid - 1
        }
        return lo
    }

    fun at(srcMs: Long, out: MotionState) {
        out.reset()
        val f = followAt(srcMs) ?: if (edit.followFace) face?.at(srcMs) else null
        if (f != null) {
            out.fx = f.first; out.fy = f.second
            out.ax = f.first; out.ay = f.second
        }
        if (edit.followCam) out.follow = edit.followZoom.coerceIn(1f, 2.5f)
        val i = segmentIndex(srcMs)
        if (i < 0) return
        val seg = segments[i]
        val t = (srcMs - seg.first).coerceAtLeast(0).toFloat()
        val k = edit.intensity.coerceIn(0f, 1f)
        var z = 1f

        val alternate = edit.transition == Transition.PunchIn || edit.transition == Transition.Mix
        if (alternate && i % 2 == 1) z *= 1f + 0.08f + 0.16f * k

        val kin = if (i > 0) kinds[i] else Transition.None
        val isHard = seg.first in hardStarts
        // efeitos de entrada
        if (i > 0 && (!kin.hardOnly || isHard)) when (kin) {
            Transition.Impact -> {
                val e = (t / 280f).coerceIn(0f, 1f)
                z *= 1f + (0.12f + 0.25f * k) * (1f - e) * (1f - e)
            }
            Transition.Flash -> {
                val d = (1f - t / (120f + 90f * k)).coerceIn(0f, 1f)
                out.flash = d * d * (0.55f + 0.4f * k)
            }
            Transition.Shake -> {
                val d = (1f - t / 280f).coerceIn(0f, 1f)
                if (d > 0f) {
                    val amp = (0.02f + 0.05f * k) * d
                    out.jx = amp * sin(t / 1000f * 2f * PI.toFloat() * 23f)
                    out.jy = amp * sin(t / 1000f * 2f * PI.toFloat() * 17f + 1.3f)
                    z = max(z, 1f + amp * 1.6f)
                }
            }
            Transition.Whip -> {
                val e = (t / 230f).coerceIn(0f, 1f)
                val r = (1f - e) * (1f - e) * (1f - e)
                if (r > 0f) {
                    val dir = if (i % 2 == 0) 1f else -1f
                    z = max(z, 1f + 0.55f * r)
                    out.jx = dir * r * 0.9f
                    out.flash = max(out.flash, r * 0.18f)
                }
            }
            Transition.Fade, Transition.FadeIn -> { val h = half(kin, k); if (t < h) out.dark = max(out.dark, 1f - t / h) }
            Transition.White -> { val h = half(kin, k); if (t < h) out.flash = max(out.flash, (1f - t / h) * 0.95f) }
            Transition.Flare -> {
                val h = half(kin, k)
                if (t < h) { val v = 1f - t / h; out.flare = max(out.flare, v * v); z *= 1f + 0.05f * v }
            }
            Transition.ZoomIn -> {
                val e = (t / 260f).coerceIn(0f, 1f)
                z *= 1f + 0.3f * (1f - e) * (1f - e)
            }
            else -> Unit
        }
        // efeitos de saída: o trecho anterior já prepara a entrada do próximo
        val next = segments.getOrNull(i + 1)
        if (next != null && next.first in hardStarts) {
            val kout = kinds[i + 1]
            val left = (seg.last - srcMs).toFloat().coerceAtLeast(0f)
            val h = half(kout, k)
            if (left < h) {
                val v = 1f - left / h
                when (kout) {
                    Transition.Fade, Transition.FadeOut -> out.dark = max(out.dark, v)
                    Transition.White -> out.flash = max(out.flash, v * 0.95f)
                    Transition.Flare -> { out.flare = max(out.flare, v * v); z *= 1f + 0.05f * v }
                    Transition.ZoomIn -> z *= 1f + 0.3f * v * v
                    else -> Unit
                }
            }
        }

        if (edit.slowZoom) z *= 1f + (0.03f + 0.05f * k) * (t / 6000f).coerceIn(0f, 1f)

        if (edit.emphasisZoom && impacts.isNotEmpty()) {
            var env = 0f
            for (r in impacts) {
                if (r.first > srcMs + 50) break
                if (r.first < seg.first) continue
                val since = (srcMs - r.first).toFloat()
                val after = (srcMs - r.last).toFloat()
                val v = when {
                    since < 0f -> 0f
                    since < 110f -> since / 110f
                    after <= 0f -> 1f
                    after < 320f -> 1f - after / 320f
                    else -> 0f
                }
                env = max(env, v)
            }
            val eased = env * env * (3f - 2f * env)
            z *= 1f + (0.07f + 0.10f * k) * eased
        }
        // estabilização: desloca o quadro contra o tremido, com uma aproximação fixa para não aparecer borda
        stab?.let { st ->
            if (st.at(srcMs, stabTmp)) {
                z *= st.zoom
                out.jx += stabTmp[0] * 2f * z
                out.jy -= stabTmp[1] * 2f * z
            }
        }
        out.scale = z.coerceIn(1f, 2.5f)
    }

    private val stabTmp = FloatArray(2)

    private fun half(t: Transition, k: Float): Float = when (t) {
        Transition.Fade, Transition.White -> 180f + 160f * k
        Transition.FadeIn, Transition.FadeOut -> 260f + 240f * k
        Transition.Flare -> 220f + 180f * k
        Transition.ZoomIn -> 220f + 120f * k
        else -> 200f
    }

    companion object {
        /**
         * Trechos para a câmera: os trechos que ficam após os cortes, divididos também no
         * começo das frases (blocos de legenda) quando o trecho é longo. Assim os efeitos
         * aparecem mesmo sem corte de pausas, sempre num ponto natural da fala.
         */
        const val GRID = 40L

        fun segmentsFor(keep: List<LongRange>, doc: SubtitleDoc?, minLenMs: Long = 2500): List<LongRange> {
            val starts = doc?.takeIf { it.words.isNotEmpty() }?.cues()?.map { c -> doc.words[c.wordIdx.first()].startMs - 60 }
            val out = mutableListOf<LongRange>()
            for (seg in keep) {
                val points = mutableListOf<Long>()
                if (starts != null) {
                    var last = seg.first
                    for (p in starts) {
                        if (p - last >= minLenMs && seg.last - p >= minLenMs) { points += p; last = p }
                    }
                } else if (seg.last - seg.first > 6000) {
                    var p = seg.first + 4000
                    while (seg.last - p >= 2000) { points += p; p += 4000 }
                }
                var a = seg.first
                for (p in points) { out += a..p; a = p }
                out += a..seg.last
            }
            return out
        }

        /** Palavras de ênfase para o zoom: as destacadas pelo modo dinâmico ou as mais enfáticas na fala. */
        fun impactsFrom(doc: SubtitleDoc?, minGapMs: Long = 2200): List<LongRange> {
            if (doc == null) return emptyList()
            val out = mutableListOf<LongRange>()
            var last = Long.MIN_VALUE / 2
            for (w in doc.words) {
                val strong = w.style.scale != null && (w.style.scale ?: 1f) > 1.15f || w.prominence > 0.6f
                if (strong && w.startMs - last >= minGapMs) {
                    out += w.startMs..maxOf(w.endMs, w.startMs + 200)
                    last = w.startMs
                }
            }
            return out
        }
    }
}

/**
 * Matemática do enquadramento + câmera virtual, em NDC (−1..1, y para cima), no espaço do
 * quadro EXIBIDO. Retorna a matriz 3×3 (linha a linha) que leva o quadro de entrada à saída.
 */
object Camera {
    /** coerceIn que não quebra quando o arredondamento deixa lo > hi. */
    private fun clamp(v: Float, lo: Float, hi: Float) = if (lo > hi) (lo + hi) / 2f else v.coerceIn(lo, hi)

    /**
     * [srcAspect] = largura/altura do vídeo exibido; [dstAspect] = formato de saída (null = igual).
     * Preenche [m] (9 floats, linha a linha).
     */
    fun matrix(srcAspect: Float, dstAspect: Float?, s: MotionState, m: FloatArray) {
        // 1) enquadramento: o quadro é esticado no eixo que sobra (corte) e deslocado para o rosto
        var sx = 1f
        var sy = 1f
        if (dstAspect != null && abs(dstAspect - srcAspect) > 0.01f) {
            if (dstAspect < srcAspect) sx = srcAspect / dstAspect else sy = dstAspect / srcAspect
        }
        // câmera que segue: recorte maior nos dois eixos, centrado no rosto
        if (s.follow > 1f) { sx *= s.follow; sy *= s.follow }
        val fxN = 2f * s.fx - 1f
        val fyN = 1f - 2f * s.fy
        val tx = clamp(-sx * fxN, -(sx - 1f), sx - 1f)
        val ty = clamp(-sy * fyN, -(sy - 1f), sy - 1f)

        // 2) zoom em volta da âncora (posição do rosto já no quadro de saída)
        val z = s.scale
        val axN = (sx * (2f * s.ax - 1f) + tx).coerceIn(-1f, 1f)
        val ayN = (sy * (1f - 2f * s.ay) + ty).coerceIn(-1f, 1f)
        // p' = a + z * (C p - a) + j, com C p = (sx x + tx, sy y + ty)
        val a = z * sx
        val d = z * sy
        var ox = axN + z * (tx - axN)
        var oy = ayN + z * (ty - ayN)
        // 3) tremida/chicote, limitado para nunca mostrar borda preta
        val left = -a + ox
        val right = a + ox
        val bottom = -d + oy
        val top = d + oy
        val jx = clamp(s.jx, 1f - right, -1f - left)
        val jy = clamp(s.jy, 1f - top, -1f - bottom)
        ox += jx
        oy += jy
        m[0] = a; m[1] = 0f; m[2] = ox
        m[3] = 0f; m[4] = d; m[5] = oy
        m[6] = 0f; m[7] = 0f; m[8] = 1f
    }
}


/**
 * Correção de tremido calculada no aparelho: para cada instante, quanto deslocar o quadro
 * (frações da largura/altura) para seguir um caminho suave em vez do caminho tremido.
 */
class StabTrack(private val stepMs: Int, private val xy: FloatArray, val zoom: Float) {
    private val n = xy.size / 2
    fun at(ms: Long, out: FloatArray): Boolean {
        if (n < 2) return false
        val f = (ms.toFloat() / stepMs).coerceIn(0f, (n - 1).toFloat())
        val i = f.toInt().coerceAtMost(n - 2); val k = f - i
        out[0] = xy[i * 2] + (xy[i * 2 + 2] - xy[i * 2]) * k
        out[1] = xy[i * 2 + 1] + (xy[i * 2 + 3] - xy[i * 2 + 1]) * k
        return true
    }
}
