package com.soundless.app.vedit

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.soundless.app.engine.RadixFft
import com.soundless.app.media.HeavyWork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/** Correção por instante (tempo do arquivo, ms): deslocamento em fração do quadro + zoom fixo. */
class StabPath(val times: LongArray, val dx: FloatArray, val dy: FloatArray, val zoom: Float) {
    fun at(ms: Long): Pair<Float, Float> {
        if (times.isEmpty()) return 0f to 0f
        if (ms <= times.first()) return dx.first() to dy.first()
        if (ms >= times.last()) return dx.last() to dy.last()
        var lo = 0
        var hi = times.lastIndex
        while (hi - lo > 1) { val mid = (lo + hi) / 2; if (times[mid] <= ms) lo = mid else hi = mid }
        val k = ((ms - times[lo]).toFloat() / (times[hi] - times[lo]).coerceAtLeast(1)).coerceIn(0f, 1f)
        return (dx[lo] + (dx[hi] - dx[lo]) * k) to (dy[lo] + (dy[hi] - dy[lo]) * k)
    }

    fun toJson() = JSONObject().apply {
        put("z", zoom.toDouble())
        put("t", JSONArray().apply { times.forEach { put(it) } })
        put("x", JSONArray().apply { dx.forEach { put(it.toDouble()) } })
        put("y", JSONArray().apply { dy.forEach { put(it.toDouble()) } })
    }

    companion object {
        fun fromJson(o: JSONObject): StabPath {
            val t = o.getJSONArray("t"); val x = o.getJSONArray("x"); val y = o.getJSONArray("y")
            return StabPath(
                LongArray(t.length()) { t.getLong(it) }, FloatArray(x.length()) { x.getDouble(it).toFloat() },
                FloatArray(y.length()) { y.getDouble(it).toFloat() }, o.getDouble("z").toFloat(),
            )
        }
    }
}

/**
 * Estabilização de vídeo no aparelho:
 * 1. decodifica os quadros do trecho em sequência e reduz para 128×128 em tons de cinza;
 * 2. mede o deslocamento entre quadros vizinhos por correlação de fase (FFT 2D),
 *    com precisão de fração de pixel;
 * 3. soma os deslocamentos (caminho da câmera) e suaviza com uma janela gaussiana
 *    (maior = mais estável);
 * 4. a diferença entre o caminho suavizado e o real é a correção de cada quadro, com
 *    um zoom fixo só do tamanho necessário para esconder as bordas.
 */
object Stabilizer {
    private const val N = 128

    /** Nível 1..3 → (janela de suavização em quadros, zoom máximo). */
    private fun params(level: Int) = when (level) { 1 -> 12 to 1.06f; 2 -> 30 to 1.10f; else -> 60 to 1.16f }

    private fun cacheFile(context: Context, uri: String, start: Long, end: Long, level: Int): File {
        val key = (uri + start + "_" + end + "_" + level).hashCode().toUInt().toString(16)
        return File(File(context.cacheDir, "stab").apply { mkdirs() }, "$key.json")
    }

    fun cached(context: Context, clip: VClip): StabPath? {
        val f = cacheFile(context, clip.uri, clip.srcStartMs, clip.srcEndMs, clip.stabilize)
        return if (f.exists()) runCatching { StabPath.fromJson(JSONObject(f.readText())) }.getOrNull() else null
    }

    suspend fun analyze(context: Context, clip: VClip, onProgress: (Float) -> Unit): StabPath? =
        HeavyWork.mutex.withLock { analyzeLocked(context, clip, onProgress) }

    private suspend fun analyzeLocked(context: Context, clip: VClip, onProgress: (Float) -> Unit): StabPath? = withContext(Dispatchers.Default) {
        cached(context, clip)?.let { return@withContext it }
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, Uri.parse(clip.uri))
            val count = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: return@withContext null
            val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: clip.fileDurationMs
            if (count < 3 || durMs <= 0) return@withContext null
            val msPerFrame = durMs.toDouble() / count
            val first = (clip.srcStartMs / msPerFrame).toInt().coerceIn(0, count - 1)
            val last = (clip.srcEndMs / msPerFrame).toInt().coerceIn(first + 1, count - 1)
            val total = last - first + 1

