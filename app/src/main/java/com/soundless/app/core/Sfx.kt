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

/** Som que toca quando uma legenda entra. Sintetizado no aparelho: nada para baixar. */
enum class SubSfx(val label: String) {
    None("Sem som"),
    Whoosh("Whoosh"),
    Swoosh("Passagem"),
    Pop("Pop"),
    Click("Clique"),
    Thump("Impacto"),
}

/**
 * Efeitos sonoros curtos e limpos, feitos em camadas como num banco de sons de estúdio:
 * envelopes suaves (sem estalo), filtros que tiram a aspereza e corpo grave onde precisa.
 */
object SfxSynth {
    /** Gera o som em [rate] Hz (mono, -1..1). [pitch] varia um pouco a cada vez (0.95..1.05). */
    fun render(kind: SubSfx, rate: Int, pitch: Float = 1f): FloatArray {
        val p = pitch.coerceIn(0.85f, 1.15f)
        val out = when (kind) {
            SubSfx.None -> return FloatArray(0)
            SubSfx.Whoosh -> whoosh(rate, 0.55f, 260f * p, 2600f * p, body = 0.35f)
            SubSfx.Swoosh -> whoosh(rate, 0.30f, 900f * p, 5200f * p, body = 0.1f)
            SubSfx.Pop -> pop(rate, p)
            SubSfx.Click -> click(rate, p)
            SubSfx.Thump -> thump(rate, p)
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
