package com.soundless.app.media

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import java.nio.FloatBuffer

/**
 * Recorte fino da pessoa (MODNet, Apache-2.0): em vez de "pessoa sim/não", dá a
 * transparência de cada pixel — o contorno do ombro, da orelha e dos fios de cabelo sai
 * justo, sem a sobra de parede em volta. Roda no aparelho (~26 MB, baixado uma vez).
 */
class PersonMatting private constructor(private val session: OrtSession, private val env: OrtEnvironment) : AutoCloseable {
    private val input = session.inputNames.first()
    private var buf: FloatBuffer? = null

    /**
     * [argb] em [w]x[h] (já na orientação de exibição, nas medidas de [dims]) → transparência
     * 0..255 no mesmo tamanho.
     */
    fun run(argb: IntArray, w: Int, h: Int, out: ByteArray) {
        val n = w * h
        val fb = buf?.takeIf { it.capacity() == 3 * n } ?: FloatBuffer.allocate(3 * n).also { buf = it }
        fb.clear()
        val k = 2f / 255f
        for (i in 0 until n) fb.put(i, ((argb[i] shr 16) and 255) * k - 1f)
        for (i in 0 until n) fb.put(n + i, ((argb[i] shr 8) and 255) * k - 1f)
        for (i in 0 until n) fb.put(2 * n + i, (argb[i] and 255) * k - 1f)
        fb.rewind()
        OnnxTensor.createTensor(env, fb, longArrayOf(1, 3, h.toLong(), w.toLong())).use { t ->
            session.run(mapOf(input to t)).use { r ->
                val o = (r[0] as OnnxTensor).floatBuffer
                for (i in 0 until n) out[i] = (o.get(i).coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
            }
        }
    }

    override fun close() { runCatching { session.close() } }

    companion object {
        const val URL = "https://huggingface.co/Xenova/modnet/resolve/main/onnx/model.onnx"
        private const val MIN_BYTES = 25_000_000L

        fun file(context: Context) = File(File(context.filesDir, "models").apply { mkdirs() }, "recorte-pessoa-modnet.onnx")
        fun isReady(context: Context) = file(context).let { it.exists() && it.length() > MIN_BYTES }

        /** Baixa o modelo (uma vez). */
        suspend fun ensure(context: Context, onProgress: (Float) -> Unit) {
            if (isReady(context)) return
            com.soundless.app.data.ModelDownloads.fetch(java.net.URL(URL), file(context), onProgress)
            check(isReady(context)) { "O modelo de recorte veio incompleto." }
        }

        fun open(context: Context): PersonMatting {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                val n = (com.soundless.app.subtitles.Cpu.fastCores() - 1).coerceIn(1, 4)
                val xnn = runCatching { addXnnpack(mapOf("intra_op_num_threads" to n.toString())) }.isSuccess
                setIntraOpNumThreads(if (xnn) 1 else n)
                setInterOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            return PersonMatting(env.createSession(file(context).path, opts), env)
        }

        /** Medidas de entrada (múltiplos de 32, lado menor 256) para um vídeo [dw]x[dh]. */
        fun dims(dw: Int, dh: Int): Pair<Int, Int> {
            val short = 256
            return if (dw <= dh) short to (((short.toFloat() * dh / dw) / 32f).let { Math.round(it) } * 32).coerceIn(256, 640)
            else (((short.toFloat() * dw / dh) / 32f).let { Math.round(it) } * 32).coerceIn(256, 640) to short
        }
    }
}

/**
 * "Objeto principal" (U²-Net pequeno, Apache-2.0, ~4,5 MB): marca o que se destaca na cena —
 * a pessoa com a fantasia, a caixa, o chapéu, o que ela segura. Sozinho seria grosseiro e
 * poderia pegar um móvel; por isso só soma ao recorte da pessoa as partes encostadas nela.
 */
class SubjectMatting private constructor(private val session: OrtSession, private val env: OrtEnvironment) : AutoCloseable {
    private val input = session.inputNames.first()
    private val buf = FloatBuffer.allocate(3 * S * S)
    private val out = FloatArray(S * S)

