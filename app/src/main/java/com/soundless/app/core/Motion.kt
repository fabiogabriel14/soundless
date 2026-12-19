package com.soundless.app.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Uma detecção de rosto: centro (x, y) e altura do rosto, tudo em 0..1 do quadro exibido. */
data class FaceSample(val t: Long, val x: Float, val y: Float, val h: Float)

/**
 * Posição e tamanho do rosto ao longo do tempo (0..1 do quadro exibido).
 * [precise] = trajeto denso, quadro a quadro (para travar a cabeça): sem atraso nem zona morta.
 */
class FaceTrack(
    private val times: LongArray,
    private val xs: FloatArray,
    private val ys: FloatArray,
    private val hs: FloatArray = FloatArray(times.size) { 0.25f },
    val precise: Boolean = false,
) {
    val isEmpty get() = times.isEmpty()
    val startMs get() = times.firstOrNull() ?: 0L
    val endMs get() = times.lastOrNull() ?: 0L
    /** Detecções por segundo (o trajeto denso serve para a câmera que segue). */
    val density get() = if (times.size < 2) 0f else times.size * 1000f / (times.last() - times.first()).coerceAtLeast(1)
    /** Altura típica do rosto (mediana): perto da câmera = grande. */
    val medianSize: Float by lazy { if (hs.isEmpty()) 0.25f else hs.sorted()[hs.size / 2] }
    /** Altura típica do rosto na tela (0 = topo): a composição natural do vídeo. */
    val medianY: Float by lazy { if (ys.isEmpty()) 0.42f else ys.sorted()[ys.size / 2] }

    private fun idx(ms: Long): Pair<Int, Float>? {
        if (times.isEmpty()) return null
        if (ms <= times.first()) return 0 to 0f
        if (ms >= times.last()) return times.lastIndex to 0f
        var lo = 0
        var hi = times.lastIndex
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (times[mid] <= ms) lo = mid else hi = mid
        }
        return lo to ((ms - times[lo]).toFloat() / (times[hi] - times[lo]).coerceAtLeast(1)).coerceIn(0f, 1f)
    }

    private fun lerp(a: FloatArray, i: Int, k: Float) = if (k == 0f || i >= a.lastIndex) a[i] else a[i] + (a[i + 1] - a[i]) * k

    fun at(ms: Long): Pair<Float, Float>? = idx(ms)?.let { (i, k) -> lerp(xs, i, k) to lerp(ys, i, k) }

    fun sizeAt(ms: Long): Float? = idx(ms)?.let { (i, k) -> lerp(hs, i, k) }

    companion object {
        /** Compatível com o rastreamento leve antigo (sem tamanho). */
        fun build(samples: List<Pair<Long, Pair<Float, Float>?>>): FaceTrack? =
            fromSamples(samples.map { (t, p) -> t to p?.let { FaceSample(t, it.first, it.second, 0.25f) } }, precise = false)

        /**
         * Monta o trajeto a partir das detecções (null = sem rosto naquele instante).
         * Buracos são preenchidos por interpolação entre as detecções vizinhas.
         * Preciso: só tira picos isolados (mediana de 3), sem suavizar (quem suaviza é o
         * plano de câmera, sem atraso). Leve: mediana de 5 e zona morta, para enquadrar calmo.
         */
        fun fromSamples(samples: List<Pair<Long, FaceSample?>>, precise: Boolean): FaceTrack? {
            val found = samples.mapIndexedNotNull { i, s -> s.second?.let { i } }
            if (found.isEmpty() || found.size < 2 && samples.size > 4) return null
            val n = samples.size
            val t = LongArray(n) { samples[it].first }
            val x = FloatArray(n); val y = FloatArray(n); val h = FloatArray(n)
            var j = 0
            for (i in 0 until n) {
                while (j < found.lastIndex && found[j + 1] <= i) j++
                val a = found[j]
                val b = if (found[j] < i && j < found.lastIndex) found[j + 1] else a
                val sa = samples[a].second!!
                val sb = samples[b].second!!
                val k = if (b == a) 0f else ((t[i] - t[a]).toFloat() / (t[b] - t[a]).coerceAtLeast(1)).coerceIn(0f, 1f)
                // antes da primeira detecção, repete a primeira
                val src = if (i < found.first()) samples[found.first()].second!! else null
                x[i] = src?.x ?: (sa.x + (sb.x - sa.x) * k)
                y[i] = src?.y ?: (sa.y + (sb.y - sa.y) * k)
                h[i] = src?.h ?: (sa.h + (sb.h - sa.h) * k)
            }
            fun median(a: FloatArray, r: Int) = FloatArray(a.size) { i ->
                val w = (max(0, i - r)..min(a.lastIndex, i + r)).map { a[it] }.sorted()
                w[w.size / 2]
            }
            if (precise) return FaceTrack(t, median(x, 1), median(y, 1), median(h, 2), precise = true)
            val mx = median(x, 2)
            val my = median(y, 2)
            // seguidor com zona morta: só anda quando o rosto sai ~4% do centro atual
            val sx = FloatArray(n)
            val sy = FloatArray(n)
            sx[0] = mx[0]; sy[0] = my[0]
            for (i in 1 until n) {
                val dx = mx[i] - sx[i - 1]
                val dy = my[i] - sy[i - 1]
                sx[i] = sx[i - 1] + if (abs(dx) > 0.04f) dx * 0.55f else dx * 0.12f
                sy[i] = sy[i - 1] + if (abs(dy) > 0.04f) dy * 0.55f else dy * 0.12f
            }
            return FaceTrack(t, sx, sy, median(h, 2))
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
    /** Centro do enquadramento (formato diferente do original). */
    var fx = 0.5f
    var fy = 0.42f

    /** Zoom da câmera que segue (recorte centrado no rosto, ≥ 1). */
    var follow = 1f
    /** Travar a cabeça: o rosto fica no centro exato (aproxima o que precisar para isso). */
    var lockCenter = false
    /**
     * Altura onde a cabeça travada fica (0..1 do quadro de saída). Medido em vídeo viral de
     * "camera tracking": centro exato na horizontal, e na vertical a altura natural do vídeo.
     */
    var lockY = 0.5f
    /** Desfoque de movimento: direcional (uv) e radial (zoom), e separação de cor (uv). */
    var blurX = 0f
    var blurY = 0f
    var zoomBlur = 0f
    var rgb = 0f

    fun reset() {
        scale = 1f; ax = 0.5f; ay = 0.42f; jx = 0f; jy = 0f; flash = 0f; fx = 0.5f; fy = 0.42f; follow = 1f; lockCenter = false; lockY = 0.5f
        blurX = 0f; blurY = 0f; zoomBlur = 0f; rgb = 0f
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
) {
    /** Efeito de entrada de cada trecho (o "Automático" varia sem repetir). */
    private val kinds: List<Transition> = segments.indices.map { i ->
        when (edit.transition) {
            Transition.Mix -> {
                val cycle = listOf(Transition.PunchIn, Transition.Impact, Transition.InOut, Transition.PunchIn)
                cycle[(i * 5 + i / 7) % cycle.size]
            }
            // projetos antigos: flash, tremida e chicote viram zoom de impacto
            Transition.Flash, Transition.Shake, Transition.Whip -> Transition.Impact
            else -> edit.transition
        }
    }

    /**
     * Ênfases espaçadas: no máximo um zoom a cada ~3,5 s. Antes cada palavra forte dava zoom
     * e a câmera ficava indo e vindo o tempo todo.
     */
    private val spacedImpacts: List<LongRange> = run {
        val out = mutableListOf<LongRange>()
        for (r in impacts.sortedBy { it.first }) if (out.isEmpty() || r.first - out.last().first >= 3500) out += r
        out
    }

    /**
     * Trajeto do rosto para a câmera que segue: grade de 40 ms suavizada para frente e para
     * trás (sem atraso), com zona morta proporcional à firmeza — parado parece tripé, e
     * quando a pessoa anda a câmera acompanha sem tranco.
     */
    private val lock = edit.followSmooth < 0.05f

    /** Zoom da cabeça travada ao longo do tempo: rosto sempre do mesmo tamanho na tela. */
    private var lockZoom: FloatArray? = null

    private val followPath: Triple<Long, FloatArray, FloatArray>? = run {
        if (!edit.followCam || face == null || face.isEmpty) return@run null
        val t0 = face.startMs
        val n = ((face.endMs - t0) / GRID).toInt() + 2
        val x = FloatArray(n); val y = FloatArray(n)
        for (i in 0 until n) { val p = face.at(t0 + i * GRID)!!; x[i] = p.first; y[i] = p.second }
        if (lock && face.precise) {
            // tamanho: quanto aproximar para o rosto ficar do tamanho de sempre (a mediana)
            val ref = face.medianSize
            val zs = FloatArray(n) { i -> (ref / (face.sizeAt(t0 + i * GRID) ?: ref).coerceAtLeast(0.02f)).coerceIn(0.6f, 2.2f) }
            val az = 1f - kotlin.math.exp(-(GRID / 1000f) / 0.18f)
            var c = zs[0]; for (i in 0 until n) { c += (zs[i] - c) * az; zs[i] = c }
            c = zs[n - 1]; for (i in n - 1 downTo 0) { c += (zs[i] - c) * az; zs[i] = c }
            // aproximação base: a menor que deixa centralizar o rosto em quase todo o vídeo
            // (95%) sem ter que aproximar a mais nos cantos, senão o tamanho da cabeça muda
            val ty = 1f - 2f * (face.medianY.coerceIn(0.2f, 0.6f))
            val ratio = FloatArray(n) { i ->
                val fxN = abs(2f * x[i] - 1f); val fyN = 1f - 2f * y[i]
                var k = 1f
                while (k < 3f && (k * fxN > k - 1f || abs(ty - k * fyN) > k - 1f)) k += 0.02f
                k / zs[i]
            }
            val base = maxOf(edit.followZoom, ratio.sorted()[(n * 0.95f).toInt().coerceAtMost(n - 1)]).coerceAtMost(2.4f)
            for (i in 0 until n) zs[i] = zs[i] * base / edit.followZoom.coerceAtLeast(1f)
            lockZoom = zs
        }
        // "Travar a cabeça" (firmeza zero): a cabeça fica parada na tela e o cenário é que se
        // move, como o rastreamento de câmera dos editores de vídeo curto
        val tau = if (lock) (if (face.precise) 0.035f else 0.06f) else 0.12f + 1.4f * edit.followSmooth.coerceIn(0f, 1f) // segundos
        val a = 1f - kotlin.math.exp(-(GRID / 1000f) / tau)
        val dead = if (lock) 0f else 0.01f + 0.05f * edit.followSmooth.coerceIn(0f, 1f)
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

    /**
     * Lista automática de efeitos, montada a partir do estilo escolhido (efeito no corte,
     * ênfase, aproximação lenta). É o que a tela mostra e o ponto de partida da edição à mão.
     */
    val autoFx: List<CamFx> by lazy {
        val k = edit.intensity.coerceIn(0f, 1f)
        val lvl = if (k < 0.34f) 0 else if (k < 0.67f) 1 else 2
        val out = mutableListOf<CamFx>()
        val alternate = edit.transition == Transition.PunchIn || edit.transition == Transition.Mix
        for ((i, seg) in segments.withIndex()) {
            val len = (seg.last - seg.first).toInt()
            if (alternate && i % 2 == 1 && len > 200) out += CamFx(seg.first, CamMove.Zoom, len, 0, inMs = 0, outMs = 0)
            if (i == 0) continue
            when (kinds[i]) {
                Transition.Impact -> out += CamFx(seg.first, CamMove.Zoom, 350, lvl, inMs = 0, outMs = 300)
                Transition.Flash -> out += CamFx(seg.first, CamMove.Flash, 220, lvl)
                Transition.Shake -> out += CamFx(seg.first, CamMove.Shake, 300, lvl)
                Transition.Whip -> out += CamFx(seg.first, CamMove.Whip, 260, lvl)
                Transition.InOut -> if (edit.transition != Transition.InOut || i % 2 == 1) {
                    val hold = min(1300f + 700f * k, len - 120f)
                    if (hold > 500f) out += CamFx(seg.first, CamMove.Zoom, hold.toInt(), lvl, inMs = 300, outMs = 300)
                }
                else -> Unit
            }
        }
        if (edit.slowZoom) for (seg in segments) {
            val len = (seg.last - seg.first).toInt()
            if (len > 600) out += CamFx(seg.first, CamMove.SlowZoom, len, lvl, inMs = 0, outMs = 0)
        }
        if (edit.emphasisZoom) for (r in spacedImpacts) {
            out += CamFx(r.first, CamMove.Zoom, ((r.last - r.first).toInt() + 600).coerceAtLeast(900), lvl, inMs = 300, outMs = 300)
        }
        out.sortedBy { it.atMs }
    }

    /**
     * Sugestão pronta, no padrão dos vídeos falados: zoom seco de 110% em um corte sim, um não
     * (disfarça o pulo), e zoom suave de 120% nas frases fortes (no máximo um a cada 3,5 s).
     */
    fun suggested(): List<CamFx> {
        val out = mutableListOf<CamFx>()
        for ((i, seg) in segments.withIndex()) {
            val len = (seg.last - seg.first).toInt()
            if (i % 2 == 1 && len > 400) out += CamFx(seg.first, CamMove.Zoom, len, 0, inMs = 0, outMs = 0)
        }
        for (r in spacedImpacts) {
            val inside = out.any { r.first in it.atMs..it.endMs }
            if (!inside) out += CamFx((r.first - 150).coerceAtLeast(0), CamMove.Zoom, ((r.last - r.first).toInt() + 700).coerceAtLeast(1000), 1, inMs = 300, outMs = 300)
        }
        return out.sortedBy { it.atMs }
    }

    private val manualFx: List<CamFx> = edit.fx.sortedBy { it.atMs }

    /** Efeitos que valem agora: os marcados à mão, ou o automático. */
    val effects: List<CamFx> get() = if (edit.fxManual) manualFx else autoFx

    fun at(srcMs: Long, out: MotionState) {
        out.reset()
        val f = followAt(srcMs) ?: if (edit.followFace) face?.at(srcMs) else null
        if (f != null) {
            out.fx = f.first; out.fy = f.second
            out.ax = f.first; out.ay = f.second
        }
        if (edit.followCam) {
            out.follow = edit.followZoom.coerceIn(1f, 2.5f)
            if (lock && followPath != null) {
                out.lockCenter = true
                out.lockY = face?.medianY?.coerceIn(0.2f, 0.6f) ?: 0.42f
                lockZoom?.let { zs ->
                    val p = followPath
                    val i = ((srcMs - p.first) / GRID).toInt().coerceIn(0, zs.lastIndex)
                    out.follow = (out.follow * zs[i]).coerceIn(1f, 3f)
                }
            }
        }
        val list = effects
        var z = 1f
        var centerK = 0f   // quanto do zoom atual é "no centro" (e não no rosto)
        for ((idx, e) in list.withIndex()) {
            if (e.atMs > srcMs) break
            if (srcMs >= e.endMs) continue
            val t = (srcMs - e.atMs).toFloat()
            val dur = e.durMs.coerceAtLeast(40).toFloat()
            val str = e.level.coerceIn(0, 2) / 2f
            when (e.move) {
                CamMove.Zoom -> if (e.steps.isNotEmpty()) {
                    // zoom em etapas: vai, segura, volta, vai de novo... cada etapa no seu ritmo
                    val zz = e.zoomAt(t)
                    z *= zz
                    val peak = e.steps.maxOf { it.scale }.coerceAtLeast(1.001f)
                    if (e.center) centerK = max(centerK, ((zz - 1f) / (peak - 1f)).coerceIn(0f, 1f))
                    // desfoque radial nas mudanças rápidas
                    val speed = abs(e.zoomAt(t + 20f) - e.zoomAt(t - 20f)) / 0.04f
                    if (speed > 0.4f) out.zoomBlur = max(out.zoomBlur, (speed - 0.4f) * 0.015f)
                } else zoomSimple(e, t, dur).let { (zz, k, blur) ->
                    z *= zz
                    if (e.center) centerK = max(centerK, k)
                    if (blur > 0f) out.zoomBlur = max(out.zoomBlur, blur)
                }
                CamMove.SlowZoom -> {
                    val inT = e.inEff.toFloat(); val outT = e.outEff.toFloat()
                    val inK = if (e.move == CamMove.SlowZoom) Ease.Smooth.of(t / dur) else if (inT > 0f) Ease.Smooth.of(t / inT) else 1f
                    val outK = if (outT > 0f) Ease.Smooth.of((dur - t) / outT) else 1f
                    val k = min(inK, outK)
                    z *= 1f + (e.scale - 1f) * k
                    if (e.center) centerK = max(centerK, k)
                    // desfoque radial proporcional à velocidade do zoom (só nas rampas rápidas)
                    val ramp = when {
                        e.move == CamMove.Zoom && inT > 0f && t < inT -> (e.scale - 1f) / (inT / 1000f)
                        outT > 0f && dur - t < outT -> (e.scale - 1f) / (outT / 1000f)
                        else -> 0f
                    }
                    val phase = when {
                        e.move == CamMove.Zoom && inT > 0f && t < inT -> t / inT
                        outT > 0f && dur - t < outT -> (dur - t) / outT
                        else -> 1f
                    }
                    if (ramp > 0.4f) out.zoomBlur = max(out.zoomBlur, (ramp - 0.4f) * 0.03f * sin(phase * PI.toFloat()))
                }
                CamMove.ZoomOut -> {
                    // começa perto (corte seco) e abre devagar até o quadro normal
                    val k = 1f - Ease.Smooth.of(t / dur)
                    z *= 1f + (e.scale - 1f) * k
                    if (e.center) centerK = max(centerK, k)
                }
                CamMove.Flash -> {
                    val d = 1f - t / dur
                    out.flash = max(out.flash, d * d * (0.35f + 0.55f * str))
                }
                CamMove.Shake -> {
                    val d = 1f - t / dur
                    val a = (0.012f + 0.05f * str) * d
                    out.jx = a * sin(t / 1000f * 2f * PI.toFloat() * 23f)
                    out.jy = a * sin(t / 1000f * 2f * PI.toFloat() * 17f + 1.3f)
                    z = max(z, 1f + a * 1.6f)
                    out.blurY = max(out.blurY, a * 0.25f)
                }
                CamMove.Whip -> {
                    val r = 1f - Ease.Smooth.of(t / dur)
                    val dir = if (idx % 2 == 0) 1f else -1f
                    z = max(z, 1f + (0.2f + 0.35f * str) * r)
                    out.jx = dir * r * 0.9f
                    out.flash = max(out.flash, r * 0.12f)
                    out.blurX = dir * (0.05f + 0.08f * str) * sin(r * PI.toFloat())
                }
                CamMove.Glitch -> {
                    // trancos curtos: a cada 50 ms um deslocamento e uma separação de cor novos
                    val step = (t / 50f).toInt()
                    val h1 = ((step * 1103515245 + 12345) ushr 8 and 0xFFFF) / 65535f
                    val h2 = ((step * 214013 + 2531011) ushr 8 and 0xFFFF) / 65535f
                    val d = 1f - 0.5f * (t / dur)
                    out.rgb = max(out.rgb, (0.003f + 0.01f * str) * (0.4f + h1) * d)
                    out.jx = (h2 - 0.5f) * (0.02f + 0.04f * str) * d
                    z = max(z, 1f + 0.03f * h1 * d)
                }
            }
        }
        out.scale = z.coerceIn(1f, 2.5f)
        if (centerK > 0f) {
            // zoom no centro do quadro: a âncora vai do rosto para o meio
            out.ax += (0.5f - out.ax) * centerK
            out.ay += (0.5f - out.ay) * centerK
        }
    }

    /** Zoom simples (entrada, meio, saída): (zoom, quanto do máximo, desfoque radial). */
    private fun zoomSimple(e: CamFx, t: Float, dur: Float): Triple<Float, Float, Float> {
        val inT = e.inEff.toFloat(); val outT = e.outEff.toFloat()
        val inK = if (inT > 0f) Ease.Smooth.of(t / inT) else 1f
        val outK = if (outT > 0f) Ease.Smooth.of((dur - t) / outT) else 1f
        val k = min(inK, outK)
        val ramp = when {
            inT > 0f && t < inT -> (e.scale - 1f) / (inT / 1000f)
            outT > 0f && dur - t < outT -> (e.scale - 1f) / (outT / 1000f)
            else -> 0f
        }
        val phase = when {
            inT > 0f && t < inT -> t / inT
            outT > 0f && dur - t < outT -> (dur - t) / outT
            else -> 1f
        }
        val blur = if (ramp > 0.4f) (ramp - 0.4f) * 0.03f * sin(phase * PI.toFloat()) else 0f
        return Triple(1f + (e.scale - 1f) * k, k, blur)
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
        // travar a cabeça: rosto no centro na horizontal e na altura [lockY]
        val tyT = if (s.lockCenter) 1f - 2f * s.lockY else 0f
        if (s.lockCenter) {
            // aproxima o mínimo para isso caber sem mostrar borda: |alvo − s·f| ≤ s − 1
            var k = 1f
            val kMax = 3.2f / maxOf(sx, sy)
            while (k < kMax && (abs(sx * k * fxN) > sx * k - 1f || abs(tyT - sy * k * fyN) > sy * k - 1f)) k += 0.02f
            sx *= k; sy *= k
        }
        val tx = clamp(-sx * fxN, -(sx - 1f), sx - 1f)
        val ty = clamp(tyT - sy * fyN, -(sy - 1f), sy - 1f)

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
