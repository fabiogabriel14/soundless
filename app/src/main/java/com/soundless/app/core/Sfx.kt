package com.soundless.app.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Som que toca quando cada legenda entra. Sintetizado no aparelho: nada para baixar. */
enum class SubSfx(val label: String) {
    None("Sem som"),
    Whoosh("Whoosh"),
    Swipe("Swipe"),
    Pop("Pop"),
    Click("Clique"),
    Bubble("Bolha"),
    Thump("Batida"),
    Tick("Tique"),
}

object SfxSynth {
    /**
     * Gera o som em [rate] Hz (mono, -1..1). [pitch] varia levemente a cada legenda para
     * não soar repetitivo (0.94..1.06).
     */
    fun render(kind: SubSfx, rate: Int, pitch: Float = 1f): FloatArray {
        val p = pitch.coerceIn(0.8f, 1.25f)
        return when (kind) {
            SubSfx.None -> FloatArray(0)
            SubSfx.Whoosh -> sweepNoise(rate, 0.42f, 380f * p, 3200f * p, 0.35f, q = 1.6f)
            SubSfx.Swipe -> sweepNoise(rate, 0.22f, 1800f * p, 7000f * p, 0.25f, q = 1.2f)
            SubSfx.Pop -> chirp(rate, 0.09f, 950f * p, 260f * p, decay = 38f, click = 0.25f)
            SubSfx.Click -> click(rate, 2400f * p)
            SubSfx.Bubble -> chirp(rate, 0.12f, 320f * p, 1250f * p, decay = 26f, click = 0f)
            SubSfx.Thump -> chirp(rate, 0.22f, 130f * p, 48f * p, decay = 16f, click = 0.35f)
            SubSfx.Tick -> chirp(rate, 0.035f, 3200f * p, 2600f * p, decay = 120f, click = 0.1f)
        }.also { normalize(it, 0.9f) }
    }

    /** Ruído passando por um filtro passa-banda cuja frequência sobe (o "vento" do whoosh). */
    private fun sweepNoise(rate: Int, dur: Float, f0: Float, f1: Float, attackFrac: Float, q: Float): FloatArray {
        val n = (rate * dur).toInt()
        val out = FloatArray(n)
        var seed = 0x2545F491L
        var ic1 = 0f
        var ic2 = 0f
        val k = 1f / q
        for (i in 0 until n) {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val noise = ((seed ushr 33).toInt() and 0xFFFF) / 32768f - 1f
            val t = i / n.toFloat()
            val f = f0 * (f1 / f0).pow(t)
            // filtro de estado variável "TPT" (estável em qualquer frequência)
            val g = kotlin.math.tan(PI * min(f, rate * 0.45f) / rate).toFloat()
            val a1 = 1f / (1f + g * (g + k))
            val a2 = g * a1
            val a3 = g * a2
            val v3 = noise - ic2
            val v1 = a1 * ic1 + a2 * v3
            val v2 = ic2 + a2 * ic1 + a3 * v3
            ic1 = 2f * v1 - ic1
            ic2 = 2f * v2 - ic2
            val band = v1
            val env = if (t < attackFrac) (t / attackFrac).pow(1.6f) else ((1f - t) / (1f - attackFrac)).pow(2.2f)
            out[i] = band * env
        }
        return out
    }

    /** Senoide com a frequência indo de [f0] a [f1], com decaimento exponencial e um clique opcional no início. */
    private fun chirp(rate: Int, dur: Float, f0: Float, f1: Float, decay: Float, click: Float): FloatArray {
        val n = (rate * dur).toInt()
        val out = FloatArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i / rate.toFloat()
            val k = i / n.toFloat()
            val f = f0 + (f1 - f0) * (1f - (1f - k) * (1f - k))
            phase += 2.0 * PI * f / rate
            val env = exp(-decay * t) * min(1f, i / (rate * 0.002f))
            out[i] = (sin(phase).toFloat() * env)
        }
        if (click > 0f) {
            val m = min(n, (rate * 0.004f).toInt())
            var seed = 77L
            for (i in 0 until m) {
                seed = seed * 6364136223846793005L + 1442695040888963407L
                val noise = ((seed ushr 33).toInt() and 0xFFFF) / 32768f - 1f
                out[i] += noise * click * (1f - i / m.toFloat())
            }
        }
        return out
    }

    private fun click(rate: Int, f: Float): FloatArray {
        val a = chirp(rate, 0.03f, f, f * 0.8f, decay = 160f, click = 0.6f)
        // um pouco de corpo grave
        val b = chirp(rate, 0.03f, 520f, 380f, decay = 120f, click = 0f)
        for (i in a.indices) a[i] = a[i] * 0.7f + b[i] * 0.35f
        return a
    }

    private fun normalize(x: FloatArray, peak: Float) {
        var m = 0f
        for (v in x) m = max(m, kotlin.math.abs(v))
        if (m < 1e-6f) return
        val g = peak / m
        for (i in x.indices) x[i] *= g
    }

    /** Variação de tom estável por legenda (o mesmo bloco sempre soa igual). */
    fun pitchFor(index: Int): Float {
        val h = ((index * 2654435761L) ushr 7) and 0xFF
        return 0.94f + 0.12f * (h / 255f)
    }

    /** Ganho linear a partir de dB. */
    fun gain(db: Float) = 10f.pow(db / 20f)
}