    /** [argb] [w]x[h] → [dst] 0..255 no mesmo tamanho. */
    fun run(argb: IntArray, w: Int, h: Int, dst: ByteArray) {
        val n = S * S
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        buf.clear()
        for (y in 0 until S) {
            val sy = ((y + 0.5f) * h / S - 0.5f).coerceIn(0f, h - 1f)
            val y0 = sy.toInt(); val y1 = (y0 + 1).coerceAtMost(h - 1); val fy = sy - y0
            for (x in 0 until S) {
                val sx = ((x + 0.5f) * w / S - 0.5f).coerceIn(0f, w - 1f)
                val x0 = sx.toInt(); val x1 = (x0 + 1).coerceAtMost(w - 1); val fx = sx - x0
                val p00 = argb[y0 * w + x0]; val p01 = argb[y0 * w + x1]; val p10 = argb[y1 * w + x0]; val p11 = argb[y1 * w + x1]
                for (c in 0..2) {
                    val sh = 16 - 8 * c
                    val v = (((p00 shr sh) and 255) * (1 - fx) + ((p01 shr sh) and 255) * fx) * (1 - fy) +
                        (((p10 shr sh) and 255) * (1 - fx) + ((p11 shr sh) and 255) * fx) * fy
                    buf.put(c * n + y * S + x, (v / 255f - mean[c]) / std[c])
                }
            }
        }
        buf.rewind()
        OnnxTensor.createTensor(env, buf, longArrayOf(1, 3, S.toLong(), S.toLong())).use { t ->
            session.run(mapOf(input to t)).use { r ->
                val o = (r[0] as OnnxTensor).floatBuffer
                o.get(out, 0, n)
            }
        }
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
        for (v in out) { if (v < lo) lo = v; if (v > hi) hi = v }
        val k = if (hi - lo > 1e-6f) 1f / (hi - lo) else 0f
        for (y in 0 until h) {
            val sy = ((y + 0.5f) * S / h - 0.5f).coerceIn(0f, S - 1f)
            val y0 = sy.toInt(); val y1 = (y0 + 1).coerceAtMost(S - 1); val fy = sy - y0
            for (x in 0 until w) {
                val sx = ((x + 0.5f) * S / w - 0.5f).coerceIn(0f, S - 1f)
                val x0 = sx.toInt(); val x1 = (x0 + 1).coerceAtMost(S - 1); val fx = sx - x0
                val v = (out[y0 * S + x0] * (1 - fx) + out[y0 * S + x1] * fx) * (1 - fy) + (out[y1 * S + x0] * (1 - fx) + out[y1 * S + x1] * fx) * fy
                dst[y * w + x] = (((v - lo) * k).coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
            }
        }
    }

    override fun close() { runCatching { session.close() } }

    companion object {
        private const val S = 320
        const val URL = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2netp.onnx"
        private const val MIN_BYTES = 4_000_000L

        fun file(context: Context) = File(File(context.filesDir, "models").apply { mkdirs() }, "recorte-objeto-u2netp.onnx")
        fun isReady(context: Context) = file(context).let { it.exists() && it.length() > MIN_BYTES }

        suspend fun ensure(context: Context) {
            if (isReady(context)) return
            com.soundless.app.data.ModelDownloads.fetch(java.net.URL(URL), file(context)) { }
            check(isReady(context)) { "O modelo de objeto veio incompleto." }
        }

        fun open(context: Context): SubjectMatting {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                val n = (com.soundless.app.subtitles.Cpu.fastCores() - 1).coerceIn(1, 4)
                val xnn = runCatching { addXnnpack(mapOf("intra_op_num_threads" to n.toString())) }.isSuccess
                setIntraOpNumThreads(if (xnn) 1 else n)
                setInterOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            return SubjectMatting(env.createSession(file(context).path, opts), env)
        }

        /**
         * Soma ao recorte da pessoa [person] só as partes do objeto [subj] que encostam nela
         * (componentes conectados que se sobrepõem à pessoa). Resultado fica em [person].
         */
        fun unionAttached(person: ByteArray, subj: ByteArray, w: Int, h: Int) {
            val n = w * h
            val label = IntArray(n)
            val stack = IntArray(n)
            val members = IntArray(n)
            var next = 1
            for (start in 0 until n) {
                if (label[start] != 0 || (subj[start].toInt() and 255) < 128) continue
                // preenche o componente e mede quanto dele já é pessoa
                var sp = 0; stack[sp++] = start; label[start] = next
                var area = 0; var inter = 0
                while (sp > 0) {
                    val p = stack[--sp]
                    members[area++] = p
                    if ((person[p].toInt() and 255) >= 128) inter++
                    val x = p % w; val y = p / w
                    if (x > 0) { val q = p - 1; if (label[q] == 0 && (subj[q].toInt() and 255) >= 128) { label[q] = next; stack[sp++] = q } }
                    if (x < w - 1) { val q = p + 1; if (label[q] == 0 && (subj[q].toInt() and 255) >= 128) { label[q] = next; stack[sp++] = q } }
                    if (y > 0) { val q = p - w; if (label[q] == 0 && (subj[q].toInt() and 255) >= 128) { label[q] = next; stack[sp++] = q } }
                    if (y < h - 1) { val q = p + w; if (label[q] == 0 && (subj[q].toInt() and 255) >= 128) { label[q] = next; stack[sp++] = q } }
                }
                if (inter > maxOf(30, area * 3 / 100)) {
                    // inclui o componente (e a borda suave dele em volta)
                    for (m in 0 until area) {
                        val p = members[m]
                        if ((subj[p].toInt() and 255) > (person[p].toInt() and 255)) person[p] = subj[p]
                    }
                    for (m in 0 until area) {
                        val p = members[m]
                        val x = p % w; val y = p / w
                        for (q in intArrayOf(if (x > 0) p - 1 else p, if (x < w - 1) p + 1 else p, if (y > 0) p - w else p, if (y < h - 1) p + w else p))
                            if ((subj[q].toInt() and 255) > (person[q].toInt() and 255)) person[q] = subj[q]
                    }
                }
                next++
            }
        }
    }
}
