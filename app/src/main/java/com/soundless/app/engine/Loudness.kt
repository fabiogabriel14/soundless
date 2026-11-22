package com.soundless.app.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/**
 * Medidor de loudness ITU-R BS.1770-4 / EBU R128 (48 kHz).
 * - momentary (400 ms), short-term (3 s), integrated (com gates −70 LUFS e −10 LU)
 * - true peak com sobreamostragem 4× (opcional; usado na análise offline)
 */
class LoudnessMeter(private val channels: Int, private val measureTruePeak: Boolean = false) {
    private val shelf = BiquadCoefs().apply { highShelf(1681.974450955533, 3.999843853973347, 0.7071752369554196) }
    private val hp = BiquadCoefs().apply { highPass(38.13547087602444, 0.5003270373238773) }
    private val kShelf = Biquad(channels, shelf)
    private val kHp = Biquad(channels, hp)

    // blocos de 100 ms (4800 amostras): soma de energia ponderada
    private val step = 4800
    private var acc = 0.0
    private var n = 0
    private val recent = ArrayDeque<Double>() // energias médias dos últimos 30 blocos (3 s)
    private val gatingBlocks = ArrayList<Double>() // energia de cada bloco de 400 ms

    var momentaryLufs = -70f; private set
    var shortTermLufs = -70f; private set
    var truePeakLin = 0f; private set

    private val tp = if (measureTruePeak) TruePeak(channels) else null

    /** Quadros intercalados. */
    fun process(buf: FloatArray, frames: Int) {
        for (f in 0 until frames) {
            var e = 0.0
            for (c in 0 until channels) {
                val x = buf[f * channels + c]
                val y = kHp.process(kShelf.process(x, c), c)
                e += y.toDouble() * y // pesos de canal = 1.0 para L/R
                tp?.let { truePeakLin = max(truePeakLin, it.push(x, c)) }
            }
            acc += e
            if (++n == step) {
                pushBlock(acc / step)
                acc = 0.0; n = 0
            }
        }
    }

    private fun pushBlock(meanSquare: Double) {
        recent.addLast(meanSquare)
        if (recent.size > 30) recent.removeFirst()
        if (recent.size >= 4) {
            var m = 0.0
            for (i in recent.size - 4 until recent.size) m += recent[i]
            m /= 4
            gatingBlocks += m
            momentaryLufs = toLufs(m)
        }
        shortTermLufs = toLufs(recent.average())
    }

    /** Loudness integrada com gates absoluto e relativo. */
    fun integratedLufs(): Float {
        val abs = gatingBlocks.filter { toLufs(it) > -70f }
        if (abs.isEmpty()) return -70f
        val rel = toLufs(abs.average()) - 10f
        val gated = abs.filter { toLufs(it) > rel }
        return if (gated.isEmpty()) -70f else toLufs(gated.average())
    }

    private fun toLufs(ms: Double): Float = if (ms <= 1e-12) -70f else (-0.691 + 10 * log10(ms)).toFloat()

    fun reset() {
        kShelf.reset(); kHp.reset(); acc = 0.0; n = 0; recent.clear(); gatingBlocks.clear()
        momentaryLufs = -70f; shortTermLufs = -70f; truePeakLin = 0f
    }
}

/** Interpolador polifásico 4× (sinc janelado, 32 taps) para estimar true peak. */
private class TruePeak(channels: Int) {
    private val taps = 32
    private val phases = 4
    private val h = Array(phases) { p ->
        FloatArray(taps / phases * 2) { i ->
            val k = i * phases + p - taps
            val x = k / phases.toDouble()
            val sinc = if (k == 0) 1.0 else sin(PI * x) / (PI * x)
            val w = 0.5 + 0.5 * cos(PI * k / taps)
            (sinc * w).toFloat()
        }
    }
    private val len = h[0].size
    private val hist = Array(channels) { FloatArray(len) }
    private val pos = IntArray(channels)

    fun push(x: Float, c: Int): Float {
        val hc = hist[c]
        hc[pos[c]] = x
        pos[c] = (pos[c] + 1) % len
        var peak = abs(x)
        for (p in 0 until phases) {
            var y = 0f
            val coefs = h[p]
            for (i in 0 until len) y += coefs[i] * hc[(pos[c] + i) % len]
            peak = max(peak, abs(y))
        }
        return peak
    }
}
