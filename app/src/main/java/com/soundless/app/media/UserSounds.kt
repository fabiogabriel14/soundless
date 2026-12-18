package com.soundless.app.media

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.soundless.app.core.LibSound
import com.soundless.app.core.SoundLib
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Biblioteca de sons do usuário. Um arquivo com vários efeitos em sequência (como os pacotes
 * de efeitos para edição) é separado pelos silêncios: cada efeito vira um som.
 */
object UserSounds {
    const val RATE = 44_100
    @Volatile private var root: File? = null
    @Volatile private var app: Context? = null

    fun init(context: Context) {
        app = context.applicationContext
        root = File(context.filesDir, "sons").apply { mkdirs() }
        SoundLib.mine = list()
    }

    private val dir: File get() = root ?: error("UserSounds.init não foi chamado")
    private val index get() = File(dir, "lista.json")

    private fun list(): List<LibSound> = runCatching {
        val a = JSONArray(index.readText())
        (0 until a.length()).map { a.getJSONObject(it).let { o -> LibSound(o.getString("id"), o.getString("n"), SoundLib.MINE, o.getInt("d"), o.optInt("y", 0)) } }
            .filter { file(it.id).exists() }
    }.getOrDefault(emptyList())

    private fun save(list: List<LibSound>) {
        index.writeText(JSONArray().apply { list.forEach { put(JSONObject().put("id", it.id).put("n", it.name).put("d", it.ms).put("y", it.syncMs)) } }.toString())
        SoundLib.mine = list
    }

    private fun file(id: String) = File(dir, "${id.removePrefix("u:")}.wav")

    fun delete(id: String) {
        file(id).delete()
        save(list().filter { it.id != id })
    }

