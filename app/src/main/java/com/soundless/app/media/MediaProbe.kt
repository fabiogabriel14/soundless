package com.soundless.app.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.soundless.app.core.MediaInfo
import kotlin.math.max

object MediaProbe {
    /** Lê nome, duração e faixas. Lança [IllegalArgumentException] com mensagem amigável. */
    fun probe(context: Context, uri: Uri): MediaInfo {
        var name = "arquivo"
        var size = 0L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    name = it.getString(0) ?: name
                    if (!it.isNull(1)) size = it.getLong(1)
                }
            }
        }
        val ex = MediaExtractor()
        try {
            try {
                ex.setDataSource(context, uri, null)
            } catch (e: Exception) {
                throw IllegalArgumentException("Não consegui ler este arquivo. Ele pode estar corrompido ou num formato não suportado.")
            }
            var hasVideo = false
            var dur = 0L
            var sr = 0
            var ch = 0
            var w = 0
            var h = 0
            var rot = 0
            var hasAudio = false
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (f.containsKey(MediaFormat.KEY_DURATION)) dur = max(dur, f.getLong(MediaFormat.KEY_DURATION) / 1000)
                if (mime.startsWith("video/") && !hasVideo) {
                    hasVideo = true
                    if (f.containsKey(MediaFormat.KEY_WIDTH)) w = f.getInteger(MediaFormat.KEY_WIDTH)
                    if (f.containsKey(MediaFormat.KEY_HEIGHT)) h = f.getInteger(MediaFormat.KEY_HEIGHT)
                    if (f.containsKey(MediaFormat.KEY_ROTATION)) rot = f.getInteger(MediaFormat.KEY_ROTATION)
                }
                if (mime.startsWith("audio/") && !hasAudio) {
                    hasAudio = true
                    sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }
            if (!hasAudio) throw IllegalArgumentException("Este arquivo não tem faixa de áudio.")
            // KEY_DURATION ausente nos formatos de faixa (ex.: MP4 com header corrompido):
            // MMR lê a duração do container, que é mais confiável em arquivos fora do padrão.
            if (dur == 0L || (rot == 0 && hasVideo)) runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(context, uri)
                    if (dur == 0L)
                        dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    if (rot == 0 && hasVideo)
                        rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                } finally { r.release() }
            }
            return MediaInfo(uri, name, hasVideo, dur, sr, ch, w, h, size, rot)
        } finally {
            ex.release()
        }
    }

    /** Miniatura de vídeo para a lista de recentes (ou null). */
    fun thumbnail(context: Context, uri: Uri, maxSide: Int = 320): Bitmap? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val frame = r.getFrameAtTime(1_000_000) ?: return@runCatching null
            val scale = maxSide.toFloat() / maxOf(frame.width, frame.height)
            if (scale >= 1f) frame else Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt(), (frame.height * scale).toInt(), true)
        } finally {
            r.release()
        }
    }.getOrNull()
}
