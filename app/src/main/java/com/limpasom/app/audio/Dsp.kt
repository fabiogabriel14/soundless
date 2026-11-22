package com.limpasom.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val FS = 48_000.0

fun dbToLin(db: Float): Float = 10f.pow(db / 20f)
fun linToDb(x: Float): Float = 20f * log10(max(x, 1e-6f))

/** Biquad (RBJ Audio EQ Cookbook), forma direta transposta II. */
class Biquad {
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0
    private var a1 = 0.0; private var a2 = 0.0
    private var z1 = 0.0; private var z2 = 0.0
    var bypass = true
        private set

    fun process(x: Float): Float {
        if (bypass) return x
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y.toFloat()
    }

    fun reset() { z1 = 0.0; z2 = 0.0 }

    private fun set(nb0: Double, nb1: Double, nb2: Double, a0: Double, na1: Double, na2: Double) {
        b0 = nb0 / a0; b1 = nb1 / a0; b2 = nb2 / a0; a1 = na1 / a0; a2 = na2 / a0
        bypass = false
    }

    fun off() { bypass = true }

    fun highPass(f: Double, q: Double = 0.707) {
        val w = 2 * PI * f / FS; val c = cos(w); val al = sin(w) / (2 * q)
        set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al)
    }

    fun peak(f: Double, q: Double, gainDb: Double) {
        if (abs(gainDb) < 0.05) return off()
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / FS; val c = cos(w); val al = sin(w) / (2 * q)
        set(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
    }

    fun lowShelf(f: Double, gainDb: Double) {
        if (abs(gainDb) < 0.05) return off()
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / FS; val c = cos(w)
        val al = sin(w) / 2 * sqrt(2.0); val k = 2 * sqrt(a) * al
        set(
            a * ((a + 1) - (a - 1) * c + k), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - k),
            (a + 1) + (a - 1) * c + k, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - k,
        )
    }

    fun highShelf(f: Double, gainDb: Double) {
        if (abs(gainDb) < 0.05) return off()
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / FS; val c = cos(w)
        val al = sin(w) / 2 * sqrt(2.0); val k = 2 * sqrt(a) * al
        set(
            a * ((a + 1) + (a - 1) * c + k), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - k),
            (a + 1) - (a - 1) * c + k, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - k,
        )
    }
}

private fun coef(ms: Double) = exp(-1.0 / (FS * ms / 1000.0)).toFloat()

/** Noise gate suave (expansor com piso de -40 dB) aplicado depois da IA. */
class Gate {
    private var env = 0f
    private var gain = 1f
    private val envAtk = coef(1.0); private val envRel = coef(60.0)
    private val open = coef(2.0); private val close = coef(90.0)
    var thresholdDb = CleanSettings.GATE_OFF
    private val floor = dbToLin(-40f)

    fun process(x: Float): Float {
        if (thresholdDb <= CleanSettings.GATE_OFF) return x
        val a = abs(x)
        env = if (a > env) envAtk * env + (1 - envAtk) * a else envRel * env + (1 - envRel) * a
        val target = if (linToDb(env) > thresholdDb) 1f else floor
        gain = if (target > gain) open * gain + (1 - open) * target else close * gain + (1 - close) * target
        return x * gain
    }

    fun reset() { env = 0f; gain = 1f }
}

/** Compressor "nivelador" de um único controle (0..100). */
class Leveler {
    private var envDb = -90f
    private val atk = coef(8.0); private val rel = coef(160.0)
    private var threshold = 0f; private var ratio = 1f; private var makeup = 1f
    var active = false; private set
    var lastGrDb = 0f; private set

    fun setAmount(amount: Float) {
        active = amount > 0.5f
        threshold = -8f - 0.28f * amount       // até -36 dB
        ratio = 1f + amount / 22f              // até ~5.5:1
        makeup = dbToLin(-threshold * (1f - 1f / ratio) * 0.55f)
    }

    fun process(x: Float): Float {
        if (!active) { lastGrDb = 0f; return x }
        val lvl = linToDb(abs(x))
        envDb = if (lvl > envDb) atk * envDb + (1 - atk) * lvl else rel * envDb + (1 - rel) * lvl
        val knee = 6f
        val over = envDb - threshold
        val grDb = when {
            over <= -knee / 2 -> 0f
            over >= knee / 2 -> over * (1f - 1f / ratio)
            else -> (1f - 1f / ratio) * (over + knee / 2).pow(2) / (2 * knee)
        }
        lastGrDb = grDb
        return x * dbToLin(-grDb) * makeup
    }

    fun reset() { envDb = -90f }
}

/** Limitador de pico com teto em -1 dBFS. */
class Limiter {
    private val ceiling = dbToLin(-1f)
    private var gain = 1f
    private val rel = coef(80.0)
    var enabled = true

    fun process(x: Float): Float {
        if (!enabled) return x.coerceIn(-1f, 1f)
        val a = abs(x) * gain
        if (a > ceiling) gain = ceiling / abs(x)
        val y = x * gain
        gain = rel * gain + (1 - rel) * 1f
        return y.coerceIn(-ceiling, ceiling)
    }

    fun reset() { gain = 1f }
}

/** Cadeia pós-IA: gate → EQ → nivelador → ganho → limitador. */
class PostChain {
    private val gate = Gate()
    private val low = Biquad(); private val mud = Biquad()
    private val presence = Biquad(); private val air = Biquad()
    private val leveler = Leveler()
    private val limiter = Limiter()
    private var outGain = 1f
    val gainReductionDb get() = leveler.lastGrDb

    fun configure(s: CleanSettings) {
        gate.thresholdDb = s.gateDb
        low.lowShelf(120.0, s.lowDb.toDouble())
        mud.peak(300.0, 1.0, s.mudDb.toDouble())
        presence.peak(3500.0, 0.9, s.presenceDb.toDouble())
        air.highShelf(10_000.0, s.airDb.toDouble())
        leveler.setAmount(s.leveling)
        outGain = dbToLin(s.outputGainDb)
        limiter.enabled = s.limiter
    }

    fun process(buf: FloatArray, n: Int) {
        for (i in 0 until n) {
            var x = gate.process(buf[i])
            x = air.process(presence.process(mud.process(low.process(x))))
            x = leveler.process(x) * outGain
            buf[i] = limiter.process(x)
        }
    }

    fun reset() {
        gate.reset(); low.reset(); mud.reset(); presence.reset(); air.reset()
        leveler.reset(); limiter.reset()
    }
}
