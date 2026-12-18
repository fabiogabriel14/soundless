package com.soundless.app.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/**
 * Efeitos sonoros das legendas. Sintetizados no aparelho: nada para baixar.
 * [naturalMs] é a duração normal; os que têm [stretch] esticam até onde você arrastar.
 */
enum class SubSfx(val label: String, val naturalMs: Int, val stretch: Boolean = false, val group: String = "Passagem") {
    None("Sem som", 0),
    Whoosh("Whoosh", 550, true),
    Swoosh("Passagem", 300, true),
    BassWhoosh("Whoosh grave", 650, true),
    Reverse("Sugada", 700, true, "Passagem"),
    Riser("Subida", 1200, true, "Passagem"),
    TapeStop("Fita parando", 700, true, "Passagem"),
    Thump("Impacto", 450, false, "Impacto"),
    AirHit("Impacto com ar", 700, false, "Impacto"),
    Crash("Batida longa", 1100, false, "Impacto"),
    SubDrop("Grave caindo", 1000, true, "Impacto"),
    Pop("Pop", 160, false, "Toque"),
    Click("Clique", 60, false, "Toque"),
    DoubleClick("Clique duplo", 160, false, "Toque"),
    Shutter("Foto", 180, false, "Toque"),
    Blips("Bips", 260, false, "Toque"),
    Typing("Teclado", 800, true, "Toque"),
    Ding("Ding", 1200, false, "Brilho"),
    Sparkle("Brilho", 900, false, "Brilho"),
    Zap("Zap", 800, true, "Brilho"),
    Glitch("Glitch", 600, true, "Brilho"),
    Boing("Boing", 600, false, "Brilho"),
}

/**
 * Um som colocado à mão: começa em [atMs] (tempo do vídeo original) e vai até [atMs] + duração.
 * [durMs] = 0 usa a duração natural do som.
 */
data class SubSound(
    val atMs: Long,
    val kind: SubSfx,
    val durMs: Int = 0,
    val db: Float = -12f,
    /** Som da biblioteca (LibSound.id); null nos projetos antigos, que usam [kind]. */
    val src: String? = null,
    /** Duração completa do som da biblioteca. [durMs] menor corta o final (com fade). */
    val srcMs: Int = 0,
) {
    val lengthMs get() = when {
        src != null -> (if (durMs in 1 until srcMs) durMs else srcMs).toLong()
        durMs > 0 && kind.stretch -> durMs.toLong()
        else -> kind.naturalMs.toLong()
    }
    val endMs get() = atMs + lengthMs
}

/**
 * Efeitos sonoros curtos e limpos, feitos em camadas como num banco de sons de estúdio:
 * envelopes suaves (sem estalo), filtros que tiram a aspereza e corpo grave onde precisa.
 */
object SfxSynth {
    /** Gera o som em [rate] Hz (mono, -1..1). [pitch] varia um pouco a cada vez (0.95..1.05). */
    fun render(kind: SubSfx, rate: Int, pitch: Float = 1f, durMs: Int = 0): FloatArray {
        val p = pitch.coerceIn(0.85f, 1.15f)
        val d = (if (durMs > 0 && kind.stretch) durMs else kind.naturalMs).coerceIn(40, 8000) / 1000f
        val out = when (kind) {
            SubSfx.None -> return FloatArray(0)
            SubSfx.Whoosh -> whoosh(rate, d, 260f * p, 2600f * p, body = 0.35f)
            SubSfx.Swoosh -> whoosh(rate, d, 900f * p, 5200f * p, body = 0.1f)
            SubSfx.BassWhoosh -> whoosh(rate, d, 110f * p, 900f * p, body = 0.9f)
            SubSfx.Reverse -> reverse(rate, d, p)
            SubSfx.Riser -> riser(rate, d, p)
            SubSfx.TapeStop -> tapeStop(rate, d, p)
            SubSfx.Pop -> pop(rate, p)
            SubSfx.Click -> click(rate, p)
            SubSfx.DoubleClick -> overlay(rate, 0.16f, listOf(0f to click(rate, p), 0.085f to click(rate, p * 0.92f)))
            SubSfx.Shutter -> shutter(rate, p)
            SubSfx.Blips -> blips(rate, p)
            SubSfx.Typing -> typing(rate, d, p)
            SubSfx.Thump -> thump(rate, p)
            SubSfx.AirHit -> airHit(rate, p)
            SubSfx.Crash -> crash(rate, p)
            SubSfx.SubDrop -> subDrop(rate, d, p)
            SubSfx.Ding -> ding(rate, p)
            SubSfx.Sparkle -> sparkle(rate, p)
            SubSfx.Zap -> zap(rate, d, p)
            SubSfx.Glitch -> glitch(rate, d, p)
            SubSfx.Boing -> boing(rate, p)
        }
        fadeEdges(out, rate)
        normalize(out, 0.8f)
        return out
    }

