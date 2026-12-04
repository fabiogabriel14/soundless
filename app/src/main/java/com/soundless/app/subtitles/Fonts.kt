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
        Builtin(FontEntry("archivo_black", "Archivo Black", "Impacto"), "fonts/ArchivoBlack-Regular.ttf", null, null),
        Builtin(FontEntry("rubik_black", "Rubik Black", "Impacto"), "fonts/Rubik.ttf", null, 900),
        Builtin(FontEntry("league_spartan", "League Spartan", "Impacto"), "fonts/LeagueSpartan.ttf", null, 900),
        Builtin(FontEntry("kanit_black", "Kanit Black", "Impacto"), "fonts/Kanit-Black.ttf", null, null),
        Builtin(FontEntry("passion_one", "Passion One", "Impacto"), "fonts/PassionOne-Black.ttf", null, null),
        Builtin(FontEntry("paytone", "Paytone One", "Impacto"), "fonts/PaytoneOne-Regular.ttf", null, null),
        Builtin(FontEntry("titan_one", "Titan One", "Impacto"), "fonts/TitanOne-Regular.ttf", null, null),
        Builtin(FontEntry("bowlby", "Bowlby One", "Impacto"), "fonts/BowlbyOne-Regular.ttf", null, null),
        Builtin(FontEntry("dela_gothic", "Dela Gothic One", "Impacto"), "fonts/DelaGothicOne-Regular.ttf", null, null),
        Builtin(FontEntry("ultra", "Ultra", "Impacto"), "fonts/Ultra-Regular.ttf", null, null),
        Builtin(FontEntry("climate", "Climate Crisis", "Impacto"), "fonts/ClimateCrisis.ttf", null, null),
        Builtin(FontEntry("anybody", "Anybody", "Impacto"), "fonts/Anybody.ttf", null, 900),
        Builtin(FontEntry("oi", "Oi", "Impacto"), "fonts/Oi-Regular.ttf", null, null),
        Builtin(FontEntry("bowlby_sc", "Bowlby One SC", "Impacto"), "fonts/BowlbyOneSC-Regular.ttf", null, null),
        Builtin(FontEntry("anton", "Anton", "Condensada"), "fonts/Anton-Regular.ttf", null, null),
        Builtin(FontEntry("bebas", "Bebas Neue", "Condensada"), "fonts/BebasNeue-Regular.ttf", null, null),
        Builtin(FontEntry("oswald", "Oswald", "Condensada"), "fonts/Oswald.ttf", null, 700),
        Builtin(FontEntry("barlow_cond", "Barlow Condensed", "Condensada"), "fonts/BarlowCondensed-Black.ttf", null, null),
        Builtin(FontEntry("big_shoulders", "Big Shoulders", "Condensada"), "fonts/BigShouldersDisplay.ttf", null, 800),
        Builtin(FontEntry("fjalla", "Fjalla One", "Condensada"), "fonts/FjallaOne-Regular.ttf", null, null),
        Builtin(FontEntry("teko", "Teko", "Condensada"), "fonts/Teko.ttf", null, 600),
        Builtin(FontEntry("six_caps", "Six Caps", "Condensada"), "fonts/SixCaps.ttf", null, null),
        Builtin(FontEntry("archivo_narrow", "Archivo Narrow", "Condensada"), "fonts/ArchivoNarrow.ttf", null, 700),
        Builtin(FontEntry("staatliches", "Staatliches", "Condensada"), "fonts/Staatliches-Regular.ttf", null, null),
        Builtin(FontEntry("tiktok_sans", "TikTok Sans", "Limpa"), "fonts/TikTokSans.ttf", null, 800),
        Builtin(FontEntry("tiktok_sans_medium", "TikTok Sans Medium", "Limpa"), "fonts/TikTokSans.ttf", null, 500),
        Builtin(FontEntry("poppins_bold", "Poppins Bold", "Limpa"), "fonts/Poppins-Bold.ttf", null, null),
        Builtin(FontEntry("inter", "Inter", "Limpa"), "fonts/Inter.ttf", null, 700),
        Builtin(FontEntry("inter_regular", "Inter Regular", "Limpa"), "fonts/Inter.ttf", null, 400),
        Builtin(FontEntry("outfit", "Outfit", "Limpa"), "fonts/Outfit.ttf", null, 800),
        Builtin(FontEntry("sora", "Sora", "Limpa"), "fonts/Sora.ttf", null, 800),
        Builtin(FontEntry("jakarta", "Plus Jakarta Sans", "Limpa"), "fonts/PlusJakartaSans.ttf", null, 800),
        Builtin(FontEntry("dm_sans", "DM Sans", "Limpa"), "fonts/DMSans.ttf", null, 700),
        Builtin(FontEntry("raleway", "Raleway", "Limpa"), "fonts/Raleway.ttf", null, 800),
        Builtin(FontEntry("bricolage", "Bricolage Grotesque", "Limpa"), "fonts/BricolageGrotesque.ttf", null, 800),
        Builtin(FontEntry("familjen", "Familjen Grotesk", "Limpa"), "fonts/FamiljenGrotesk.ttf", null, 700),
        Builtin(FontEntry("hanken", "Hanken Grotesk", "Limpa"), "fonts/HankenGrotesk.ttf", null, 800),
        Builtin(FontEntry("manrope", "Manrope", "Limpa"), "fonts/Manrope.ttf", null, 800),
        Builtin(FontEntry("work_sans", "Work Sans", "Limpa"), "fonts/WorkSans.ttf", null, 800),
        Builtin(FontEntry("lexend", "Lexend", "Limpa"), "fonts/Lexend.ttf", null, 700),
        Builtin(FontEntry("figtree", "Figtree", "Limpa"), "fonts/Figtree.ttf", null, 800),
        Builtin(FontEntry("onest", "Onest", "Limpa"), "fonts/Onest.ttf", null, 800),
        Builtin(FontEntry("geologica", "Geologica", "Limpa"), "fonts/Geologica.ttf", null, 800),
        Builtin(FontEntry("red_hat", "Red Hat Display", "Limpa"), "fonts/RedHatDisplay.ttf", null, 900),
        Builtin(FontEntry("urbanist", "Urbanist", "Limpa"), "fonts/Urbanist.ttf", null, 800),
        Builtin(FontEntry("epilogue", "Epilogue", "Limpa"), "fonts/Epilogue.ttf", null, 800),
        Builtin(FontEntry("chivo", "Chivo", "Limpa"), "fonts/Chivo.ttf", null, 900),
        Builtin(FontEntry("rubik", "Rubik", "Arredondada"), "fonts/Rubik.ttf", null, 600),
        Builtin(FontEntry("fredoka", "Fredoka", "Arredondada"), "fonts/Fredoka.ttf", null, 600),
        Builtin(FontEntry("baloo", "Baloo 2", "Arredondada"), "fonts/Baloo2.ttf", null, 800),
        Builtin(FontEntry("nunito", "Nunito Black", "Arredondada"), "fonts/Nunito.ttf", null, 900),
        Builtin(FontEntry("comfortaa", "Comfortaa", "Arredondada"), "fonts/Comfortaa.ttf", null, 700),
        Builtin(FontEntry("righteous", "Righteous", "Arredondada"), "fonts/Righteous-Regular.ttf", null, null),
        Builtin(FontEntry("dm_serif", "DM Serif Display", "Serifada"), "fonts/DMSerifDisplay-Regular.ttf", null, null),
        Builtin(FontEntry("garamond", "EB Garamond", "Serifada"), "fonts/EBGaramond.ttf", null, 500),
        Builtin(FontEntry("playfair", "Playfair Display", "Serifada"), "fonts/PlayfairDisplay.ttf", null, 800),
        Builtin(FontEntry("abril", "Abril Fatface", "Serifada"), "fonts/AbrilFatface-Regular.ttf", null, null),
        Builtin(FontEntry("alfa_slab", "Alfa Slab One", "Serifada"), "fonts/AlfaSlabOne-Regular.ttf", null, null),
        Builtin(FontEntry("yeseva", "Yeseva One", "Serifada"), "fonts/YesevaOne-Regular.ttf", null, null),
        Builtin(FontEntry("cinzel", "Cinzel", "Serifada"), "fonts/Cinzel.ttf", null, 700),
        Builtin(FontEntry("instrument", "Instrument Serif", "Serifada"), "fonts/InstrumentSerif-Regular.ttf", null, null),
        Builtin(FontEntry("fraunces", "Fraunces", "Serifada"), "fonts/Fraunces.ttf", null, 800),
        Builtin(FontEntry("gloock", "Gloock", "Serifada"), "fonts/Gloock-Regular.ttf", null, null),
        Builtin(FontEntry("young_serif", "Young Serif", "Serifada"), "fonts/YoungSerif-Regular.ttf", null, null),
        Builtin(FontEntry("playfair_italic", "Playfair Itálico", "Itálica"), "fonts/PlayfairDisplay-Italic.ttf", null, 700),
        Builtin(FontEntry("instrument_italic", "Instrument Itálico", "Itálica"), "fonts/InstrumentSerif-Italic.ttf", null, null),
        Builtin(FontEntry("dm_serif_italic", "DM Serif Itálico", "Itálica"), "fonts/DMSerifDisplay-Italic.ttf", null, null),
        Builtin(FontEntry("garamond_italic", "Garamond Itálico", "Itálica"), "fonts/EBGaramond-Italic.ttf", null, 600),
        Builtin(FontEntry("fraunces_italic", "Fraunces Itálico", "Itálica"), "fonts/Fraunces-Italic.ttf", null, 700),
        Builtin(FontEntry("montserrat_italic", "Montserrat Itálico", "Itálica"), "fonts/Montserrat-Italic.ttf", null, 800),
        Builtin(FontEntry("inter_italic", "Inter Itálico", "Itálica"), "fonts/Inter-Italic.ttf", null, 700),
        Builtin(FontEntry("marker", "Permanent Marker", "Manuscrita"), "fonts/PermanentMarker-Regular.ttf", null, null),
        Builtin(FontEntry("caveat", "Caveat", "Manuscrita"), "fonts/Caveat.ttf", null, 700),
        Builtin(FontEntry("dancing", "Dancing Script", "Manuscrita"), "fonts/DancingScript.ttf", null, 700),
        Builtin(FontEntry("pacifico", "Pacifico", "Manuscrita"), "fonts/Pacifico-Regular.ttf", null, null),
        Builtin(FontEntry("lobster", "Lobster", "Manuscrita"), "fonts/Lobster-Regular.ttf", null, null),
        Builtin(FontEntry("sacramento", "Sacramento", "Manuscrita"), "fonts/Sacramento-Regular.ttf", null, null),
        Builtin(FontEntry("marck", "Marck Script", "Manuscrita"), "fonts/MarckScript-Regular.ttf", null, null),
        Builtin(FontEntry("shadows", "Shadows Into Light", "Manuscrita"), "fonts/ShadowsIntoLight.ttf", null, null),
        Builtin(FontEntry("patrick", "Patrick Hand", "Manuscrita"), "fonts/PatrickHand-Regular.ttf", null, null),
        Builtin(FontEntry("gochi", "Gochi Hand", "Manuscrita"), "fonts/GochiHand-Regular.ttf", null, null),
        Builtin(FontEntry("kalam", "Kalam", "Manuscrita"), "fonts/Kalam-Bold.ttf", null, null),
        Builtin(FontEntry("indie", "Indie Flower", "Manuscrita"), "fonts/IndieFlower-Regular.ttf", null, null),
        Builtin(FontEntry("great_vibes", "Great Vibes", "Manuscrita"), "fonts/GreatVibes-Regular.ttf", null, null),
        Builtin(FontEntry("allura", "Allura", "Manuscrita"), "fonts/Allura-Regular.ttf", null, null),
        Builtin(FontEntry("parisienne", "Parisienne", "Manuscrita"), "fonts/Parisienne-Regular.ttf", null, null),
        Builtin(FontEntry("kaushan", "Kaushan Script", "Manuscrita"), "fonts/KaushanScript-Regular.ttf", null, null),
        Builtin(FontEntry("mr_dafoe", "Mr Dafoe", "Manuscrita"), "fonts/MrDafoe-Regular.ttf", null, null),
        Builtin(FontEntry("rock_salt", "Rock Salt", "Manuscrita"), "fonts/RockSalt-Regular.ttf", null, null),
        Builtin(FontEntry("homemade", "Homemade Apple", "Manuscrita"), "fonts/HomemadeApple-Regular.ttf", null, null),
        Builtin(FontEntry("satisfy", "Satisfy", "Manuscrita"), "fonts/Satisfy-Regular.ttf", null, null),
        Builtin(FontEntry("yellowtail", "Yellowtail", "Manuscrita"), "fonts/Yellowtail-Regular.ttf", null, null),
        Builtin(FontEntry("lilita", "Lilita One", "Divertida"), "fonts/LilitaOne-Regular.ttf", null, null),
        Builtin(FontEntry("bangers", "Bangers", "Divertida"), "fonts/Bangers-Regular.ttf", null, null),
        Builtin(FontEntry("luckiest", "Luckiest Guy", "Divertida"), "fonts/LuckiestGuy-Regular.ttf", null, null),
        Builtin(FontEntry("bagel", "Bagel Fat One", "Divertida"), "fonts/BagelFatOne-Regular.ttf", null, null),
        Builtin(FontEntry("knewave", "Knewave", "Divertida"), "fonts/Knewave-Regular.ttf", null, null),
        Builtin(FontEntry("shrikhand", "Shrikhand", "Divertida"), "fonts/Shrikhand-Regular.ttf", null, null),
        Builtin(FontEntry("coiny", "Coiny", "Divertida"), "fonts/Coiny-Regular.ttf", null, null),
        Builtin(FontEntry("creepster", "Creepster", "Divertida"), "fonts/Creepster-Regular.ttf", null, null),
        Builtin(FontEntry("rubik_glitch", "Rubik Glitch", "Divertida"), "fonts/RubikGlitch-Regular.ttf", null, null),
        Builtin(FontEntry("rubik_paint", "Rubik Wet Paint", "Divertida"), "fonts/RubikWetPaint-Regular.ttf", null, null),
        Builtin(FontEntry("rubik_bubbles", "Rubik Bubbles", "Divertida"), "fonts/RubikBubbles-Regular.ttf", null, null),
        Builtin(FontEntry("shojumaru", "Shojumaru", "Divertida"), "fonts/Shojumaru-Regular.ttf", null, null),
        Builtin(FontEntry("chewy", "Chewy", "Divertida"), "fonts/Chewy-Regular.ttf", null, null),
        Builtin(FontEntry("leckerli", "Leckerli One", "Divertida"), "fonts/LeckerliOne-Regular.ttf", null, null),
        Builtin(FontEntry("frijole", "Frijole", "Divertida"), "fonts/Frijole-Regular.ttf", null, null),
        Builtin(FontEntry("rampart", "Rampart One", "Divertida"), "fonts/RampartOne-Regular.ttf", null, null),
        Builtin(FontEntry("gajraj", "Gajraj One", "Divertida"), "fonts/GajrajOne-Regular.ttf", null, null),
        Builtin(FontEntry("syne", "Syne", "Futurista"), "fonts/Syne.ttf", null, 800),
        Builtin(FontEntry("unbounded", "Unbounded", "Futurista"), "fonts/Unbounded.ttf", null, 800),
        Builtin(FontEntry("orbitron", "Orbitron", "Futurista"), "fonts/Orbitron.ttf", null, 800),
        Builtin(FontEntry("audiowide", "Audiowide", "Futurista"), "fonts/Audiowide-Regular.ttf", null, null),
        Builtin(FontEntry("russo", "Russo One", "Futurista"), "fonts/RussoOne-Regular.ttf", null, null),
        Builtin(FontEntry("chakra", "Chakra Petch", "Futurista"), "fonts/ChakraPetch-Bold.ttf", null, null),
        Builtin(FontEntry("black_ops", "Black Ops One", "Futurista"), "fonts/BlackOpsOne-Regular.ttf", null, null),
        Builtin(FontEntry("saira", "Saira", "Futurista"), "fonts/Saira.ttf", null, 800),
        Builtin(FontEntry("exo2", "Exo 2", "Futurista"), "fonts/Exo2.ttf", null, 800),
        Builtin(FontEntry("bungee", "Bungee", "Retrô"), "fonts/Bungee-Regular.ttf", null, null),
        Builtin(FontEntry("monoton", "Monoton", "Retrô"), "fonts/Monoton-Regular.ttf", null, null),
        Builtin(FontEntry("rubik_mono", "Rubik Mono One", "Retrô"), "fonts/RubikMonoOne-Regular.ttf", null, null),
        Builtin(FontEntry("press_start", "Press Start 2P", "Retrô"), "fonts/PressStart2P-Regular.ttf", null, null),
        Builtin(FontEntry("vt323", "VT323", "Retrô"), "fonts/VT323-Regular.ttf", null, null),
        Builtin(FontEntry("silkscreen", "Silkscreen", "Retrô"), "fonts/Silkscreen-Bold.ttf", null, null),
        Builtin(FontEntry("bungee_shade", "Bungee Shade", "Retrô"), "fonts/BungeeShade-Regular.ttf", null, null),
        Builtin(FontEntry("bungee_inline", "Bungee Inline", "Retrô"), "fonts/BungeeInline-Regular.ttf", null, null),
        Builtin(FontEntry("graduate", "Graduate", "Retrô"), "fonts/Graduate-Regular.ttf", null, null),
        Builtin(FontEntry("fascinate", "Fascinate", "Retrô"), "fonts/Fascinate-Regular.ttf", null, null),
        Builtin(FontEntry("sonsie", "Sonsie One", "Retrô"), "fonts/SonsieOne-Regular.ttf", null, null),
        Builtin(FontEntry("maloca", "Maloca", "Retrô"), "fonts/Maloca-Regular.ttf", null, null),
        Builtin(FontEntry("rye", "Rye", "Retrô"), "fonts/Rye-Regular.ttf", null, null),
        Builtin(FontEntry("sancreek", "Sancreek", "Retrô"), "fonts/Sancreek-Regular.ttf", null, null),
        Builtin(FontEntry("space_grotesk", "Space Grotesk", "Técnica"), "fonts/SpaceGrotesk.ttf", null, 700),
        Builtin(FontEntry("plex_sans", "IBM Plex Sans", "Técnica"), null, R.font.plex_sans_semibold, null),
        Builtin(FontEntry("plex_mono", "IBM Plex Mono", "Técnica"), null, R.font.plex_mono_medium, null),
    )

    private val dir = File(context.filesDir, "fonts").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("fonts", Context.MODE_PRIVATE)
    private val cache = ConcurrentHashMap<String, Typeface>()
    private val _user = MutableStateFlow(loadUser())
    val user: StateFlow<List<FontEntry>> = _user.asStateFlow()

    val builtIn: List<FontEntry> get() = builtins.map { it.entry }

    /** Categorias na ordem de exibição. */
    val categories: List<String> get() = (builtIn.map { it.category } + if (_user.value.isNotEmpty()) listOf("Suas fontes") else emptyList()).distinct()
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
