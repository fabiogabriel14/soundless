package com.soundless.app.data

import android.content.Context
import android.net.Uri
import com.soundless.app.core.Montage
import org.json.JSONObject
import java.io.File

/** Montagens de vários clipes, guardadas pelo arquivo montado (o vídeo que o editor abre). */
class MontageStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("montages", Context.MODE_PRIVATE)

    fun get(uri: Uri): Montage? = prefs.getString(uri.toString(), null)?.let { s ->
        runCatching { Montage.fromJson(JSONObject(s)) }.getOrNull()
    }

    fun put(uri: Uri, m: Montage) = prefs.edit().putString(uri.toString(), m.toJson().toString()).apply()

    fun remove(uri: Uri) = prefs.edit().remove(uri.toString()).apply()

    companion object {
        fun dir(context: Context) = File(context.filesDir, "montagens").apply { mkdirs() }

        /** Arquivo montado pelo app (pode ser apagado quando for substituído). */
        fun isOwned(context: Context, uri: Uri): Boolean {
            val path = uri.path ?: return false
            return uri.scheme == "file" && File(path).parentFile?.canonicalPath == dir(context).canonicalPath
        }
    }
}
