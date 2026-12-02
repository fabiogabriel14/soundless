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
