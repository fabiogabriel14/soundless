package com.soundless.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.soundless.app.media.MediaProbe
import java.io.File
import java.security.MessageDigest

/** Cópias locais de arquivos cuja permissão de acesso não dura (alguns seletores de galeria). */
object Imports {
    fun dir(context: Context) = File(context.filesDir, "imports").apply { mkdirs() }

    /** Copia [uri] para o app e devolve o endereço local. Reaproveita a cópia se já existir. */
    fun copy(context: Context, uri: Uri, onProgress: (Float) -> Unit): Uri {
        var name = "arquivo"
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(0) ?: name
                if (!it.isNull(1)) size = it.getLong(1)
            }
        }
        // extensões que são MP4/MOV por dentro mas que o Android não reconhece pelo nome
        val ext = name.substringAfterLast('.', "mp4").lowercase().take(5).let { e ->
            when (e) { "lrf", "insv", "insp", "lrv", "thm", "glv" -> "mp4"; "mts", "m2ts", "m2t", "tod", "mod" -> "ts"; else -> e }
        }
        val key = MessageDigest.getInstance("SHA-1").digest("$name|$size".toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
        // mantém um nome legível no arquivo (vira o nome do projeto)
        val friendly = MediaProbe.friendlyName(name).substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} _-]"), "-")
        val out = File(dir(context), "$friendly~$key.$ext")
        if (out.exists() && (size <= 0 || out.length() == size)) return Uri.fromFile(out)
        val part = File(out.parentFile, out.name + ".part")
        val free = context.filesDir.usableSpace
        if (size > 0 && free < size + 200L * 1024 * 1024) error("Pouco espaço livre para preparar o arquivo.")
        context.contentResolver.openInputStream(uri)!!.use { input ->
            part.outputStream().use { output ->
                val buf = ByteArray(1 shl 20)
                var done = 0L
                var last = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    done += n
                    if (size > 0 && done - last > 4 shl 20) { last = done; onProgress((done.toFloat() / size).coerceIn(0f, 1f)) }
                }
            }
        }
        part.renameTo(out)
        return Uri.fromFile(out)
    }

    /** Apaga a cópia local quando o projeto sai da lista. */
    fun forget(context: Context, uri: Uri) {
        if (uri.scheme != "file") return
        val f = File(uri.path ?: return)
        if (f.parentFile?.canonicalPath == dir(context).canonicalPath) f.delete()
    }
}