    /** Ruído rosa (mais natural que o branco) por um passa-banda que sobe, com corpo grave opcional. */
    private fun whoosh(rate: Int, dur: Float, f0: Float, f1: Float, body: Float): FloatArray {
        val n = (rate * dur).toInt()
        val out = FloatArray(n)
        val noise = pink(n, 0x51A3L)
        val bp1 = Svf(); val bp2 = Svf()
        val pi = PI.toFloat()
        for (i in 0 until n) {
            val t = i / n.toFloat()
            // sobe rápido e desce longo, com curva suave (cosseno)
            val env = if (t < 0.38f) 0.5f - 0.5f * cos(pi * t / 0.38f) else (0.5f + 0.5f * cos(pi * (t - 0.38f) / 0.62f)).pow(1.6f)
            val f = f0 * (f1 / f0).pow(sin(t * pi / 2f))
            // dois filtros em série: o som fica "redondo", sem chiado áspero
            val a = bp1.band(noise[i], f, 1.4f, rate)
            val b = bp2.band(a, f * 1.05f, 1.1f, rate)
            out[i] = b * env
        }
        if (body > 0f) {
            // grave por baixo: dá peso de "passagem de câmera"
            val low = Svf()
            for (i in 0 until n) {
                val t = i / n.toFloat()
                val env = sin(pi * t).pow(2f)
                out[i] += low.low(noise[i], 180f, 0.8f, rate) * env * body * 3f
            }
        }
        return out
    }

    /** Pop: bolha curta, tom que cai, com ataque suave (sem estalo duro). */
    private fun pop(rate: Int, p: Float): FloatArray {
        val n = (rate * 0.16f).toInt()
        val out = FloatArray(n)
        var ph = 0.0
        for (i in 0 until n) {
            val t = i / rate.toFloat()
            val f = (180f + 620f * exp(-t * 55f)) * p
            ph += 2.0 * PI * f / rate
            val env = (1f - exp(-t * 900f)) * exp(-t * 26f)
            // segundo harmônico leve dá o "plop" arredondado
            out[i] = (sin(ph).toFloat() + 0.18f * sin(2 * ph).toFloat()) * env
        }
        return out
    }

    /** Clique suave de interface: tique curto filtrado + leve corpo. */
    private fun click(rate: Int, p: Float): FloatArray {
        val n = (rate * 0.06f).toInt()
        val out = FloatArray(n)
        val noise = pink(n, 0x77L)
        val f = Svf()
        var ph = 0.0
        for (i in 0 until n) {
            val t = i / rate.toFloat()
            ph += 2.0 * PI * 1900f * p / rate
            val tick = f.band(noise[i], 3200f * p, 2.5f, rate) * exp(-t * 260f)
            val tone = sin(ph).toFloat() * exp(-t * 140f) * 0.35f
            out[i] = (tick + tone) * (1f - exp(-t * 4000f))
        }
        return out
    }

    /** Impacto: grave profundo com transiente abafado, como um "boom" de corte. */
    private fun thump(rate: Int, p: Float): FloatArray {
        val n = (rate * 0.45f).toInt()
        val out = FloatArray(n)
        val noise = pink(n, 0x99L)
        val lp = Svf()
        var ph = 0.0
        val norm = kotlin.math.tanh(1.6f)
        for (i in 0 until n) {
            val t = i / rate.toFloat()
            val f = (48f + 70f * exp(-t * 18f)) * p
            ph += 2.0 * PI * f / rate
            val sub = sin(ph).toFloat() * exp(-t * 7f)
            val hit = lp.low(noise[i], 900f, 0.7f, rate) * exp(-t * 45f) * 0.9f
            // saturação suave: mais presença em alto-falante de celular
            val x = (sub + hit) * (1f - exp(-t * 1500f))
            out[i] = kotlin.math.tanh(x * 1.6f) / norm
        }
        return out
    }

