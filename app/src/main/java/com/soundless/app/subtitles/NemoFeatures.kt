package com.soundless.app.subtitles

import com.soundless.app.ai.MixedFft
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Pré-processamento do NeMo (Parakeet): pré-ênfase 0,97, STFT de 512 pontos com janela
 * Hann de 400 (25 ms) a cada 160 (10 ms), mel de 128 faixas (Slaney), log(x + 2⁻²⁴) e
 * normalização por faixa. Conferido com uma implementação de referência em numpy.
 */
object NemoFeatures {
    const val N_MELS = 128
    private const val SR = 16000
    private const val NFFT = 512
    private const val WIN = 400
    private const val HOP = 160
    private const val BINS = NFFT / 2 + 1
    private val window = FloatArray(NFFT).also { w ->
        val off = (NFFT - WIN) / 2
        for (i in 0 until WIN) w[off + i] = (0.5 - 0.5 * cos(2.0 * PI * i / WIN)).toFloat()
    }

    /** Filtros mel: para cada faixa, primeiro bin e pesos. */
    private val melStart = IntArray(N_MELS)
    private val melW = arrayOfNulls<FloatArray>(N_MELS)

    init {
        fun hz2mel(f: Double): Double {
            val fsp = 200.0 / 3; val minLog = 1000.0; val minLogMel = minLog / fsp; val step = ln(6.4) / 27
            return if (f >= minLog) minLogMel + ln(f / minLog) / step else f / fsp
        }
        fun mel2hz(m: Double): Double {
            val fsp = 200.0 / 3; val minLog = 1000.0; val minLogMel = minLog / fsp; val step = ln(6.4) / 27
            return if (m >= minLogMel) minLog * exp(step * (m - minLogMel)) else fsp * m
        }
        val fft = DoubleArray(BINS) { it * (SR / 2.0) / (BINS - 1) }
        val lo = hz2mel(0.0); val hi = hz2mel(SR / 2.0)
        val pts = DoubleArray(N_MELS + 2) { mel2hz(lo + (hi - lo) * it / (N_MELS + 1)) }
        for (m in 0 until N_MELS) {
            val enorm = 2.0 / (pts[m + 2] - pts[m])
            val row = DoubleArray(BINS) { k ->
                val lower = (fft[k] - pts[m]) / (pts[m + 1] - pts[m])
                val upper = (pts[m + 2] - fft[k]) / (pts[m + 2] - pts[m + 1])
                maxOf(0.0, minOf(lower, upper)) * enorm
            }
            val first = row.indexOfFirst { it > 0 }.coerceAtLeast(0)
            val last = row.indexOfLast { it > 0 }.coerceAtLeast(first)
            melStart[m] = first
            melW[m] = FloatArray(last - first + 1) { row[first + it].toFloat() }
        }
    }

    /** Retorna (features [128][T] em ordem faixa-tempo, T). Entrada: mono 16 kHz. */
    fun compute(x: FloatArray): Pair<FloatArray, Int> {
        val n = x.size
        val t = n / HOP + 1
        val pre = FloatArray(n)
        if (n > 0) pre[0] = x[0]
        for (i in 1 until n) pre[i] = x[i] - 0.97f * x[i - 1]
        val fft = MixedFft(NFFT)
        val re = FloatArray(NFFT)
        val im = FloatArray(NFFT)
        val power = FloatArray(BINS)
        val out = FloatArray(N_MELS * t)
        val guard = 5.9604645e-8f // 2^-24
        for (f in 0 until t) {
            val start = f * HOP - NFFT / 2
            for (i in 0 until NFFT) {
                val idx = start + i
                re[i] = if (idx in 0 until n) pre[idx] * window[i] else 0f
                im[i] = 0f
            }
            fft.transform(re, im, false)
            for (k in 0 until BINS) power[k] = re[k] * re[k] + im[k] * im[k]
            for (m in 0 until N_MELS) {
                val w = melW[m]!!
                val s = melStart[m]
                var acc = 0f
                for (j in w.indices) acc += w[j] * power[s + j]
                out[m * t + f] = ln(acc + guard)
            }
        }
        // normalização por faixa (média e desvio padrão amostral)
        for (m in 0 until N_MELS) {
            val base = m * t
            var mean = 0.0
            for (f in 0 until t) mean += out[base + f]
            mean /= t
            var v = 0.0
            for (f in 0 until t) { val d = out[base + f] - mean; v += d * d }
            val sd = sqrt(v / (t - 1).coerceAtLeast(1)) + 1e-5
            for (f in 0 until t) out[base + f] = ((out[base + f] - mean) / sd).toFloat()
        }
        return out to t
    }
}
