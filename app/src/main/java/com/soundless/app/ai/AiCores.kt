package com.soundless.app.ai

/** Áudio intercalado com acesso aleatório (arquivo mapeado ou array). */
interface PcmSource {
    val frames: Long
    val channels: Int
    fun get(frame: Long, ch: Int): Float
}

class ArraySource(private val data: FloatArray, override val channels: Int) : PcmSource {
    override val frames: Long = (data.size / channels).toLong()
    override fun get(frame: Long, ch: Int): Float = data[(frame * channels + ch).toInt()]
}

/** Média dos canais de outra fonte (mono). */
class MonoOf(private val s: PcmSource) : PcmSource {
    override val frames get() = s.frames
    override val channels = 1
    override fun get(frame: Long, ch: Int): Float {
        if (s.channels == 1) return s.get(frame, 0)
        var a = 0f
        for (c in 0 until s.channels) a += s.get(frame, c)
        return a / s.channels
    }
}

/** Um passo do modelo de voz: espectro do quadro (re,im intercalados) → espectro limpo. */
fun interface FrameModel {
    fun run(spec: FloatArray, out: FloatArray)
}

/** Modelo de separação: entrada [4, dimF, dimT] → saída [4, dimF, dimT] (voz). */
fun interface SpecModel {
    fun run(input: FloatArray, output: FloatArray)
}

/**
 * Voz de estúdio (DPDFNet): STFT com janela Vorbis, um quadro por vez pelo modelo com
 * estado, ISTFT por sobreposição e soma. Mesmo resultado do sherpa-onnx (verificado
 * em Python); a saída já vem alinhada com a entrada (latência compensada).
 */
class StudioVoiceCore(private val nFft: Int, private val hop: Int, private val winLen: Int, private val model: FrameModel) {
    private val win = RealStft.vorbis(winLen).let { w -> if (winLen == nFft) w else FloatArray(nFft).also { System.arraycopy(w, 0, it, (nFft - winLen) / 2, winLen) } }
    private val stft = RealStft(nFft, win)

    /** Processa a fonte mono inteira; [emit] recebe blocos de amostras na ordem. */
    fun process(src: PcmSource, emit: (FloatArray, Int) -> Unit, progress: (Float) -> Unit = {}, cancelled: () -> Boolean = { false }) {
        val len = src.frames
        val n = nFft
        val h = hop
        require(n == 2 * h) { "Esperado hop = n/2" }
        val bins = stft.bins
        val frames = 1 + len / h
        val frame = FloatArray(n)
        val sRe = FloatArray(bins)
        val sIm = FloatArray(bins)
        val inSpec = FloatArray(bins * 2)
        val outSpec = FloatArray(bins * 2)
        val oRe = FloatArray(bins)
        val oIm = FloatArray(bins)
        val synth = FloatArray(n)
        val acc = FloatArray(n)
        val den = FloatArray(h) { j -> win[j] * win[j] + win[j + h] * win[j + h] }
        val den0 = FloatArray(h) { j -> win[j] * win[j] }
        // descarta: h (centro) + 2·winLen (latência do modelo)
        var skip = h.toLong() + 2L * winLen
        var written = 0L
        val outBuf = FloatArray(h)
        for (f in 0 until frames) {
            if (cancelled()) return
            val start = f * h - n / 2
            for (i in 0 until n) frame[i] = src.get(reflectIndex(start + i, len), 0)
            stft.forward(frame, sRe, sIm)
            for (k in 0 until bins) { inSpec[2 * k] = sRe[k]; inSpec[2 * k + 1] = sIm[k] }
            model.run(inSpec, outSpec)
            for (k in 0 until bins) { oRe[k] = outSpec[2 * k]; oIm[k] = outSpec[2 * k + 1] }
            stft.inverse(oRe, oIm, 0, synth)
            for (i in 0 until n) acc[i] += synth[i]
            // amostras [f·h, f·h+h) estão completas
            val d = if (f == 0L) den0 else den
            var cnt = 0
            for (j in 0 until h) {
                val v = if (d[j] > 0f) acc[j] / d[j] else acc[j]
                if (skip > 0) { skip--; continue }
                if (written + cnt >= len) break
                outBuf[cnt++] = v
            }
            if (cnt > 0) { emit(outBuf, cnt); written += cnt }
            System.arraycopy(acc, h, acc, 0, h)
            java.util.Arrays.fill(acc, h, n, 0f)
            if (f % 64 == 0L) progress(f.toFloat() / frames)
        }
        // completa com silêncio até o tamanho original
        java.util.Arrays.fill(outBuf, 0f)
        while (written < len) {
            val c = minOf(h.toLong(), len - written).toInt()
            emit(outBuf, c); written += c
        }
        progress(1f)
    }
}

/**
 * Separação de voz (UVR MDX-Net): blocos de 15 s com 1 s de margem, cada bloco em
 * segmentos de dimT quadros; o modelo devolve o espectro da voz. Igual ao sherpa-onnx.
 */
