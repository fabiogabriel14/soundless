package com.soundless.app.subtitles

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.soundless.app.core.SubWord
import java.io.File
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import kotlin.math.exp
import kotlin.math.ln

/**
 * Reconhecimento com NVIDIA Parakeet TDT 0.6B v3 (25 línguas europeias, com pontuação).
 * Ouve o trecho inteiro de uma vez (sem gerar palavra por palavra como o Whisper),
 * por isso é muito mais rápido e esquenta bem menos o celular.
 */
class ParakeetAsr(dir: File, threads: Int) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private fun opts(t: Int) = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(t)
        setInterOpNumThreads(1)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        setCPUArenaAllocator(false)
        setMemoryPatternOptimization(false)
    }
    private val enc = env.createSession(File(dir, "encoder.int8.onnx").absolutePath, opts(threads))
    private val dec = env.createSession(File(dir, "decoder.int8.onnx").absolutePath, opts(1))
    private val joi = env.createSession(File(dir, "joiner.int8.onnx").absolutePath, opts(1))
    private val tokens: Array<String> = File(dir, "tokens.txt").readLines(Charsets.UTF_8).filter { it.isNotBlank() }.let { lines ->
        val arr = arrayOfNulls<String>(lines.size)
        lines.forEach { l -> val sp = l.lastIndexOf(' '); arr[l.substring(sp + 1).trim().toInt()] = l.substring(0, sp) }
        Array(arr.size) { arr[it] ?: "" }
    }
    private val vocab = tokens.size
    private val blank = vocab - 1
    private val encNames = enc.inputNames.toList()
    private val decNames = dec.inputNames.toList()
    private val joiNames = joi.inputNames.toList()
    private val hidden = 640
    private val layers = 2

    /** Milissegundos por quadro de saída do encoder (10 ms × subamostragem 8). */
    private val frameMs = 80L

    private inner class DecState {
        var out = FloatArray(hidden)
        var s0 = FloatArray(layers * hidden)
        var s1 = FloatArray(layers * hidden)
    }

    private fun runDecoder(token: Int, st: DecState) {
        val shapeS = longArrayOf(layers.toLong(), 1, hidden.toLong())
        OnnxTensor.createTensor(env, IntBuffer.wrap(intArrayOf(token)), longArrayOf(1, 1)).use { tgt ->
            OnnxTensor.createTensor(env, IntBuffer.wrap(intArrayOf(1)), longArrayOf(1)).use { len ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(st.s0), shapeS).use { a ->
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(st.s1), shapeS).use { b ->
                        dec.run(mapOf(decNames[0] to tgt, decNames[1] to len, decNames[2] to a, decNames[3] to b)).use { r ->
                            val o = FloatArray(hidden); (r.get(0) as OnnxTensor).floatBuffer.get(o)
                            val n0 = FloatArray(layers * hidden); (r.get(2) as OnnxTensor).floatBuffer.get(n0)
                            val n1 = FloatArray(layers * hidden); (r.get(3) as OnnxTensor).floatBuffer.get(n1)
                            st.out = o; st.s0 = n0; st.s1 = n1
                        }
                    }
                }
            }
        }
    }

    /**
     * Transcreve [pcm] (mono 16 kHz) e devolve palavras com tempo, deslocadas de [offMs].
     * [cancelled] é checado a cada quadro.
     */
    fun transcribe(pcm: FloatArray, offMs: Long, cancelled: () -> Boolean = { false }): List<SubWord> {
        if (pcm.size < 1600) return emptyList()
        val (feat, t) = NemoFeatures.compute(pcm)
        var encOut = FloatArray(0)
        var tOut = 0
        var dim = 0
        OnnxTensor.createTensor(env, FloatBuffer.wrap(feat), longArrayOf(1, NemoFeatures.N_MELS.toLong(), t.toLong())).use { x ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(t.toLong())), longArrayOf(1)).use { l ->
                enc.run(mapOf(encNames[0] to x, encNames[1] to l)).use { r ->
                    val o = r.get(0) as OnnxTensor
                    val shape = o.info.shape // [1, 1024, T']
                    dim = shape[1].toInt()
                    val full = shape[2].toInt()
                    val lens = (r.get(1) as OnnxTensor).longBuffer
                    tOut = minOf(full, lens.get(0).toInt())
                    encOut = FloatArray(dim * full)
                    o.floatBuffer.get(encOut)
                    // guarda o tamanho completo para indexar
                    fullT = full
                }
            }
        }
        if (cancelled()) return emptyList()

        val st = DecState()
        runDecoder(blank, st)
        val frame = FloatArray(dim)
        data class Tok(val id: Int, val t: Int, val dur: Int, val logp: Float)
        val found = ArrayList<Tok>()
        var tt = 0
        var perFrame = 0
        val logits = FloatArray(vocab + 8)
        while (tt < tOut) {
            if (cancelled()) return emptyList()
            for (c in 0 until dim) frame[c] = encOut[c * fullT + tt]
            var outSize = 0
            OnnxTensor.createTensor(env, FloatBuffer.wrap(frame), longArrayOf(1, dim.toLong(), 1)).use { e ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(st.out), longArrayOf(1, hidden.toLong(), 1)).use { d ->
                    joi.run(mapOf(joiNames[0] to e, joiNames[1] to d)).use { r ->
                        val fb = (r.get(0) as OnnxTensor).floatBuffer
                        outSize = fb.remaining()
                        fb.get(logits, 0, minOf(outSize, logits.size))
                    }
                }
            }
            var y = 0
            for (k in 1 until vocab) if (logits[k] > logits[y]) y = k
            val nd = (outSize - vocab).coerceAtLeast(1)
            var skip = 0
            for (k in 1 until nd) if (logits[vocab + k] > logits[vocab + skip]) skip = k
            if (y != blank) {
                // log-probabilidade do token (confiança)
                var mx = Float.NEGATIVE_INFINITY
                for (k in 0 until vocab) if (logits[k] > mx) mx = logits[k]
                var sum = 0.0
                for (k in 0 until vocab) sum += exp((logits[k] - mx).toDouble())
                val lp = (logits[y] - mx - ln(sum)).toFloat()
                found += Tok(y, tt, skip, lp)
                runDecoder(y, st)
                perFrame++
            }
            if (skip > 0) perFrame = 0
            if (perFrame >= 5) { perFrame = 0; skip = 1 }
            if (y == blank && skip == 0) skip = 1
            tt += skip
        }

        // tokens SentencePiece → palavras ("▁" começa palavra)
        val words = ArrayList<SubWord>()
        var text = StringBuilder()
        var wStart = 0
        var wEnd = 0
        var lpSum = 0f
        var lpN = 0
        fun flush() {
            val w = text.toString().trim()
            if (w.isNotEmpty()) {
                val s = offMs + wStart * frameMs
                val e = maxOf(offMs + wEnd * frameMs, s + 60)
                words += SubWord(w, s, e, confidence = exp(lpSum / lpN.coerceAtLeast(1)).coerceIn(0f, 1f))
            }
            text = StringBuilder(); lpSum = 0f; lpN = 0
        }
        for (tok in found) {
            val piece = tokens.getOrElse(tok.id) { "" }
            if (piece.startsWith("<") && piece.endsWith(">")) continue
            val starts = piece.startsWith("▁")
            if (starts && text.isNotEmpty()) flush()
            if (text.isEmpty()) wStart = tok.t
            text.append(piece.replace('▁', ' '))
            wEnd = tok.t + maxOf(1, tok.dur)
            lpSum += tok.logp; lpN++
        }
        flush()
        // fim de cada palavra não passa do começo da seguinte
        for (i in 0 until words.size - 1) {
            if (words[i].endMs > words[i + 1].startMs) words[i] = words[i].copy(endMs = maxOf(words[i].startMs + 40, words[i + 1].startMs))
        }
        return words
    }

    private var fullT = 0

    override fun close() {
        enc.close(); dec.close(); joi.close()
    }

    companion object {
        /** Línguas que o Parakeet v3 reconhece (as do app que ficam fora usam o Whisper). */
        val languages = setOf(
            "auto", "pt", "en", "es", "fr", "it", "de", "nl", "pl", "ru", "uk", "sv", "da", "fi", "cs", "sk",
            "hu", "ro", "bg", "hr", "sl", "el", "et", "lv", "lt", "mt",
        )
        val files = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")
    }
}
