package com.soundless.app.ai

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * FFT complexa de tamanho qualquer da forma p·2^k (p pequeno), feita com uma etapa de
 * decimação no tempo por p sobre FFTs radix-2. Serve 960 (15·64) e 6144 (3·2048).
 */
class MixedFft(val n: Int) {
    private val m: Int
    private val p: Int
    private val log2m: Int
    private val bitrev: IntArray
    private val twRe: FloatArray // e^{-2πi k/m}, k < m/2
    private val twIm: FloatArray
    private val cosN: FloatArray // e^{-2πi j/n}, j < n
    private val sinN: FloatArray
    private val yr: Array<FloatArray>
    private val yi: Array<FloatArray>

    init {
        var mm = 1
        while (n % (mm * 2) == 0) mm *= 2
        m = mm
        p = n / m
        require(p <= 64) { "FFT $n: fator ímpar grande demais" }
        log2m = Integer.numberOfTrailingZeros(m)
        bitrev = IntArray(m) { i -> if (m == 1) 0 else Integer.reverse(i) ushr (32 - log2m) }
        twRe = FloatArray(maxOf(1, m / 2)) { cos(-2.0 * PI * it / m).toFloat() }
        twIm = FloatArray(maxOf(1, m / 2)) { sin(-2.0 * PI * it / m).toFloat() }
        cosN = FloatArray(n) { cos(2.0 * PI * it / n).toFloat() }
        sinN = FloatArray(n) { (-sin(2.0 * PI * it / n)).toFloat() }
        yr = Array(p) { FloatArray(m) }
        yi = Array(p) { FloatArray(m) }
    }