class SeparatorCore(
    private val nFft: Int,
    private val hop: Int,
    private val dimF: Int,
    private val dimT: Int,
    private val sampleRate: Int,
    private val model: SpecModel,
) {
    private val win = RealStft.hann(nFft)
    private val stft = RealStft(nFft, win)
    private val bins = nFft / 2 + 1

    private val input = FloatArray(4 * dimF * dimT)
    private val output = FloatArray(4 * dimF * dimT)
    private val specRe = Array(2) { FloatArray(dimT * bins) }
    private val specIm = Array(2) { FloatArray(dimT * bins) }

    /** Número de chamadas do modelo (para o progresso). */
    fun segmentCount(frames: Long): Int {
        var total = 0
        forEachChunk(frames) { a, b, _, _ -> total += segmentsIn((b - a).toInt()) }
        return total
    }

    private fun segmentsIn(n: Int): Int {
        val trim = nFft / 2
        val csize = hop * (dimT - 1)
        val gen = csize - 2 * trim
        val pad = gen - n % gen
        return (n + pad) / gen
    }

    private inline fun forEachChunk(len: Long, f: (Long, Long, Boolean, Boolean) -> Unit) {
        var cs = 15L * sampleRate
        if (len < cs) cs = len
        val margin = minOf(sampleRate.toLong(), cs)
        val list = ArrayList<LongArray>()
        var i = 0L
        while (i < len) {
            val a = maxOf(0L, i - margin)
            val b = minOf(i + cs + margin, len)
            if (a >= b) break
            list += longArrayOf(a, b)
            if (b == len) break
            i += cs
        }
        list.forEachIndexed { k, r -> f(r[0], r[1], k == 0, k == list.lastIndex) }
    }

    /** Separa a fonte estéreo; [emit] recebe a voz (estéreo intercalado) em ordem. */
    fun process(src: PcmSource, emit: (FloatArray, Int) -> Unit, progress: (Float) -> Unit = {}, cancelled: () -> Boolean = { false }) {
        val len = src.frames
        val total = segmentCount(len).coerceAtLeast(1)
        var done = 0
        val margin = minOf(sampleRate.toLong(), if (len < 15L * sampleRate) len else 15L * sampleRate).toInt()
        forEachChunk(len) { a, b, first, last ->
            if (cancelled()) return
            val n = (b - a).toInt()
            val trim = nFft / 2
            val csize = hop * (dimT - 1)
            val gen = csize - 2 * trim
            val pad = gen - n % gen
            val padded = Array(2) { FloatArray(trim + n + pad + trim) }
            for (c in 0 until 2) {
                val sc = if (src.channels > 1) c else 0
                val p = padded[c]
                for (t in 0 until n) p[trim + t] = src.get(a + t, sc)
            }
            val outLen = (n + pad)
            val voc = Array(2) { FloatArray(outLen) }
            var pos = 0
            var seg = 0
            while (seg < n + pad) {
                if (cancelled()) return
                runSegment(padded, seg, csize)
                // ISTFT de cada canal e corte das bordas
                for (c in 0 until 2) {
                    val y = istft(specRe[c], specIm[c])
                    System.arraycopy(y, trim, voc[c], pos, gen)
                }
                pos += gen
                seg += gen
                done++
                progress(done.toFloat() / total)
            }
            val s = if (first) 0 else margin
            val e = if (last) outLen - pad else outLen - pad - margin
            val cnt = (e - s).coerceAtLeast(0)
            val inter = FloatArray(cnt * 2)
            for (t in 0 until cnt) { inter[2 * t] = voc[0][s + t]; inter[2 * t + 1] = voc[1][s + t] }
            emit(inter, cnt)
        }
    }

    private val frameBuf = FloatArray(nFft)
    private val tmpRe = FloatArray(bins)
    private val tmpIm = FloatArray(bins)

    private fun runSegment(padded: Array<FloatArray>, start: Int, csize: Int) {
        for (c in 0 until 2) {
            val p = padded[c]
            for (f in 0 until dimT) {
                val st = f * hop - nFft / 2
                for (i in 0 until nFft) {
                    val idx = reflectIndex((st + i).toLong(), csize.toLong()).toInt()
                    frameBuf[i] = p[start + idx]
                }
                stft.forward(frameBuf, tmpRe, tmpIm)
                System.arraycopy(tmpRe, 0, specRe[c], f * bins, bins)
                System.arraycopy(tmpIm, 0, specIm[c], f * bins, bins)
            }
        }
        // entrada [ch0 re, ch0 im, ch1 re, ch1 im], cada um [dimF][dimT]
        for (c in 0 until 2) {
            val baseRe = (2 * c) * dimF * dimT
            val baseIm = (2 * c + 1) * dimF * dimT
            val re = specRe[c]; val im = specIm[c]
            for (j in 0 until dimF) {
                val row = j * dimT
                for (k in 0 until dimT) {
                    input[baseRe + row + k] = re[k * bins + j]
                    input[baseIm + row + k] = im[k * bins + j]
                }
            }
        }
        model.run(input, output)
        for (c in 0 until 2) {
            val baseRe = (2 * c) * dimF * dimT
            val baseIm = (2 * c + 1) * dimF * dimT
            val re = specRe[c]; val im = specIm[c]
            for (k in 0 until dimT) {
                for (j in 0 until dimF) {
                    re[k * bins + j] = output[baseRe + j * dimT + k]
                    im[k * bins + j] = output[baseIm + j * dimT + k]
                }
                for (j in dimF until bins) { re[k * bins + j] = 0f; im[k * bins + j] = 0f }
            }
        }
    }

    private val synth = FloatArray(nFft)

    /** ISTFT com centro: devolve hop·(dimT−1) amostras. */
    private fun istft(re: FloatArray, im: FloatArray): FloatArray {
        val total = nFft + (dimT - 1) * hop
        val y = FloatArray(total)
        val den = FloatArray(total)
        for (f in 0 until dimT) {
            stft.inverse(re, im, f * bins, synth)
            val o = f * hop
            for (i in 0 until nFft) { y[o + i] += synth[i]; den[o + i] += win[i] * win[i] }
        }
        val out = FloatArray(total - nFft)
        for (i in out.indices) {
            val g = i + nFft / 2
            out[i] = if (den[g] > 0f) y[g] / den[g] else y[g]
        }
        return out
    }
}
