package com.soundless.app.vedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Miniaturas da faixa principal: um quadro a cada [STEP_MS] do arquivo (máx. 120 por
 * arquivo), pequenas, guardadas em memória. A linha do tempo desenha a que estiver
 * mais perto de cada posição.
 */
class Thumbs(private val context: Context) {
    companion object {
        const val STEP_MS = 1000L
        const val H = 96
    }

    /** uri → (tempo do arquivo ms → miniatura). */
    private val _cache = MutableStateFlow<Map<String, Map<Long, Bitmap>>>(emptyMap())
    val cache: StateFlow<Map<String, Map<Long, Bitmap>>> = _cache.asStateFlow()
    private val lock = Mutex()
    private val busy = HashSet<String>()

    suspend fun ensure(uri: String, isImage: Boolean, durationMs: Long) {
        if (_cache.value.containsKey(uri)) return
        synchronized(busy) { if (!busy.add(uri)) return }
        lock.withLock {
            val map = withContext(Dispatchers.IO) { if (isImage) image(uri) else video(uri, durationMs) }
            _cache.value = _cache.value + (uri to map)
        }
    }

    private fun image(uri: String): Map<Long, Bitmap> = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1
        while (o.outHeight / s > H * 2) s *= 2
        val b = context.contentResolver.openInputStream(Uri.parse(uri))?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s })
        } ?: return@runCatching emptyMap()
        mapOf(0L to scale(b))
    }.getOrDefault(emptyMap())

    private fun video(uri: String, durationMs: Long): Map<Long, Bitmap> {
        val out = LinkedHashMap<Long, Bitmap>()
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, Uri.parse(uri))
            val step = maxOf(STEP_MS, durationMs / 120)
            var t = 0L
            while (t <= durationMs) {
                mmr.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, H * 2, H * 2)?.let { out[t] = scale(it) }
                t += step
            }
        } catch (_: Throwable) {
        } finally {
            runCatching { mmr.release() }
        }
        return out
    }

    private fun scale(b: Bitmap): Bitmap {
        val w = (b.width * H.toFloat() / b.height).toInt().coerceAtLeast(1)
        return if (b.height == H) b else Bitmap.createScaledBitmap(b, w, H, true).also { if (it !== b) b.recycle() }
    }

    /** Miniatura mais próxima do tempo [ms] do arquivo. */
    fun near(map: Map<Long, Bitmap>?, ms: Long): Bitmap? {
        if (map.isNullOrEmpty()) return null
        var best: Bitmap? = null
        var d = Long.MAX_VALUE
        for ((t, b) in map) { val dd = kotlin.math.abs(t - ms); if (dd < d) { d = dd; best = b } }
        return best
    }
}
