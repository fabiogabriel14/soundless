package com.soundless.app.engine

import com.soundless.app.core.CleanSettings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

const val FS = 48_000.0

fun dbToLin(db: Float): Float = 10f.pow(db / 20f)
fun linToDb(x: Float): Float = 20f * log10(max(x, 1e-6f))

/** Coeficientes de biquad (RBJ Audio EQ Cookbook). Compartilhados entre canais. */
class BiquadCoefs {
    var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
    var bypass = true
        private set

    private fun set(nb0: Double, nb1: Double, nb2: Double, a0: Double, na1: Double, na2: Double) {
        b0 = nb0 / a0; b1 = nb1 / a0; b2 = nb2 / a0; a1 = na1 / a0; a2 = na2 / a0
        bypass = false
    }

    fun off() { bypass = true }

    fun highPass(f: Double, q: Double = 0.707, fs: Double = FS) {
        val w = 2 * PI * f / fs; val c = cos(w); val al = sin(w) / (2 * q)
        set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al)
    }

    fun lowPass(f: Double, q: Double = 0.707, fs: Double = FS) {
        if (f >= fs * 0.45) return off()
        val w = 2 * PI * f / fs; val c = cos(w); val al = sin(w) / (2 * q)
        set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al)
    }

    fun peak(f: Double, q: Double, gainDb: Double) {
        if (abs(gainDb) < 0.05) return off()
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / FS; val c = cos(w); val al = sin(w) / (2 * q)
        set(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
    }

    fun lowShelf(f: Double, gainDb: Double) {
        if (abs(gainDb) < 0.05) return off()
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / FS; val c = cos(w)
        val k = 2 * sqrt(a) * sin(w) / 2 * sqrt(2.0)
        set(
            a * ((a + 1) - (a - 1) * c + k), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - k),
            (a + 1) + (a - 1) * c + k, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - k,
        )
    }

    fun highShelf(f: Double, gainDb: Double, q: Double = 0.707, fs: Double = FS) {
        if (abs(gainDb) < 0.05) return off()
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / fs; val c = cos(w)
        val al = sin(w) / (2 * q)
        val k = 2 * sqrt(a) * al
        set(
            a * ((a + 1) + (a - 1) * c + k), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - k),
            (a + 1) - (a - 1) * c + k, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - k,
        )
    }
}

/** Estado de um biquad para N canais. */
class Biquad(channels: Int, val c: BiquadCoefs = BiquadCoefs()) {
    private val z1 = DoubleArray(channels)
    private val z2 = DoubleArray(channels)

    fun process(x: Float, ch: Int): Float {
        if (c.bypass) return x
        val y = c.b0 * x + z1[ch]
        z1[ch] = c.b1 * x - c.a1 * y + z2[ch]
        z2[ch] = c.b2 * x - c.a2 * y
        return y.toFloat()
    }

    fun reset() { z1.fill(0.0); z2.fill(0.0) }
}

private fun coef(ms: Double) = exp(-1.0 / (FS * ms / 1000.0)).toFloat()

/** Noise gate suave (expansor, piso −40 dB). Detector ligado entre canais. */
class Gate {
    private var env = 0f
    private var gain = 1f
    private val envAtk = coef(1.0); private val envRel = coef(60.0)
    private val open = coef(2.0); private val close = coef(90.0)
    var thresholdDb = CleanSettings.GATE_OFF
    private val floor = dbToLin(-40f)
    val active get() = thresholdDb > CleanSettings.GATE_OFF

    fun gainFor(level: Float): Float {
        env = if (level > env) envAtk * env + (1 - envAtk) * level else envRel * env + (1 - envRel) * level
        val target = if (linToDb(env) > thresholdDb) 1f else floor
        gain = if (target > gain) open * gain + (1 - open) * target else close * gain + (1 - close) * target
        return gain
    }

    fun reset() { env = 0f; gain = 1f }
}

/** De-esser: atenua só a banda de 5,5 kHz+ quando ela passa do limiar. */
class DeEsser(channels: Int) {
    private val split = Biquad(channels).also { it.c.highPass(5500.0, 0.6) }
    private var env = 0f
    private val atk = coef(1.0); private val rel = coef(70.0)
    private var amount = 0f
    private var threshold = 0f
    private var g = 1f
    val active get() = amount > 0.5f
    private val hi = FloatArray(channels)

