package com.soundless.app.subtitles

import android.content.Context
import com.soundless.app.core.SubtitleStyle
import org.json.JSONArray
import org.json.JSONObject

/** Um estilo salvo pelo usuário. */
data class MyStyle(val id: String, val name: String, val style: SubtitleStyle)

/** "Meus estilos": estilos completos (fonte, cores, efeitos, som) para reaplicar em outros vídeos. */
class MyStyleStore(context: Context) {
    private val prefs = context.getSharedPreferences("my_styles", Context.MODE_PRIVATE)

    fun all(): List<MyStyle> = runCatching {
        val arr = JSONArray(prefs.getString("list", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            MyStyle(o.getString("id"), o.getString("name"), SubtitleStore.styleFrom(o.getJSONObject("style")))
        }
    }.getOrDefault(emptyList())

    private fun write(list: List<MyStyle>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("style", SubtitleStore.styleJson(it.style))) }
        prefs.edit().putString("list", arr.toString()).apply()
    }

    fun add(name: String, style: SubtitleStyle) = write(listOf(MyStyle(System.currentTimeMillis().toString(36), name, style)) + all())
    fun rename(id: String, name: String) = write(all().map { if (it.id == id && name.isNotBlank()) it.copy(name = name) else it })
    fun delete(id: String) = write(all().filterNot { it.id == id })
}