    private fun radix2(re: FloatArray, im: FloatArray, inverse: Boolean) {
        for (i in 0 until m) {
            val j = bitrev[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var size = 2
        while (size <= m) {
            val half = size / 2
            val step = m / size
            var start = 0
            while (start < m) {
                var k = 0
                for (j in start until start + half) {
                    val wr = twRe[k]
                    val wi = if (inverse) -twIm[k] else twIm[k]
                    val l = j + half
                    val xr = re[l] * wr - im[l] * wi
                    val xi = re[l] * wi + im[l] * wr
                    re[l] = re[j] - xr; im[l] = im[j] - xi
                    re[j] += xr; im[j] += xi
                    k += step
                }
                start += size
            }
            size *= 2
        }
    }

    /** Transformada in-place (sem normalizar; a inversa não divide por n). */
    fun transform(re: FloatArray, im: FloatArray, inverse: Boolean) {
        for (r in 0 until p) {
            val a = yr[r]; val b = yi[r]
            var idx = r
            for (j in 0 until m) { a[j] = re[idx]; b[j] = im[idx]; idx += p }
            radix2(a, b, inverse)
        }
        if (p == 1) {
            System.arraycopy(yr[0], 0, re, 0, n); System.arraycopy(yi[0], 0, im, 0, n)
            return
        }
        val sgn = if (inverse) -1f else 1f
        for (k in 0 until n) {
            val km = k and (m - 1)
            var sr = 0f
            var si = 0f
            var tw = 0
            for (r in 0 until p) {
                val c = cosN[tw]; val s = sgn * sinN[tw]
                val ar = yr[r][km]; val ai = yi[r][km]
                sr += ar * c - ai * s
                si += ar * s + ai * c
                tw += k; if (tw >= n) tw -= n
            }
            re[k] = sr; im[k] = si
        }
    }
}

/** STFT/ISTFT reais (convenção do numpy: X[k] = Σ x[t]·e^{-2πikt/n}). */
class RealStft(val n: Int, val window: FloatArray) {
    private val fft = MixedFft(n)
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    val bins = n / 2 + 1

    /** rfft de um quadro já janelado internamente: entrada [frame] (n amostras). */
    fun forward(frame: FloatArray, outRe: FloatArray, outIm: FloatArray, outOff: Int = 0) {
        for (i in 0 until n) { re[i] = frame[i] * window[i]; im[i] = 0f }
        fft.transform(re, im, false)
        System.arraycopy(re, 0, outRe, outOff, bins)
        System.arraycopy(im, 0, outIm, outOff, bins)
    }

    /** irfft + janela de síntese; resultado em [out] (n amostras). */
    fun inverse(specRe: FloatArray, specIm: FloatArray, off: Int, out: FloatArray) {
        for (k in 0 until bins) { re[k] = specRe[off + k]; im[k] = specIm[off + k] }
        // a irfft do numpy ignora a parte imaginária do DC e de Nyquist
        im[0] = 0f
        if (n % 2 == 0) im[n / 2] = 0f
        for (k in bins until n) { re[k] = re[n - k]; im[k] = -im[n - k] }
        fft.transform(re, im, true)
        val s = 1f / n
        for (i in 0 until n) out[i] = re[i] * s * window[i]
    }

    companion object {
        fun vorbis(len: Int): FloatArray {
            val half = len / 2.0f
            return FloatArray(len) { i ->
                val s = sin(0.5f * PI.toFloat() * (i + 0.5f) / half)
                sin(0.5f * PI.toFloat() * s * s)
            }
        }

        /** Hann periódica (como torch.hann_window). */
        fun hann(len: Int): FloatArray = FloatArray(len) { i -> (0.5 - 0.5 * cos(2.0 * PI * i / len)).toFloat() }
    }
}

/** Índice com espelhamento ("reflect") para o padding centralizado. */
internal fun reflectIndex(i: Long, len: Long): Long {
    if (len <= 1) return 0
    var x = i
    val period = 2 * (len - 1)
    x = ((x % period) + period) % period
    return if (x < len) x else period - x
}

/**
 * Reamostragem por sinc janelada (Blackman), de alta qualidade, com tabela polifásica.
 * Lê de [src] (intercalado, [channels] canais) e grava no [sink] em blocos.
 */
class SincResampler(private val inRate: Int, private val outRate: Int, private val channels: Int) {
    private val halfTaps = 24
    private val phases = 512
    private val cutoff = minOf(1.0, outRate.toDouble() / inRate) * 0.97
    private val scale = cutoff // passo dos zeros da sinc em amostras de entrada
    private val span = kotlin.math.ceil(halfTaps / scale).toInt()
    private val table: FloatArray

    init {
        // tabela da função núcleo h(x) para x em [0, span] com resolução 1/phases
        val size = span * phases + 2
        table = FloatArray(size) { idx ->
            val x = idx.toDouble() / phases
            kernel(x).toFloat()
        }
    }

    private fun kernel(x: Double): Double {
        val ax = abs(x)
        if (ax >= span) return 0.0
        val t = ax * scale
        val sinc = if (t < 1e-9) 1.0 else sin(PI * t) / (PI * t)
        val w = ax / span // 0..1
        val blackman = 0.42 + 0.5 * cos(PI * w) + 0.08 * cos(2 * PI * w)
        return scale * sinc * blackman
    }

    private fun h(x: Double): Float {
        val ax = abs(x) * phases
        val i = ax.toInt()
        if (i >= table.size - 1) return 0f
        val f = (ax - i).toFloat()
        return table[i] + (table[i + 1] - table[i]) * f
    }

    fun outFrames(inFrames: Long): Long = inFrames * outRate / inRate

    /** Reamostra tudo; [emit] recebe blocos intercalados (array, quadros). */
    fun process(src: PcmSource, emit: (FloatArray, Int) -> Unit, progress: (Float) -> Unit = {}, cancelled: () -> Boolean = { false }) {
        val inFrames = src.frames
        val total = outFrames(inFrames)
        val block = 8192
        val buf = FloatArray(block * channels)
        var o = 0L
        val ratio = inRate.toDouble() / outRate
        while (o < total) {
            if (cancelled()) return
            val nOut = minOf(block.toLong(), total - o).toInt()
            for (j in 0 until nOut) {
                val t = (o + j) * ratio
                val center = kotlin.math.floor(t).toLong()
                val frac = t - center
                val k0 = maxOf(0L, center - span + 1)
                val k1 = minOf(inFrames - 1, center + span)
                for (c in 0 until channels) {
                    val sc = if (src.channels > c) c else 0
                    var acc = 0f
                    var k = k0
                    while (k <= k1) {
                        acc += src.get(k, sc) * h(k - center - frac)
                        k++
                    }
                    buf[j * channels + c] = acc
                }
            }
            emit(buf, nOut)
            o += nOut
            progress(o.toFloat() / total)
        }
    }
}
