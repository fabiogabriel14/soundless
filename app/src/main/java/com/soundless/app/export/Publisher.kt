package com.soundless.app.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File

/** Uma saída já salva na galeria / pasta de música. */
data class SavedOutput(val uri: Uri, val name: String, val mime: String, val folder: String)

/** Copia arquivos prontos para o MediaStore (sem pedir permissão de armazenamento). */
object Publisher {
    const val VIDEO_DIR = "Movies/Soundless"
    const val AUDIO_DIR = "Music/Soundless"

    fun publish(context: Context, file: File, mime: String): SavedOutput {
        val video = mime.startsWith("video/")
        val resolver = context.contentResolver
        val collection = if (video) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val dir = if (video) VIDEO_DIR else AUDIO_DIR
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("O sistema recusou salvar o arquivo")
        try {
            resolver.openOutputStream(uri)!!.use { os -> file.inputStream().use { it.copyTo(os, 1 shl 16) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return SavedOutput(uri, file.name, mime, if (video) "Filmes/Soundless" else "Música/Soundless")
    }

    /** Arquivos de texto (legendas) vão para Downloads/Soundless. */
    fun publishDownload(context: Context, file: File, mime: String): SavedOutput {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Soundless")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: error("O sistema recusou salvar a legenda")
        resolver.openOutputStream(uri)!!.use { os -> file.inputStream().use { it.copyTo(os) } }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return SavedOutput(uri, file.name, mime, "Downloads/Soundless")
    }

    fun workDir(context: Context): File = File(context.cacheDir, "exports").apply { mkdirs() }
}