    fun setAmount(a: Float) {
        amount = a
        threshold = dbToLin(-24f - 0.14f * a) // −24..−38 dBFS na banda alta
    }

    /** Processa um quadro intercalado in-place. */
    fun process(frame: FloatArray, off: Int, ch: Int) {
        var level = 0f
        for (c in 0 until ch) {
            hi[c] = split.process(frame[off + c], c)
            level = max(level, abs(hi[c]))
        }
        env = if (level > env) atk * env + (1 - atk) * level else rel * env + (1 - rel) * level
        val target = if (env > threshold) (threshold / env).pow(0.5f + amount / 200f) else 1f
        g = if (target < g) 0.6f * g + 0.4f * target else 0.995f * g + 0.005f * target
        for (c in 0 until ch) frame[off + c] -= hi[c] * (1f - g)
    }

    fun reset() { split.reset(); env = 0f; g = 1f }
}

/** Compressor "nivelador" de um único controle (0..100), detector ligado. */
class Leveler {
    private var envDb = -90f
    private val atk = coef(8.0); private val rel = coef(160.0)
    private var threshold = 0f; private var ratio = 1f; private var makeup = 1f
    var active = false; private set
    var lastGrDb = 0f; private set

    fun setAmount(amount: Float) {
        active = amount > 0.5f
        threshold = -8f - 0.28f * amount
        ratio = 1f + amount / 22f
        makeup = dbToLin(-threshold * (1f - 1f / ratio) * 0.55f)
    }

    fun gainFor(level: Float): Float {
        if (!active) { lastGrDb = 0f; return 1f }
        val lvl = linToDb(level)
        envDb = if (lvl > envDb) atk * envDb + (1 - atk) * lvl else rel * envDb + (1 - rel) * lvl
        val knee = 6f
        val over = envDb - threshold
        val grDb = when {
            over <= -knee / 2 -> 0f
            over >= knee / 2 -> over * (1f - 1f / ratio)
            else -> (1f - 1f / ratio) * (over + knee / 2).pow(2) / (2 * knee)
        }
        lastGrDb = grDb
        return dbToLin(-grDb) * makeup
    }

    fun reset() { envDb = -90f }
}

/** Limitador de pico com teto em −1 dBFS, ligado entre canais. */
class Limiter {
    private val ceiling = dbToLin(-1f)
    private var gain = 1f
    private val rel = coef(80.0)
    var enabled = true

    fun gainFor(peak: Float): Float {
        if (!enabled) return 1f
        if (peak * gain > ceiling) gain = ceiling / peak
        val g = gain
        gain = rel * gain + (1 - rel)
        return g
    }

    fun reset() { gain = 1f }
}

/**
 * Saturação suave tipo válvula: sinal fraco passa quase igual, o forte ganha harmônicos
 * pares (calor). Mistura paralela para nunca "estourar" a voz.
 */
class Saturator {
    private var amount = 0f
    private var k = 1f
    private val bias = 0.2f
    private var biasOut = 0f
    val active get() = amount > 0.001f

    fun setAmount(a: Float) {
        amount = (a / 100f).coerceIn(0f, 1f)
        k = 1.5f + 9f * amount
        biasOut = kotlin.math.tanh(k * bias) / k
    }

    fun process(x: Float): Float {
        val y = kotlin.math.tanh(k * (x + bias)) / k - biasOut
        return x + amount * (y - x)
    }
}

/**
 * Encorpador (graves psicoacústicos): isola 80–250 Hz, gera 2º e 3º harmônicos com nível
 * independente do volume (normaliza pelo envelope) e soma em 150–900 Hz. O ouvido
 * "completa" o grave a partir dos harmônicos: a voz fica cheia até em alto-falante de celular.
 */