            val shiftsX = FloatArray(total)
            val shiftsY = FloatArray(total)
            var prev: Pair<FloatArray, FloatArray>? = null
            var idx = first
            var k = 0
            val batch = 6
            while (idx <= last) {
                currentCoroutineContext().ensureActive()
                val n = minOf(batch, last - idx + 1)
                val frames = runCatching { mmr.getFramesAtIndex(idx, n) }.getOrNull()
                    ?: (0 until n).mapNotNull { j -> runCatching { mmr.getFrameAtIndex(idx + j) }.getOrNull() }
                for (bmp in frames) {
                    val spec = spectrum(gray(bmp))
                    bmp.recycle()
                    val p = prev
                    if (p != null && k < total) {
                        val (sx, sy) = phaseShift(p, spec)
                        shiftsX[k] = sx / N
                        shiftsY[k] = sy / N
                    }
                    prev = spec
                    k++
                }
                idx += n
                onProgress((k.toFloat() / total).coerceIn(0f, 1f))
            }
            // caminho acumulado e suavizado
            val (radius, maxZoom) = params(clip.stabilize)
            val px = FloatArray(total)
            val py = FloatArray(total)
            for (i in 1 until total) { px[i] = px[i - 1] + shiftsX[i]; py[i] = py[i - 1] + shiftsY[i] }
            val sx = gaussian(px, radius)
            val sy = gaussian(py, radius)
            val cx = FloatArray(total) { sx[it] - px[it] }
            val cy = FloatArray(total) { sy[it] - py[it] }
            // zoom necessário para cobrir 95% das correções, limitado pelo nível
            val need = (0 until total).map { max(kotlin.math.abs(cx[it]), kotlin.math.abs(cy[it])) }.sorted()
            val p95 = need.getOrElse((need.size * 0.95).toInt()) { 0f }
            val zoom = (1f + 2f * p95).coerceIn(1.02f, maxZoom)
            val limit = (zoom - 1f) / 2f
            for (i in 0 until total) { cx[i] = cx[i].coerceIn(-limit, limit); cy[i] = cy[i].coerceIn(-limit, limit) }
            val times = LongArray(total) { ((first + it) * msPerFrame).toLong() }
            val path = StabPath(times, cx, cy, zoom)
            runCatching { cacheFile(context, clip.uri, clip.srcStartMs, clip.srcEndMs, clip.stabilize).writeText(path.toJson().toString()) }
            path
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun gray(bmp: Bitmap): FloatArray {
        val small = Bitmap.createScaledBitmap(bmp, N, N, true)
        val px = IntArray(N * N)
        small.getPixels(px, 0, N, 0, 0, N, N)
        if (small !== bmp) small.recycle()
        // janela de Hann 2D: evita que as bordas dominem a correlação
        val out = FloatArray(N * N)
        var mean = 0f
        for (i in px.indices) {
            val p = px[i]
            out[i] = 0.299f * ((p shr 16) and 0xFF) + 0.587f * ((p shr 8) and 0xFF) + 0.114f * (p and 0xFF)
            mean += out[i]
        }
        mean /= out.size
        for (y in 0 until N) {
            val wy = 0.5f - 0.5f * kotlin.math.cos(2.0 * Math.PI * y / (N - 1)).toFloat()
            for (x in 0 until N) {
                val wx = 0.5f - 0.5f * kotlin.math.cos(2.0 * Math.PI * x / (N - 1)).toFloat()
                out[y * N + x] = (out[y * N + x] - mean) * wx * wy
            }
        }
        return out
    }

    /** FFT 2D (linhas e depois colunas). */
    private fun spectrum(img: FloatArray): Pair<FloatArray, FloatArray> {
        val re = img.copyOf()
        val im = FloatArray(N * N)
        fft2d(re, im, inverse = false)
        return re to im
    }

    private fun fft2d(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val r = FloatArray(N)
        val i = FloatArray(N)
        for (y in 0 until N) {
            for (x in 0 until N) { r[x] = re[y * N + x]; i[x] = im[y * N + x] }
            RadixFft.transform(r, i, inverse)
            for (x in 0 until N) { re[y * N + x] = r[x]; im[y * N + x] = i[x] }
        }
        for (x in 0 until N) {
            for (y in 0 until N) { r[y] = re[y * N + x]; i[y] = im[y * N + x] }
            RadixFft.transform(r, i, inverse)
            for (y in 0 until N) { re[y * N + x] = r[y]; im[y * N + x] = i[y] }
        }
    }

    /** Deslocamento (em pixels de 128) do quadro b em relação ao a. */
    private fun phaseShift(a: Pair<FloatArray, FloatArray>, b: Pair<FloatArray, FloatArray>): Pair<Float, Float> {
        val re = FloatArray(N * N)
        val im = FloatArray(N * N)
        for (k in 0 until N * N) {
            // A · conj(B), normalizado
            val ar = a.first[k]; val ai = a.second[k]; val br = b.first[k]; val bi = b.second[k]
            val pr = ar * br + ai * bi
            val pi = ai * br - ar * bi
            val mag = sqrt(pr * pr + pi * pi) + 1e-9f
            re[k] = pr / mag; im[k] = pi / mag
        }
        fft2d(re, im, inverse = true)
        var best = 0
        for (k in 1 until N * N) if (re[k] > re[best]) best = k
        val bx = best % N
        val by = best / N
        // refinamento sub-pixel (parábola)
        fun v(x: Int, y: Int) = re[((y + N) % N) * N + ((x + N) % N)]
        val c = v(bx, by)
        val dxs = (v(bx - 1, by) - v(bx + 1, by)) / (2f * (v(bx - 1, by) - 2f * c + v(bx + 1, by)) + 1e-9f)
        val dys = (v(bx, by - 1) - v(bx, by + 1)) / (2f * (v(bx, by - 1) - 2f * c + v(bx, by + 1)) + 1e-9f)
        var sx = bx + dxs.coerceIn(-0.5f, 0.5f)
        var sy = by + dys.coerceIn(-0.5f, 0.5f)
        if (sx > N / 2) sx -= N
        if (sy > N / 2) sy -= N
        // pico em +s quer dizer que a imagem andou −s
        return -sx to -sy
    }

    private fun gaussian(v: FloatArray, radius: Int): FloatArray {
        val sigma = radius / 2.5f
        val w = FloatArray(radius * 2 + 1) { exp(-((it - radius) * (it - radius)) / (2f * sigma * sigma)) }
        return FloatArray(v.size) { i ->
            var acc = 0f
            var ws = 0f
            for (k in -radius..radius) {
                val j = (i + k).coerceIn(0, v.lastIndex)
                acc += v[j] * w[k + radius]
                ws += w[k + radius]
            }
            acc / ws
        }
    }
}
