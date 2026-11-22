package com.soundless.app.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/** FFT radix-2 complexa in-place (tamanho potência de 2). */
class Fft(private val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { -sin(2 * PI * it / n).toFloat() }
    private val rev = IntArray(n).also { r ->
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    fun transform(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val tr = re[j + half] * cosT[k] - im[j + half] * sinT[k]
                    val ti = re[j + half] * sinT[k] + im[j + half] * cosT[k]
                    re[j + half] = re[j] - tr; im[j + half] = im[j] - ti
                    re[j] += tr; im[j] += ti
                    k += step
                }
                i += size
            }
            size *= 2
        }
    }
}

/**
 * Coleta colunas de espectrograma (bandas log de 60 Hz a 16 kHz) a partir de áudio mono.
 * Escrito pela thread de áudio, lido pela UI (cópia sob trava, barata).
 */
class SpectrogramTap(val bands: Int = 72, val columns: Int = 220) {
    private val n = 1024
    private val fft = Fft(n)
    private val win = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / n)).toFloat() }
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private val buf = FloatArray(n)
    private var fill = 0
    private val edges = IntArray(bands + 1) { b ->
        val f = 60.0 * Math.pow(16000.0 / 60.0, b / bands.toDouble())
        (f / 48000.0 * n).toInt().coerceIn(1, n / 2 - 1)
    }

    private val lock = Any()
    /** [columns][bands] em dB normalizado 0..1, anel. */
    private val data = Array(columns) { FloatArray(bands) }
    private var head = 0
    @Volatile var version = 0L
        private set

    fun push(x: Float) {
        buf[fill++] = x
        if (fill == n) {
            analyze()
            // 50% de sobreposição
            System.arraycopy(buf, n / 2, buf, 0, n / 2)
            fill = n / 2
        }
    }

    private fun analyze() {
        for (i in 0 until n) { re[i] = buf[i] * win[i]; im[i] = 0f }
        fft.transform(re, im)
        val col = FloatArray(bands)
        for (b in 0 until bands) {
            var e = 0f
            val a = edges[b]; val z = max(edges[b + 1], a + 1)
            for (k in a until z) e = max(e, re[k] * re[k] + im[k] * im[k])
            val db = 10f * log10(e + 1e-12f) - 10f * log10((n * n / 16).toFloat())
            col[b] = ((db + 90f) / 80f).coerceIn(0f, 1f)
        }
        synchronized(lock) {
            data[head] = col
            head = (head + 1) % columns
        }
        version++
    }

    /** Copia em ordem cronológica (mais antiga primeiro). */
    fun snapshot(out: Array<FloatArray>) {
        synchronized(lock) {
            for (i in 0 until columns) out[i] = data[(head + i) % columns]
        }
    }

    fun clear() {
        synchronized(lock) { for (c in data) c.fill(0f) }
        fill = 0
        version++
    }
}