class Fullness(channels: Int) {
    private val hp = Biquad(channels).also { it.c.highPass(80.0, 0.707) }
    private val lp = Biquad(channels).also { it.c.lowPass(250.0, 0.707) }
    private val oh = Biquad(channels).also { it.c.highPass(150.0, 0.707) }
    private val ol = Biquad(channels).also { it.c.lowPass(900.0, 0.707) }
    private val boost = Biquad(channels)
    private val env = FloatArray(channels)
    private var amount = 0f
    val active get() = amount > 0.001f
    fun setAmount(a: Float) {
        amount = (a / 100f).coerceIn(0f, 1f)
        // um pouco de corpo direto em 220 Hz junto com os harmônicos
        boost.c.peak(220.0, 0.8, 4.5 * amount.toDouble())
    }
    fun process(x: Float, ch: Int): Float {
        val h = lp.process(hp.process(x, ch), ch)
        val a = abs(h)
        env[ch] = if (a > env[ch]) a else env[ch] * 0.9993f
        val e = env[ch] + 1e-5f
        val n = (h / e).coerceIn(-1f, 1f)
        // 2º (n²) e 3º (n³) harmônicos, na escala do sinal original
        val harm = e * (0.75f * n * n + 0.55f * n * n * n)
        val y = ol.process(oh.process(harm, ch), ch)
        return boost.process(x, ch) + amount * 1.6f * y
    }
    fun reset() { hp.reset(); lp.reset(); oh.reset(); ol.reset(); boost.reset(); env.fill(0f) }
}

/** Exciter: gera harmônicos só nos agudos (acima de ~3 kHz) e soma de volta. */
class Exciter(channels: Int) {
    private val hp = Biquad(channels).also { it.c.highPass(3000.0, 0.707) }
    private var amount = 0f
    val active get() = amount > 0.001f
    fun setAmount(a: Float) { amount = (a / 100f).coerceIn(0f, 1f) }
    fun process(x: Float, ch: Int): Float {
        val h = hp.process(x, ch)
        return x + amount * (kotlin.math.tanh(4f * h) / 4f + 0.35f * h)
    }
    fun reset() = hp.reset()
}

/**
 * Reverberação Freeverb (Jezar): 8 filtros pente com amortecimento + 4 passa-tudo por
 * canal, afinados para 48 kHz. Entrada mono, saída estéreo levemente diferente.
 */
class Reverb {
    private class Comb(size: Int) {
        val buf = FloatArray(size); var i = 0; var store = 0f
        fun process(x: Float, feedback: Float, damp: Float): Float {
            val y = buf[i]
            store = y * (1 - damp) + store * damp
            buf[i] = x + store * feedback
            if (++i >= buf.size) i = 0
            return y
        }
        fun clear() { buf.fill(0f); store = 0f }
    }
    private class AllPass(size: Int) {
        val buf = FloatArray(size); var i = 0
        fun process(x: Float): Float {
            val b = buf[i]
            buf[i] = x + b * 0.5f
            if (++i >= buf.size) i = 0
            return b - x
        }
        fun clear() = buf.fill(0f)
    }
    private val scale = 48000.0 / 44100.0
    private fun n(v: Int) = (v * scale).toInt()
    private val combL = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617).map { Comb(n(it)) }
    private val combR = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617).map { Comb(n(it + 23)) }
    private val apL = intArrayOf(556, 441, 341, 225).map { AllPass(n(it)) }
    private val apR = intArrayOf(556, 441, 341, 225).map { AllPass(n(it + 23)) }
    private val pre = FloatArray(48 * 18) // pré-atraso de 18 ms (a voz não embola com o eco)
    private var pi = 0
    private var feedback = 0.84f
    private val damp = 0.35f
    var wet = 0f; private set
    val active get() = wet > 0.001f
    var outL = 0f; private set
    var outR = 0f; private set

    fun configure(amount: Float, size: Float) {
        wet = (amount / 100f).coerceIn(0f, 1f) * 0.7f
        feedback = 0.70f + 0.28f * size.coerceIn(0f, 1f)
    }

    fun process(x: Float) {
        val d = pre[pi]; pre[pi] = x * 0.015f; if (++pi >= pre.size) pi = 0
        var l = 0f; var r = 0f
        for (c in combL) l += c.process(d, feedback, damp)
        for (c in combR) r += c.process(d, feedback, damp)
        for (a in apL) l = a.process(l)
        for (a in apR) r = a.process(r)
        outL = l; outR = r
    }

    fun reset() {
        combL.forEach { it.clear() }; combR.forEach { it.clear() }; apL.forEach { it.clear() }; apR.forEach { it.clear() }
        pre.fill(0f)
    }
}

/**
 * Cadeia pós-IA, multicanal: gate → de-esser → EQ (graves, corpo, embolado, presença,
 * brilho, passa-baixa) → calor → exciter → nivelador → ambiente → largura → ganho →
 * limitador. Detectores ligados entre canais preservam a imagem estéreo.
 */