    /** Soma clipes em instantes (s) dentro de um som de [dur] s. */
    private fun overlay(rate: Int, dur: Float, parts: List<Pair<Float, FloatArray>>): FloatArray {
        val n = max((rate * dur).toInt(), parts.maxOf { (rate * it.first).toInt() + it.second.size })
        val out = FloatArray(n)
        for ((at, c) in parts) { val o = (rate * at).toInt(); for (i in c.indices) if (o + i < n) out[o + i] += c[i] }
        return out
    }

    /** Sugada: whoosh ao contrário, cresce até o fim e fecha com uma batida curta. */
    private fun reverse(rate: Int, dur: Float, p: Float): FloatArray {
        val n = (rate * dur).toInt()
        val out = FloatArray(n)
        val noise = pink(n, 0x3C1L)
        val bp = Svf(); val low = Svf()
        for (i in 0 until n) {
            val t = i / n.toFloat()
            val env = t.pow(2.6f) * (if (t > 0.97f) (1f - t) / 0.03f else 1f)
            val f = 300f * p * (4200f / 300f).pow(t)
            out[i] = (bp.band(noise[i], f, 1.2f, rate) + low.low(noise[i], 160f, 0.8f, rate) * 1.5f) * env
        }
        val hit = thump(rate, p)
        val at = (n - rate * 0.02f).toInt().coerceAtLeast(0)
        val res = FloatArray(at + hit.size)
        for (i in 0 until n) res[i] += out[i]
        for (i in hit.indices) res[at + i] += hit[i] * 0.6f
        return res
    }

    /** Subida: ruído e um tom que sobem juntos, criando expectativa; corta seco no fim. */
    private fun riser(rate: Int, dur: Float, p: Float): FloatArray {
        val n = (rate * dur).toInt()
        val out = FloatArray(n)
        val noise = pink(n, 0x5E5L)
        val bp = Svf()
        var ph = 0.0; var ph2 = 0.0
        for (i in 0 until n) {
            val t = i / n.toFloat()
            val env = t * t * (if (t > 0.985f) (1f - t) / 0.015f else 1f)
            val f = 300f * p * (6000f / 300f).pow(t)
            val tf = 180f * p * (1100f / 180f).pow(t)
            ph += 2.0 * PI * tf / rate; ph2 += 2.0 * PI * tf * 1.007 / rate
            val tone = (sin(ph) + sin(ph2)).toFloat() * 0.25f
            out[i] = (bp.band(noise[i], f, 1.6f, rate) * 1.2f + tone) * env
        }
        return out
    }

    /** Fita parando: o som desacelera e cai de tom até parar. */
    private fun tapeStop(rate: Int, dur: Float, p: Float): FloatArray {
        val n = (rate * dur).toInt()
        val out = FloatArray(n)
        val lp = Svf()
        var ph = 0.0
        for (i in 0 until n) {
            val t = i / n.toFloat()
            val sp = (1f - t).pow(1.6f)
            ph += 2.0 * PI * 330f * p * sp / rate
            val saw = (2.0 * ((ph / (2 * PI)) % 1.0) - 1.0).toFloat()
            out[i] = lp.low(saw, 200f + 5000f * sp, 0.9f, rate) * (1f - exp(-t * 80f)) * (0.3f + 0.7f * sp)
        }
        return out
    }

    /** Foto: obturador, dois estalos com um sopro de ruído entre eles. */
    private fun shutter(rate: Int, p: Float): FloatArray {
        val n = (rate * 0.18f).toInt()
        val noise = pink(n, 0xF07L)
        val bp = Svf()
        val air = FloatArray(n) { i -> val t = i / rate.toFloat(); bp.band(noise[i], 2600f * p, 1.2f, rate) * exp(-t * 60f) * 0.6f }
        return overlay(rate, 0.18f, listOf(0f to click(rate, p * 0.8f), 0f to air, 0.075f to click(rate, p * 0.65f)))
    }