    fun rename(id: String, name: String) = save(list().map { if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }) else it })

    /**
     * Importa um arquivo de áudio (ou o som de um vídeo). Devolve os sons criados.
     * Silêncio de 0,15 s ou mais separa um efeito do outro.
     */
    suspend fun import(context: Context, uri: Uri, baseName: String): List<LibSound> {
        var fmt: PcmFormat? = null
        val mono = FloatArrayBuilder()
        AudioDecoder.decode(context, uri, onFormat = { fmt = it }) { buf, f ->
            val ch = f.channels
            if (f.float) {
                val fb = buf.order(ByteOrder.nativeOrder()).asFloatBuffer()
                val n = fb.remaining() / ch
                for (i in 0 until n) { var s = 0f; for (c in 0 until ch) s += fb.get(i * ch + c); mono.add(s / ch) }
            } else {
                val sb = buf.order(ByteOrder.nativeOrder()).asShortBuffer()
                val n = sb.remaining() / ch
                for (i in 0 until n) { var s = 0f; for (c in 0 until ch) s += sb.get(i * ch + c) / 32768f; mono.add(s / ch) }
            }
        }
        val inRate = fmt?.sampleRate ?: RATE
        val x = resample(mono.toArray(), inRate, RATE)
        val parts = split(x, RATE)
        val made = mutableListOf<LibSound>()
        val stamp = System.currentTimeMillis()
        val many = parts.size > 1
        parts.forEachIndexed { k, r ->
            val pad = RATE * 15 / 1000
            val a = max(0, r.first - pad)
            val b = min(x.size, r.last + pad)
            val seg = x.copyOfRange(a, b)
            // fades curtos: sem estalo no corte
            val f = min(seg.size / 4, RATE * 5 / 1000)
            for (i in 0 until f) { val g = i / f.toFloat(); seg[i] *= g; seg[seg.size - 1 - i] *= g }
            // volume por igual entre os sons (pico em -1 dBFS)
            val peak = seg.maxOf { kotlin.math.abs(it) }.coerceAtLeast(1e-4f)
            val gain = 0.89f / peak
            for (i in seg.indices) seg[i] *= gain
            val id = "u:s${stamp}_$k"
            WavWriter(file(id), RATE, 1, bits = 16).use { it.write(seg, seg.size) }
            made += LibSound(id, if (many) "$baseName ${k + 1}" else baseName, SoundLib.MINE, (seg.size * 1000L / RATE).toInt(), peakMs(seg))
        }
        save(list() + made)
        return made
    }

    /** Trechos com som, separados por silêncios de pelo menos 0,15 s (no máximo 80 trechos). */
    fun split(x: FloatArray, rate: Int): List<IntRange> {
        val hop = rate / 100 // 10 ms
        val n = x.size / hop
        if (n == 0) return emptyList()
        val db = FloatArray(n) { i ->
            var s = 0.0
            for (j in i * hop until (i + 1) * hop) s += x[j] * x[j]
            (10 * kotlin.math.log10(s / hop + 1e-12)).toFloat()
        }
        val top = db.max()
        val thr = max(-55f, top - 30f)
        val out = mutableListOf<IntRange>()
        var start = -1
        var quiet = 0
        for (i in 0 until n) {
            if (db[i] > thr) {
                if (start < 0) start = i
                quiet = 0
            } else if (start >= 0) {
                quiet++
                if (quiet >= 15) { // 0,15 s
                    val end = i - quiet + 1
                    if (end - start >= 6) out += (start * hop)..(end * hop)
                    start = -1; quiet = 0
                }
            }
        }
        if (start >= 0) {
            val end = n - quiet
            if (end - start >= 6) out += (start * hop)..min(x.size, end * hop)
        }
        // nada encontrado (som muito baixo ou contínuo): o arquivo inteiro, até 10 s
        if (out.isEmpty()) out += 0..min(x.size, rate * 10)
        return out.take(80).map { r -> r.first..min(r.last, r.first + rate * 10) }
    }

    /** Ponto mais forte do som (em ms), onde ele "cai" na palavra. */
    private fun peakMs(x: FloatArray): Int {
        val hop = RATE / 100
        var best = 0; var bestE = -1.0
        for (i in 0 until x.size / hop) {
            var e = 0.0
            for (j in i * hop until (i + 1) * hop) e += x[j] * x[j]
            if (e > bestE) { bestE = e; best = i }
        }
        return best * 10
    }

    /**
     * Lê um som da biblioteca em [rate] Hz, mono. [lengthMs] menor que o som corta o final
     * com um fade curto (sem estalo).
     */
    fun pcm(id: String, rate: Int, lengthMs: Int = 0): FloatArray {
        val bytes = runCatching {
            if (id.startsWith("a:")) app!!.assets.open("sfx/${id.removePrefix("a:")}.wav").use { it.readBytes() }
            else file(id).readBytes()
        }.getOrNull() ?: return FloatArray(0)
        val start = dataOffset(bytes)
        if (start < 0) return FloatArray(0)
        val sb = ByteBuffer.wrap(bytes, start, bytes.size - start).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        var x = FloatArray(sb.remaining()) { sb.get(it) / 32768f }
        if (lengthMs > 0) {
            val n = (lengthMs.toLong() * RATE / 1000).toInt()
            if (n in 1 until x.size) {
                x = x.copyOf(n)
                val f = min(n / 3, RATE * 40 / 1000)
                for (i in 0 until f) x[n - 1 - i] *= i / f.toFloat()
            }
        }
        return resample(x, RATE, rate)
    }

    /** Onde começam as amostras do WAV (procura o bloco "data"). */
    private fun dataOffset(b: ByteArray): Int {
        var i = 12
        while (i + 8 <= b.size) {
            val size = (b[i + 4].toInt() and 255) or ((b[i + 5].toInt() and 255) shl 8) or ((b[i + 6].toInt() and 255) shl 16) or ((b[i + 7].toInt() and 255) shl 24)
            if (b[i] == 'd'.code.toByte() && b[i + 1] == 'a'.code.toByte() && b[i + 2] == 't'.code.toByte() && b[i + 3] == 'a'.code.toByte()) return i + 8
            i += 8 + size + (size and 1)
        }
        return -1
    }

    /** Reamostragem linear (sons curtos; suficiente para efeitos). */
    fun resample(x: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to || x.isEmpty()) return x
        val n = (x.size.toLong() * to / from).toInt()
        val r = from.toDouble() / to
        return FloatArray(n) { i ->
            val p = i * r
            val a = p.toInt().coerceAtMost(x.size - 1)
            val b = (a + 1).coerceAtMost(x.size - 1)
            val t = (p - a).toFloat()
            x[a] * (1 - t) + x[b] * t
        }
    }

    private class FloatArrayBuilder {
        private var a = FloatArray(1 shl 16)
        private var n = 0
        fun add(v: Float) { if (n == a.size) a = a.copyOf(a.size * 2); a[n++] = v }
        fun toArray() = a.copyOf(n)
    }
}