class PostChain(private val channels: Int) {
    private val gate = Gate()
    private val deEss = DeEsser(channels)
    private val low = Biquad(channels); private val body = Biquad(channels); private val mud = Biquad(channels)
    private val presence = Biquad(channels); private val air = Biquad(channels)
    private val lp1 = Biquad(channels); private val lp2 = Biquad(channels)
    private val sat = Saturator()
    private val exciter = Exciter(channels)
    private val fullness = Fullness(channels)
    private val reverb = Reverb()
    private val leveler = Leveler()
    private val limiter = Limiter()
    private var outGain = 1f
    private var width = 1f
    /** Ganho extra aplicado antes do limitador (normalização de loudness). */
    var extraGain = 1f
    val gainReductionDb get() = leveler.lastGrDb

    fun configure(s: CleanSettings) {
        gate.thresholdDb = s.gateDb
        deEss.setAmount(s.deEss)
        low.c.lowShelf(120.0, s.lowDb.toDouble())
        body.c.peak(180.0, 0.9, s.bodyDb.toDouble())
        mud.c.peak(300.0, 1.0, s.mudDb.toDouble())
        presence.c.peak(3500.0, 0.9, s.presenceDb.toDouble())
        air.c.highShelf(10_000.0, s.airDb.toDouble())
        // passa-baixa de 4ª ordem (Butterworth) para telefone, lo-fi e afins
        lp1.c.lowPass(s.lowPassHz.toDouble(), 0.541); lp2.c.lowPass(s.lowPassHz.toDouble(), 1.307)
        sat.setAmount(s.warmth)
        exciter.setAmount(s.exciter)
        fullness.setAmount(s.fullness)
        reverb.configure(s.reverb, s.reverbSize)
        width = (s.width / 100f).coerceIn(0f, 2f)
        leveler.setAmount(s.leveling)
        outGain = dbToLin(s.outputGainDb)
        limiter.enabled = s.limiter
    }

    /** Processa [frames] quadros intercalados in-place. */
    fun process(buf: FloatArray, frames: Int) {
        val ch = channels
        for (f in 0 until frames) {
            val o = f * ch
            if (gate.active) {
                var lvl = 0f
                for (c in 0 until ch) lvl = max(lvl, abs(buf[o + c]))
                val g = gate.gainFor(lvl)
                for (c in 0 until ch) buf[o + c] *= g
            }
            if (deEss.active) deEss.process(buf, o, ch)
            var lvl = 0f
            for (c in 0 until ch) {
                var x = buf[o + c]
                x = air.process(presence.process(mud.process(body.process(low.process(x, c), c), c), c), c)
                x = lp2.process(lp1.process(x, c), c)
                if (fullness.active) x = fullness.process(x, c)
                if (sat.active) x = sat.process(x)
                if (exciter.active) x = exciter.process(x, c)
                buf[o + c] = x
                lvl = max(lvl, abs(x))
            }
            val g = leveler.gainFor(lvl)
            for (c in 0 until ch) buf[o + c] *= g
            if (reverb.active) {
                var m = 0f
                for (c in 0 until ch) m += buf[o + c]
                reverb.process(m / ch)
                if (ch == 1) buf[o] += reverb.wet * (reverb.outL + reverb.outR) * 0.5f
                else { buf[o] += reverb.wet * reverb.outL; buf[o + 1] += reverb.wet * reverb.outR }
            }
            if (ch == 2 && width != 1f) {
                val mid = (buf[o] + buf[o + 1]) * 0.5f
                val side = (buf[o] - buf[o + 1]) * 0.5f * width
                buf[o] = mid + side; buf[o + 1] = mid - side
            }
            val gg = outGain * extraGain
            var peak = 0f
            for (c in 0 until ch) {
                buf[o + c] *= gg
                peak = max(peak, abs(buf[o + c]))
            }
            val lg = limiter.gainFor(peak)
            val ceil = if (limiter.enabled) dbToLin(-1f) else 1f
            for (c in 0 until ch) buf[o + c] = (buf[o + c] * lg).coerceIn(-ceil, ceil)
        }
    }

    fun reset() {
        gate.reset(); deEss.reset(); low.reset(); body.reset(); mud.reset(); presence.reset(); air.reset()
        lp1.reset(); lp2.reset(); exciter.reset(); fullness.reset(); reverb.reset()
        leveler.reset(); limiter.reset()
    }
}