    /** Bips: três toques agudos em sequência, como notificação. */
    private fun blips(rate: Int, p: Float): FloatArray {
        fun ping(f: Float): FloatArray {
            val n = (rate * 0.07f).toInt(); var ph = 0.0
            return FloatArray(n) { i -> val t = i / rate.toFloat(); ph += 2.0 * PI * f / rate; sin(ph).toFloat() * (1f - exp(-t * 3000f)) * exp(-t * 45f) }
        }
        return overlay(rate, 0.26f, listOf(0f to ping(1760f * p), 0.075f to ping(2350f * p), 0.15f to ping(2960f * p)))
    }

    /** Teclado: teclas batendo em ritmo irregular durante todo o som. */
    private fun typing(rate: Int, dur: Float, p: Float): FloatArray {
        val parts = mutableListOf<Pair<Float, FloatArray>>()
        var t = 0f; var seed = 0xA11L
        fun rnd(): Float { seed = seed * 6364136223846793005L + 1442695040888963407L; return ((seed ushr 33) and 0xFFFF) / 65535f }
        while (t < dur - 0.04f) {
            val n = (rate * 0.04f).toInt()
            val nz = pink(n, seed)
            val bp = Svf(); val lp = Svf()
            val f = (2400f + 1400f * rnd()) * p
            var ph = 0.0
            val key = FloatArray(n) { i ->
                val tt = i / rate.toFloat()
                ph += 2.0 * PI * 210f * p / rate
                bp.band(nz[i], f, 2f, rate) * exp(-tt * 220f) + lp.low(sin(ph).toFloat(), 400f, 0.7f, rate) * exp(-tt * 90f) * 0.5f
            }
            parts += t to key
            t += 0.05f + 0.07f * rnd()
        }
        return overlay(rate, dur, parts)
    }

    /** Impacto com ar: o grave do impacto com um sopro brilhante por cima. */
    private fun airHit(rate: Int, p: Float): FloatArray {
        val n = (rate * 0.7f).toInt()
        val noise = pink(n, 0xA1EL)
        val hp = Svf()
        val air = FloatArray(n) { i -> val t = i / rate.toFloat(); hp.band(noise[i], 4200f * p, 0.7f, rate) * (1f - exp(-t * 900f)) * exp(-t * 7f) * 0.9f }
        return overlay(rate, 0.7f, listOf(0f to thump(rate, p), 0f to air))
    }

    /** Batida longa: estouro de ruído largo que vai escurecendo, com grave por baixo. */
    private fun crash(rate: Int, p: Float): FloatArray {
        val n = (rate * 1.1f).toInt()
        val out = FloatArray(n)
        val noise = pink(n, 0xC4AL)
        val lp = Svf()
        var ph = 0.0
        for (i in 0 until n) {
            val t = i / rate.toFloat()
            val cut = 1800f + 8000f * exp(-t * 4f)
            ph += 2.0 * PI * (46f + 40f * exp(-t * 20f)) * p / rate
            val body = lp.low(noise[i], cut, 0.7f, rate) * exp(-t * 3.6f)
            val sub = sin(ph).toFloat() * exp(-t * 6f) * 0.8f
            out[i] = (body + sub) * (1f - exp(-t * 1500f))
        }
        return out
    }

    /** Grave caindo: um tom grave que despenca e treme o alto-falante. */
    private fun subDrop(rate: Int, dur: Float, p: Float): FloatArray {
        val n = (rate * dur).toInt()
        val out = FloatArray(n)
        var ph = 0.0
        val norm = kotlin.math.tanh(2f)
        for (i in 0 until n) {
            val t = i / n.toFloat()
            ph += 2.0 * PI * (34f + 120f * exp(-t * 4.5f)) * p / rate
            val env = (1f - exp(-t * dur * 400f)) * (1f - t).pow(1.3f)
            out[i] = kotlin.math.tanh(sin(ph).toFloat() * 2f * env) / norm
        }
        return out
    }

    /** Ding: sino limpo com parciais de metal, cauda longa. */
    private fun ding(rate: Int, p: Float): FloatArray {
        val n = (rate * 1.2f).toInt()
        val ratios = floatArrayOf(1f, 2.76f, 5.4f, 8.93f)
        val amps = floatArrayOf(1f, 0.45f, 0.25f, 0.12f)
        val dec = floatArrayOf(3.2f, 5f, 8f, 12f)
        val f0 = 1320f * p
        return FloatArray(n) { i ->
            val t = i / rate.toFloat()
            var v = 0f
            for (k in ratios.indices) v += sin(2.0 * PI * f0 * ratios[k] * t).toFloat() * amps[k] * exp(-t * dec[k])
            v * (1f - exp(-t * 2500f))
        }
    }

