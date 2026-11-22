package com.soundless.app.subtitles

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.res.ResourcesCompat
import com.soundless.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Uma fonte disponível para legendas. */
data class FontEntry(val id: String, val name: String, val category: String, val user: Boolean = false)

/**
 * Registro de fontes: as que vêm com o app (todas SIL OFL / Apache) e as que o
 * usuário enviar (.ttf/.otf), copiadas para o armazenamento privado do app.
 */
class FontRegistry(private val context: Context) {
    private data class Builtin(val entry: FontEntry, val asset: String?, val res: Int?, val weight: Int?)

    private val builtins = listOf(
        Builtin(FontEntry("montserrat_black", "Montserrat Black", "Impacto"), "fonts/Montserrat.ttf", null, 900),
        Builtin(FontEntry("montserrat_bold", "Montserrat Bold", "Impacto"), "fonts/Montserrat.ttf", null, 700),
        Builtin(FontEntry("poppins_black", "Poppins Black", "Impacto"), "fonts/Poppins-Black.ttf", null, null),
        Builtin(FontEntry("poppins_bold", "Poppins Bold", "Limpa"), "fonts/Poppins-Bold.ttf", null, null),
        Builtin(FontEntry("anton", "Anton", "Condensada"), "fonts/Anton-Regular.ttf", null, null),
        Builtin(FontEntry("bebas", "Bebas Neue", "Condensada"), "fonts/BebasNeue-Regular.ttf", null, null),
        Builtin(FontEntry("oswald", "Oswald", "Condensada"), "fonts/Oswald.ttf", null, 700),
        Builtin(FontEntry("archivo_black", "Archivo Black", "Impacto"), "fonts/ArchivoBlack-Regular.ttf", null, null),
        Builtin(FontEntry("tiktok_sans", "TikTok Sans", "Limpa"), "fonts/TikTokSans.ttf", null, 800),
        Builtin(FontEntry("tiktok_sans_medium", "TikTok Sans Medium", "Limpa"), "fonts/TikTokSans.ttf", null, 500),
        Builtin(FontEntry("inter", "Inter", "Limpa"), "fonts/Inter.ttf", null, 700),
        Builtin(FontEntry("inter_regular", "Inter Regular", "Limpa"), "fonts/Inter.ttf", null, 400),
        Builtin(FontEntry("plex_sans", "IBM Plex Sans", "Limpa"), null, R.font.plex_sans_semibold, null),
        Builtin(FontEntry("plex_mono", "IBM Plex Mono", "Técnica"), null, R.font.plex_mono_medium, null),
        Builtin(FontEntry("dm_serif", "DM Serif Display", "Serifada"), "fonts/DMSerifDisplay-Regular.ttf", null, null),
        Builtin(FontEntry("garamond", "EB Garamond", "Serifada"), "fonts/EBGaramond.ttf", null, 500),
        Builtin(FontEntry("lilita", "Lilita One", "Divertida"), "fonts/LilitaOne-Regular.ttf", null, null),
        Builtin(FontEntry("bangers", "Bangers", "Divertida"), "fonts/Bangers-Regular.ttf", null, null),
        Builtin(FontEntry("marker", "Permanent Marker", "Manuscrita"), "fonts/PermanentMarker-Regular.ttf", null, null),
    )

    private val dir = File(context.filesDir, "fonts").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("fonts", Context.MODE_PRIVATE)
    private val cache = ConcurrentHashMap<String, Typeface>()
    private val _user = MutableStateFlow(loadUser())
    val user: StateFlow<List<FontEntry>> = _user.asStateFlow()

    val builtIn: List<FontEntry> get() = builtins.map { it.entry }
    val all: List<FontEntry> get() = builtIn + _user.value

    fun name(id: String): String = all.firstOrNull { it.id == id }?.name ?: "Padrão"

    /** Typeface pronto (com cache). Fontes ausentes caem para a padrão em negrito. */
    fun typeface(id: String): Typeface = cache.getOrPut(id) { load(id) ?: Typeface.DEFAULT_BOLD }

    private fun load(id: String): Typeface? = runCatching {
        builtins.firstOrNull { it.entry.id == id }?.let { b ->
            return@runCatching when {
                b.res != null -> ResourcesCompat.getFont(context, b.res)
                b.weight != null -> Typeface.Builder(context.assets, b.asset!!).setFontVariationSettings("'wght' ${b.weight}").build()
                else -> Typeface.createFromAsset(context.assets, b.asset!!)
            }
        }
        val f = File(dir, "$id.font")
        if (f.exists()) Typeface.Builder(f).build() else null
    }.getOrNull()

    /** Importa uma fonte do usuário. Retorna a entrada ou lança erro com mensagem amigável. */
    fun import(uri: Uri): FontEntry {
        var display = "Minha fonte"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) display = it.getString(0) ?: display
        }
        val ext = display.substringAfterLast('.', "").lowercase()
        require(ext in setOf("ttf", "otf", "")) { "Envie um arquivo .ttf ou .otf." }
        val id = "user_" + UUID.randomUUID().toString().take(8)
        val f = File(dir, "$id.font")
        context.contentResolver.openInputStream(uri)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        val tf = runCatching { Typeface.Builder(f).build() }.getOrNull()
        if (tf == null || f.length() < 1000) {
            f.delete()
            throw IllegalArgumentException("Esse arquivo não é uma fonte válida.")
        }
        cache[id] = tf
        val entry = FontEntry(id, display.substringBeforeLast('.').take(40), "Suas fontes", user = true)
        persist(_user.value + entry)
        return entry
    }

    fun delete(id: String) {
        File(dir, "$id.font").delete()
        cache.remove(id)
        persist(_user.value.filterNot { it.id == id })
    }

    private fun persist(list: List<FontEntry>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name)) }
        prefs.edit().putString("user", arr.toString()).apply()
        _user.value = list
    }

    private fun loadUser(): List<FontEntry> = runCatching {
        val arr = JSONArray(prefs.getString("user", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            FontEntry(o.getString("id"), o.getString("name"), "Suas fontes", user = true)
        }.filter { File(dir, "${it.id}.font").exists() }
    }.getOrDefault(emptyList())
}
