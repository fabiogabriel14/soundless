package com.soundless.app.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Remoção de UM ruído específico: o usuário toca um trecho só com o barulho (furadeira,
 * ar-condicionado, zumbido…) e o app aprende o "desenho" dele (espectro médio).
 * Depois, em cada instante, tira só a energia que bate com esse desenho, deixando
 * voz e o resto do ambiente. Funciona melhor com ruídos constantes.
 *
 * STFT de 1024 pontos com 50% de sobreposição (janela raiz de Hann na análise e na
 * síntese). A latência de 512 amostras é descontada: a saída fica alinhada à entrada.
 */
object NoiseProfile {
    const val N = 1024
    const val HOP = 512
    const val BINS = N / 2 + 1

    /** Janela raiz de Hann periódica: análise × síntese = Hann, que soma 1 com 50% de sobreposição. */
    val window = FloatArray(N) { i -> sqrt(0.5f - 0.5f * cos(2.0 * PI * i / N).toFloat()) }

    /** Aprende o perfil (magnitude RMS por faixa) de um trecho só com o ruído (mono, 48 kHz). */
    fun learn(samples: FloatArray): FloatArray? {
        if (samples.size < N * 2) return null
        val re = FloatArray(N)
        val im = FloatArray(N)
        val acc = DoubleArray(BINS)
        var frames = 0
        var start = 0
        while (start + N <= samples.size) {
            for (i in 0 until N) { re[i] = samples[start + i] * window[i]; im[i] = 0f }
            RadixFft.transform(re, im, inverse = false)
            for (k in 0 until BINS) acc[k] += (re[k] * re[k] + im[k] * im[k]).toDouble()
            frames++
            start += HOP
        }
        if (frames == 0) return null
        return FloatArray(BINS) { k -> sqrt(acc[k] / frames).toFloat() }
    }
}

/** FFT complexa radix-2 in-place (tamanho potência de 2). */
object RadixFft {
    private val cache = HashMap<Int, Pair<FloatArray, FloatArray>>()

    private fun twiddles(n: Int): Pair<FloatArray, FloatArray> = synchronized(cache) {
        cache.getOrPut(n) {
            FloatArray(n / 2) { cos(-2.0 * PI * it / n).toFloat() } to FloatArray(n / 2) { sin(-2.0 * PI * it / n).toFloat() }
        }
    }

    fun transform(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        val (cr, ci) = twiddles(n)
        val sign = if (inverse) -1f else 1f
        var len = 2
        while (len <= n) {
            val half = len / 2
            val step = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val wr = cr[k * step]
                    val wi = sign * ci[k * step]
                    val a = i + k
                    val b = a + half
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) {
            val s = 1f / n
            for (i in 0 until n) { re[i] *= s; im[i] *= s }
        }
    }
}

/**
 * Subtração espectral em tempo real com o perfil aprendido. Entrada e saída intercaladas
 * ([ch] canais). [process] pode devolver menos quadros no começo (latência descontada);
 * [flush] devolve o que falta no fim, de modo que o total de saída = total de entrada.
 */
class SpectralSubtractor(private val ch: Int) {
    private val n = NoiseProfile.N
    private val hop = NoiseProfile.HOP
    private val bins = NoiseProfile.BINS
    private val w = NoiseProfile.window

    private val hist = Array(ch) { FloatArray(hop) }
    private val cur = Array(ch) { FloatArray(hop) }
    private val tail = Array(ch) { FloatArray(hop) }
    private val prevGain = Array(ch) { FloatArray(bins) { 1f } }
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private val gain = FloatArray(bins)
    private val outHop = Array(ch) { FloatArray(hop) }
    private var fill = 0
    private var toDrop = n - hop
    private var inCount = 0L
    private var outCount = 0L

    fun reset() {
        for (c in 0 until ch) {
            hist[c].fill(0f); cur[c].fill(0f); tail[c].fill(0f); prevGain[c].fill(1f)
        }
        fill = 0
        toDrop = n - hop
        inCount = 0
        outCount = 0
    }

    /** Processa [frames] quadros de [input]; escreve em [out] e devolve quantos quadros saíram. */
    fun process(input: FloatArray, frames: Int, profile: FloatArray, strength: Float, out: FloatArray): Int {
        var written = 0
        for (f in 0 until frames) {
            for (c in 0 until ch) cur[c][fill] = input[f * ch + c]
            fill++
            inCount++
            if (fill == hop) {
                runHop(profile, strength)
                written = drain(out, written)
                fill = 0
            }
        }
        return written
    }

    /** Fim do fluxo: completa com silêncio e devolve o restante. */
    fun flush(profile: FloatArray, strength: Float, out: FloatArray): Int {
        var written = 0
        var guard = 0
        while (outCount < inCount && guard++ < 4) {
            for (c in 0 until ch) for (i in fill until hop) cur[c][i] = 0f
            fill = hop
            runHop(profile, strength)
            written = drain(out, written)
            fill = 0
        }
        return written
    }

    private fun drain(out: FloatArray, start: Int): Int {
        var written = start
        for (i in 0 until hop) {
            if (toDrop > 0) { toDrop--; continue }
            if (outCount >= inCount) break
            for (c in 0 until ch) out[written * ch + c] = outHop[c][i]
            written++
            outCount++
        }
        return written
    }

    private fun runHop(profile: FloatArray, strength: Float) {
        val s = strength.coerceIn(0f, 1f)
        val over = 1.2f + 2.8f * s
        val floor = 10f.pow(-(6f + 26f * s) / 20f)
        for (c in 0 until ch) {
            val h = hist[c]
            val x = cur[c]
            for (i in 0 until hop) {
                re[i] = h[i] * w[i]
                re[i + hop] = x[i] * w[i + hop]
            }
            im.fill(0f)
            RadixFft.transform(re, im, inverse = false)
            // ganho por faixa: tira a energia que bate com o perfil do ruído
            for (k in 0 until bins) {
                val p = re[k] * re[k] + im[k] * im[k] + 1e-12f
                val nk = profile[k] * profile[k]
                gain[k] = max(floor, 1f - over * nk / p)
            }
            // suaviza no tempo e entre faixas vizinhas (evita "ruído musical")
            val pg = prevGain[c]
            for (k in 0 until bins) {
                val a = gain[(k - 1).coerceAtLeast(0)]
                val b = gain[k]
                val d = gain[(k + 1).coerceAtMost(bins - 1)]
                val sm = 0.25f * a + 0.5f * b + 0.25f * d
                val g = if (sm > pg[k]) sm else 0.55f * sm + 0.45f * pg[k]
                pg[k] = g
            }
            for (k in 0 until bins) {
                val g = pg[k]
                re[k] *= g; im[k] *= g
                if (k in 1 until bins - 1) { re[n - k] *= g; im[n - k] *= g }
            }
            RadixFft.transform(re, im, inverse = true)
            val t = tail[c]
            val o = outHop[c]
            for (i in 0 until hop) {
                o[i] = t[i] + re[i] * w[i]
                t[i] = re[i + hop] * w[i + hop]
            }
            System.arraycopy(x, 0, h, 0, hop)
        }
    }
}