    /** Brilho: chuva de toques agudos de cristal, cintilando. */
    private fun sparkle(rate: Int, p: Float): FloatArray {
        val parts = mutableListOf<Pair<Float, FloatArray>>()
        var seed = 0x5A7L
        fun rnd(): Float { seed = seed * 6364136223846793005L + 1442695040888963407L; return ((seed ushr 33) and 0xFFFF) / 65535f }
        repeat(11) { k ->
            val f = (2800f + 6000f * rnd()) * p
            val at = 0.28f * (k / 10f) + 0.04f * rnd()
            val n = (rate * 0.6f).toInt()
            val dec = 7f + 6f * rnd()
            val c = FloatArray(n) { i -> val t = i / rate.toFloat(); sin(2.0 * PI * f * t).toFloat() * exp(-t * dec) * (1f - exp(-t * 3000f)) * 0.5f }
            parts += at to c
        }
        return overlay(rate, 0.9f, parts)
    }

    /** Zap: tom zumbido de ficção científica, com vibrato e queda de tom no fim. */
    private fun zap(rate: Int, dur: Float, p: Float): FloatArray {
        val n = (rate * dur).toInt()
        val out = FloatArray(n)
        val bp = Svf()
        var ph = 0.0
        for (i in 0 until n) {
            val t = i / n.toFloat()
            val f = 660f * p * (1f + 0.02f * sin(2.0 * PI * 7.0 * t * dur).toFloat()) * (1f - 0.18f * t * t)
            ph += 2.0 * PI * f / rate
            val saw = (2.0 * ((ph / (2 * PI)) % 1.0) - 1.0).toFloat()
            val env = (1f - exp(-t * dur * 60f)) * (if (t > 0.7f) (1f - t) / 0.3f else 1f)
            out[i] = (bp.band(saw, 1800f * p, 0.8f, rate) + saw * 0.15f) * env
        }
        return out
    }

    /** Glitch: cortes digitais picados (ruído, tons e silêncios em sequência). */
    private fun glitch(rate: Int, dur: Float, p: Float): FloatArray {
        val n = (rate * dur).toInt()
        val out = FloatArray(n)
        var seed = 0x611L
        fun rnd(): Float { seed = seed * 6364136223846793005L + 1442695040888963407L; return ((seed ushr 33) and 0xFFFF) / 65535f }
        val noise = pink(n, 0x9E7L)
        var i = 0
        while (i < n) {
            val len = (rate * (0.02f + 0.035f * rnd())).toInt().coerceAtLeast(1)
            val mode = (rnd() * 4).toInt()
            val f = (200f + 2200f * rnd()) * p
            val hold = 1 + (rnd() * 10).toInt()
            var held = 0f
            for (j in 0 until len) {
                if (i + j >= n) break
                val t = (i + j) / rate.toFloat()
                val v = when (mode) {
                    0 -> noise[i + j] * 1.6f
                    1 -> if (sin(2.0 * PI * f * t) > 0) 0.5f else -0.5f
                    2 -> 0f
                    else -> { if (j % hold == 0) held = noise[i + j] * 2f; held }
                }
                out[i + j] = v
            }
            i += len
        }
        return out
    }

    /** Boing: mola, um tom que balança e assenta. */
    private fun boing(rate: Int, p: Float): FloatArray {
        val n = (rate * 0.6f).toInt()
        var ph = 0.0
        return FloatArray(n) { i ->
            val t = i / rate.toFloat()
            val f = 210f * p * (1f + 0.55f * sin(2.0 * PI * 13.0 * t).toFloat() * exp(-t * 4f)) * (1f + 0.3f * t)
            ph += 2.0 * PI * f / rate
            (sin(ph) + 0.3 * sin(2 * ph)).toFloat() * (1f - exp(-t * 600f)) * exp(-t * 4.5f)
        }
    }

