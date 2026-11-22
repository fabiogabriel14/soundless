package com.limpasom.app.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.limpasom.app.audio.CleanSettings
import com.limpasom.app.audio.LiveSettings
import com.limpasom.app.audio.VoiceCleanerProcessor
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val progress: Float) : ExportState
    data class Done(val uri: Uri, val mime: String, val label: String) : ExportState
    data class Failed(val message: String) : ExportState
}

/** Exporta com Media3 Transformer. O vídeo é copiado sem recompressão; só o áudio é refeito. */
@UnstableApi
class Exporter(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var transformer: Transformer? = null

    fun start(
        source: MediaInfo,
        settings: CleanSettings,
        audioOnly: Boolean,
        onState: (ExportState) -> Unit,
    ) {
        val asVideo = source.hasVideo && !audioOnly
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val base = source.name.substringBeforeLast('.').take(40).ifBlank { "audio" }
        val ext = if (asVideo) "mp4" else "m4a"
        val out = File(dir, "${base}_limpo_$stamp.$ext")

        val live = LiveSettings().apply { value = settings }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(source.uri))
            .setRemoveVideo(!asVideo)
            .setEffects(Effects(VoiceCleanerProcessor.chain(live), emptyList()))
            .build()

        val t = Transformer.Builder(context)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    main.removeCallbacksAndMessages(null)
                    transformer = null
                    try {
                        val mime = if (asVideo) "video/mp4" else "audio/mp4"
                        val uri = publish(out, mime, asVideo)
                        out.delete()
                        onState(ExportState.Done(uri, mime, if (asVideo) "Filmes/LimpaSom" else "Música/LimpaSom"))
                    } catch (e: Exception) {
                        onState(ExportState.Failed("Não consegui salvar: ${e.message}"))
                    }
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    main.removeCallbacksAndMessages(null)
                    transformer = null
                    out.delete()
                    onState(ExportState.Failed(exportException.errorCodeName + ": " + (exportException.message ?: "")))
                }
            })
            .build()
        transformer = t
        onState(ExportState.Running(0f))
        t.start(item, out.absolutePath)

        val holder = ProgressHolder()
        val poll = object : Runnable {
            override fun run() {
                val tr = transformer ?: return
                if (tr.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onState(ExportState.Running(holder.progress / 100f))
                }
                main.postDelayed(this, 150)
            }
        }
        main.postDelayed(poll, 150)
    }

    fun cancel() {
        transformer?.cancel()
        transformer = null
        main.removeCallbacksAndMessages(null)
    }

    private fun publish(file: File, mime: String, video: Boolean): Uri {
        val resolver = context.contentResolver
        val collection = if (video) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/LimpaSom" else "Music/LimpaSom")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("MediaStore recusou o arquivo")
        resolver.openOutputStream(uri)!!.use { os -> file.inputStream().use { it.copyTo(os) } }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }
}