    /** Ruído rosa (Paul Kellet): mais natural ao ouvido que o ruído branco. */
    private fun pink(n: Int, seed0: Long): FloatArray {
        var seed = seed0
        var b0 = 0f; var b1 = 0f; var b2 = 0f; var b3 = 0f; var b4 = 0f; var b5 = 0f; var b6 = 0f
        return FloatArray(n) {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val w = ((seed ushr 33).toInt() and 0xFFFF) / 32768f - 1f
            b0 = 0.99886f * b0 + w * 0.0555179f; b1 = 0.99332f * b1 + w * 0.0750759f; b2 = 0.96900f * b2 + w * 0.1538520f
            b3 = 0.86650f * b3 + w * 0.3104856f; b4 = 0.55000f * b4 + w * 0.5329522f; b5 = -0.7616f * b5 - w * 0.0168980f
            val v = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * 0.5362f) * 0.11f
            b6 = w * 0.115926f
            v
        }
    }

    /** Filtro de estado variável "TPT" (estável em qualquer frequência). */
    private class Svf {
        private var ic1 = 0f
        private var ic2 = 0f
        private var lowOut = 0f
        private fun step(x: Float, f: Float, q: Float, rate: Int): Float {
            val g = tan(PI * min(f, rate * 0.45f) / rate).toFloat()
            val k = 1f / q
            val a1 = 1f / (1f + g * (g + k)); val a2 = g * a1; val a3 = g * a2
            val v3 = x - ic2
            val v1 = a1 * ic1 + a2 * v3
            val v2 = ic2 + a2 * ic1 + a3 * v3
            ic1 = 2f * v1 - ic1; ic2 = 2f * v2 - ic2
            lowOut = v2
            return v1
        }
        fun band(x: Float, f: Float, q: Float, rate: Int) = step(x, f, q, rate)
        fun low(x: Float, f: Float, q: Float, rate: Int): Float { step(x, f, q, rate); return lowOut }
    }

    /** Rampa de 2 ms nas pontas: nunca estala. */
    private fun fadeEdges(x: FloatArray, rate: Int) {
        val m = min(x.size / 2, (rate * 0.002f).toInt().coerceAtLeast(1))
        for (i in 0 until m) { val g = i / m.toFloat(); x[i] *= g; x[x.size - 1 - i] *= g }
    }

    private fun normalize(x: FloatArray, peak: Float) {
        var m = 0f
        for (v in x) m = max(m, abs(v))
        if (m < 1e-6f) return
        val g = peak / m
        for (i in x.indices) x[i] *= g
    }

    /** Variação de tom estável por legenda (o mesmo bloco sempre soa igual). */
    fun pitchFor(index: Int): Float {
        val h = ((index * 2654435761L) ushr 7) and 0xFF
        return 0.95f + 0.10f * (h / 255f)
    }

    /** Ganho linear a partir de dB. */
    fun gain(db: Float) = 10f.pow(db / 20f)

    /**
     * Em quais legendas tocar. Por padrão só nos momentos que importam: a primeira, as que
     * têm palavra de destaque e as que começam frase nova depois de uma pausa; nunca duas
     * em menos de 2,5 s. Com [every], em toda legenda (respeitando 0,7 s entre sons).
     */
    fun events(doc: SubtitleDoc, cues: List<Cue> = doc.cues(), every: Boolean = doc.style.sfxEvery): List<Int> {
        if (cues.isEmpty()) return emptyList()
        val keys = if (every) emptySet() else Keywords.pick(doc, cues)
        val out = mutableListOf<Int>()
        var last = Long.MIN_VALUE / 2
        val minGap = if (every) 700L else 2500L
        for ((ci, c) in cues.withIndex()) {
            val firstWord = doc.words[c.wordIdx.first()]
            val prev = cues.getOrNull(ci - 1)
            val prevEnd = prev?.let { doc.words[it.wordIdx.last()].endMs } ?: (Long.MIN_VALUE / 2)
            val prevText = prev?.let { doc.words[it.wordIdx.last()].text.trimEnd() } ?: "."
            val newSentence = prevText.lastOrNull()?.let { it in ".!?…" } == true && firstWord.startMs - prevEnd > 600
            val accent = c.wordIdx.any { it in keys || (doc.words[it].style.scale ?: 1f) >= 1.3f }
            val wanted = every || ci == 0 || accent || newSentence
            if (wanted && c.startMs - last >= minGap) { out += ci; last = c.startMs }
        }
        return out
    }
}
