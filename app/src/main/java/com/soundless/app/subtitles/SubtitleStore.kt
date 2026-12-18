package com.soundless.app.subtitles

import android.content.Context
import android.net.Uri
import com.soundless.app.core.SubAnimation
import com.soundless.app.core.SubTransition
import com.soundless.app.core.SubBox
import com.soundless.app.core.SubWord
import com.soundless.app.core.SubLine
import com.soundless.app.core.HookTitle
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.core.SubtitleStyle
import com.soundless.app.core.WordStyle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/** Salva as legendas de cada arquivo (texto, tempos e estilos) no armazenamento do app. */
class SubtitleStore(context: Context) {
    private val dir = File(context.filesDir, "subtitles").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("subtitle_style", Context.MODE_PRIVATE)

    private fun file(uri: Uri) = File(dir, sha1(uri.toString()) + ".json")

    fun load(uri: Uri): SubtitleDoc? = runCatching { fromJson(JSONObject(file(uri).readText())) }.getOrNull()

    fun save(uri: Uri, doc: SubtitleDoc) {
        file(uri).writeText(toJson(doc).toString())
        prefs.edit().putString("last", styleJson(doc.style).toString()).apply()
    }

    fun delete(uri: Uri) = file(uri).delete()

    /** Último estilo usado, para começar legendas novas do jeito que o usuário gosta. */
    fun lastStyle(): SubtitleStyle = runCatching { styleFrom(JSONObject(prefs.getString("last", "{}")!!)) }.getOrDefault(SubtitleStyle())

    companion object {
        fun toJson(d: SubtitleDoc) = JSONObject().apply {
            put("v", 1); put("lang", d.language); put("style", styleJson(d.style))
            put("words", JSONArray().apply {
                d.words.forEach { w ->
                    put(JSONObject().apply {
                        put("t", w.text); put("s", w.startMs); put("e", w.endMs); put("c", w.confidence.toDouble())
                        if (w.breakAfter) put("br", true)
                        if (w.joinNext) put("jn", true)
                        if (w.withPrev) put("wp", true)
                        w.posX?.let { put("px", it.toDouble()) }
                        w.posY?.let { put("py", it.toDouble()) }
                        if (w.lineBreak) put("lb", true)
                        w.align?.let { put("al", it) }
                        w.rotation?.let { put("rot", it.toDouble()) }
                        w.depth?.let { put("dep", it.toDouble()) }
                        if (w.prominence > 0f) put("pr", w.prominence.toDouble())
                        if (!w.style.isEmpty) put("st", wordStyleJson(w.style))
                        w.emoji?.let { put("em", it) }
                        w.cueIn?.let { put("ci", it.name) }
                        w.cueOut?.let { put("co", it.name) }
                        w.cueAnim?.let { put("ca", it.name) }
                    })
                }
            })
            if (d.sounds.isNotEmpty()) put("snd", JSONArray().apply {
                d.sounds.forEach { put(JSONObject().put("a", it.atMs).put("k", it.kind.name).put("d", it.durMs).put("db", it.db.toDouble()).apply { it.src?.let { s -> put("s", s); put("sm", it.srcMs) } }) }
            })
            if (d.translation.isNotEmpty()) put("tr", JSONArray().apply {
                d.translation.forEach { put(JSONObject().put("t", it.text).put("s", it.startMs).put("e", it.endMs)) }
            })
            if (d.vocalizations.isNotEmpty()) put("voc", JSONArray().apply {
                d.vocalizations.forEach { put(JSONArray().put(it.first).put(it.last)) }
            })
            if (d.sourceWords.isNotEmpty()) {
                put("src", JSONArray().apply { d.sourceWords.forEach { w -> put(JSONObject().put("t", w.text).put("s", w.startMs).put("e", w.endMs).put("c", w.confidence.toDouble())) } })
                put("srcLang", d.sourceLanguage ?: "auto")
            }
            d.audioSource?.let { put("asrc", it) }
            d.hook?.let { h ->
                put("hook", JSONObject().put("t", h.text).put("st", h.styleId).put("d", h.durationMs).put("y", h.positionY.toDouble()).put("b", h.behind)
                    .put("s", h.startMs).put("ia", h.inAnim.name).put("oa", h.outAnim.name).put("img", h.image ?: "").put("is", h.imageScale.toDouble()))
            }
        }

        fun fromJson(o: JSONObject): SubtitleDoc {
            val arr = o.getJSONArray("words")
            val words = (0 until arr.length()).map { i ->
                val w = arr.getJSONObject(i)
                SubWord(
                    w.getString("t"), w.getLong("s"), w.getLong("e"),
                    style = w.optJSONObject("st")?.let(::wordStyleFrom) ?: WordStyle(),
                    breakAfter = w.optBoolean("br", false),
                    joinNext = w.optBoolean("jn", false),
                    withPrev = w.optBoolean("wp", false),
                    confidence = w.optDouble("c", 1.0).toFloat(),
                    posX = if (w.has("px")) w.getDouble("px").toFloat() else null,
                    posY = if (w.has("py")) w.getDouble("py").toFloat() else null,
                    lineBreak = w.optBoolean("lb", false),
                    align = if (w.has("al")) w.getInt("al") else null,
                    rotation = if (w.has("rot")) w.getDouble("rot").toFloat() else null,
                    depth = if (w.has("dep")) w.getDouble("dep").toFloat() else null,
                    prominence = w.optDouble("pr", 0.0).toFloat(),
                    emoji = w.optString("em").ifBlank { null },
                    cueIn = w.optString("ci").ifBlank { null }?.let { n -> runCatching { SubTransition.valueOf(n) }.getOrNull() },
                    cueOut = w.optString("co").ifBlank { null }?.let { n -> runCatching { SubTransition.valueOf(n) }.getOrNull() },
                    cueAnim = w.optString("ca").ifBlank { null }?.let { n -> runCatching { SubAnimation.valueOf(n) }.getOrNull() },
                )
            }
            val tr = o.optJSONArray("tr")
            val translation = if (tr == null) emptyList() else (0 until tr.length()).map { i ->
                val l = tr.getJSONObject(i)
                SubLine(l.getString("t"), l.getLong("s"), l.getLong("e"))
            }
            val voc = o.optJSONArray("voc")
            val vocalizations = if (voc == null) emptyList() else (0 until voc.length()).map { i ->
                val r = voc.getJSONArray(i)
                r.getLong(0)..r.getLong(1)
            }
            val hook = o.optJSONObject("hook")?.let { h ->
                HookTitle(h.optString("t"), h.optString("st", "faixa"), h.optLong("d", 3000), h.optDouble("y", 0.2).toFloat(), h.optBoolean("b", false),
                    startMs = h.optLong("s", 0),
                    inAnim = runCatching { com.soundless.app.core.HookIn.valueOf(h.optString("ia", "Style")) }.getOrDefault(com.soundless.app.core.HookIn.Style),
                    outAnim = runCatching { com.soundless.app.core.HookOut.valueOf(h.optString("oa", "Fade")) }.getOrDefault(com.soundless.app.core.HookOut.Fade),
                    image = h.optString("img").ifBlank { null }, imageScale = h.optDouble("is", 0.4).toFloat())
            }
            val src = o.optJSONArray("src")
            val sourceWords = if (src == null) emptyList() else (0 until src.length()).map { i ->
                val w = src.getJSONObject(i)
                SubWord(w.getString("t"), w.getLong("s"), w.getLong("e"), confidence = w.optDouble("c", 1.0).toFloat())
            }
            return SubtitleDoc(
                words, styleFrom(o.optJSONObject("style") ?: JSONObject()), o.optString("lang", "auto"),
                translation, vocalizations, hook, sourceWords, o.optString("srcLang").ifBlank { null }, o.optString("asrc").ifBlank { null },
                sounds = o.optJSONArray("snd")?.let { a ->
                    (0 until a.length()).mapNotNull { i ->
                        val x = a.getJSONObject(i)
                        val k = runCatching { com.soundless.app.core.SubSfx.valueOf(x.getString("k")) }.getOrNull() ?: return@mapNotNull null
                        com.soundless.app.core.SubSound(x.getLong("a"), k, x.optInt("d", 0), x.optDouble("db", -12.0).toFloat(), x.optString("s").ifBlank { null }, x.optInt("sm", 0))
                    }
                } ?: emptyList(),
            )
        }

        private fun wordStyleJson(s: WordStyle) = JSONObject().apply {
            s.fontId?.let { put("f", it) }; s.scale?.let { put("sc", it.toDouble()) }; s.color?.let { put("col", it) }
            s.bold?.let { put("b", it) }; s.italic?.let { put("i", it) }; s.highlight?.let { put("hl", it) }
            s.anim?.let { put("an", it.name) }
            s.behind?.let { put("bh", it) }; s.dx?.let { put("dx", it.toDouble()) }; s.dy?.let { put("dy", it.toDouble()) }
            s.accent?.let { put("ac", it) }
        }

        private fun wordStyleFrom(o: JSONObject) = WordStyle(
            fontId = o.optString("f").ifBlank { null },
            scale = if (o.has("sc")) o.getDouble("sc").toFloat() else null,
            color = if (o.has("col")) o.getInt("col") else null,
            bold = if (o.has("b")) o.getBoolean("b") else null,
            italic = if (o.has("i")) o.getBoolean("i") else null,
            highlight = if (o.has("hl")) o.getInt("hl") else null,
            anim = if (o.has("an")) runCatching { SubAnimation.valueOf(o.getString("an")) }.getOrNull() else null,
            behind = if (o.has("bh")) o.getBoolean("bh") else null,
            dx = if (o.has("dx")) o.getDouble("dx").toFloat() else null,
            dy = if (o.has("dy")) o.getDouble("dy").toFloat() else null,
            accent = if (o.has("ac")) o.getBoolean("ac") else null,
        )

        fun styleJson(s: SubtitleStyle) = JSONObject().apply {
            put("font", s.fontId); put("size", s.sizePct.toDouble()); put("color", s.color); put("active", s.activeColor)
            put("stroke", s.strokePct.toDouble()); put("strokeColor", s.strokeColor); put("shadow", s.shadow)
            put("box", s.box.name); put("boxColor", s.boxColor); put("x", s.positionX.toDouble()); put("y", s.positionY.toDouble())
            put("wpl", s.maxWordsPerLine); put("lines", s.maxLines); put("caps", s.uppercase)
            put("anim", s.animation.name); put("ls", s.letterSpacing.toDouble())
            put("lower", s.lowercase); put("emph", s.emphasis); put("emphColor", s.emphasisColor)
            put("emphScale", s.emphasisScale.toDouble()); put("glow", s.glow); put("stg", s.stagger); put("alt", s.alternateColors); put("align", s.align)
            put("tin", s.transIn.name); put("tout", s.transOut.name); put("tms", s.transMs); put("vin", s.varyIn); put("vw", s.varyWords)
            s.gradientColor?.let { put("grad", it) }
            put("depth", s.depthPct.toDouble()); put("rot", s.rotation.toDouble()); put("depthColor", s.depthColor); put("o2", s.outline2Pct.toDouble()); put("o2Color", s.outline2Color)
            put("sfx", s.sfx.name); put("sfxDb", s.sfxDb.toDouble()); put("sfxEvery", s.sfxEvery); put("behind", s.behind); put("wall", s.wall3d); put("wallA", s.wallAngle)
            s.accentFont?.let { put("acF", it) }; s.accentColor?.let { put("acC", it) }; s.accentColor2?.let { put("acC2", it) }
            put("acS", s.accentScale.toDouble()); s.accentAnim?.let { put("acA", it.name) }; s.accentUpper?.let { put("acU", it) }
            put("acB", s.accentBehind); put("ovl", s.overlapPct.toDouble()); put("acH", s.accentHollow); put("acT", s.accentTilt.toDouble()); put("wsh", s.wallShadow); s.templateId?.let { put("tpl", it) }
            s.accentDeco?.let { put("deco", it) }; s.decoColor?.let { put("decoC", it) }; put("wex", s.wordExit); put("exs", s.exitStyle); put("aloop", s.accentLoop)
        }

        fun styleFrom(o: JSONObject): SubtitleStyle {
            val d = SubtitleStyle()
            return SubtitleStyle(
                fontId = o.optString("font", d.fontId),
                sizePct = o.optDouble("size", d.sizePct.toDouble()).toFloat(),
                color = o.optInt("color", d.color),
                activeColor = o.optInt("active", d.activeColor),
                strokePct = o.optDouble("stroke", d.strokePct.toDouble()).toFloat(),
                strokeColor = o.optInt("strokeColor", d.strokeColor),
                shadow = o.optBoolean("shadow", d.shadow),
                box = runCatching { SubBox.valueOf(o.optString("box")) }.getOrDefault(d.box),
                boxColor = o.optInt("boxColor", d.boxColor),
                positionX = o.optDouble("x", d.positionX.toDouble()).toFloat(),
                positionY = o.optDouble("y", d.positionY.toDouble()).toFloat(),
                maxWordsPerLine = o.optInt("wpl", d.maxWordsPerLine),
                maxLines = o.optInt("lines", d.maxLines),
                uppercase = o.optBoolean("caps", d.uppercase),
                animation = runCatching { SubAnimation.valueOf(o.optString("anim")) }.getOrDefault(d.animation),
                letterSpacing = o.optDouble("ls", d.letterSpacing.toDouble()).toFloat(),
                lowercase = o.optBoolean("lower", d.lowercase),
                emphasis = o.optBoolean("emph", d.emphasis),
                emphasisColor = o.optInt("emphColor", d.emphasisColor),
                emphasisScale = o.optDouble("emphScale", d.emphasisScale.toDouble()).toFloat(),
                glow = o.optBoolean("glow", d.glow),
                stagger = o.optBoolean("stg", d.stagger),
                alternateColors = o.optBoolean("alt", d.alternateColors),
                align = o.optInt("align", d.align),
                transIn = runCatching { SubTransition.valueOf(o.optString("tin")) }.getOrDefault(d.transIn),
                transOut = runCatching { SubTransition.valueOf(o.optString("tout")) }.getOrDefault(d.transOut),
                transMs = o.optInt("tms", d.transMs),
                varyIn = o.optBoolean("vin", d.varyIn),
                varyWords = o.optBoolean("vw", d.varyWords),
                gradientColor = if (o.has("grad")) o.getInt("grad") else null,
                depthPct = o.optDouble("depth", 0.0).toFloat(),
                rotation = o.optDouble("rot", 0.0).toFloat(),
                depthColor = o.optInt("depthColor", d.depthColor),
                outline2Pct = o.optDouble("o2", 0.0).toFloat(),
                outline2Color = o.optInt("o2Color", d.outline2Color),
                sfx = runCatching { com.soundless.app.core.SubSfx.valueOf(o.optString("sfx")) }.getOrDefault(d.sfx),
                sfxDb = o.optDouble("sfxDb", d.sfxDb.toDouble()).toFloat(),
                sfxEvery = o.optBoolean("sfxEvery", false),
                behind = o.optBoolean("behind", false),
                wall3d = o.optBoolean("wall", false),
                wallAngle = o.optDouble("wallA", -24.0).toFloat(),
                accentFont = o.optString("acF").ifBlank { null },
                accentColor = if (o.has("acC")) o.getInt("acC") else null,
                accentColor2 = if (o.has("acC2")) o.getInt("acC2") else null,
                accentScale = o.optDouble("acS", 1.25).toFloat(),
                accentAnim = if (o.has("acA")) runCatching { SubAnimation.valueOf(o.getString("acA")) }.getOrNull() else null,
                accentUpper = if (o.has("acU")) o.getBoolean("acU") else null,
                accentBehind = o.optBoolean("acB", false),
                overlapPct = o.optDouble("ovl", 0.0).toFloat(),
                accentHollow = o.optBoolean("acH", false),
                accentTilt = o.optDouble("acT", 0.0).toFloat(),
                wallShadow = o.optBoolean("wsh", true),
                templateId = o.optString("tpl").ifBlank { null },
                accentDeco = o.optString("deco").ifBlank { null },
                decoColor = if (o.has("decoC")) o.getInt("decoC") else null,
                wordExit = o.optBoolean("wex", false),
                exitStyle = o.optInt("exs", 1),
                accentLoop = o.optInt("aloop", 0),
            )
        }

        private fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { String.format(Locale.US, "%02x", it) }
    }
}

/** Converte tempos do arquivo original para o tempo do arquivo exportado (corte + remoção de silêncios). */
class TimeMap(private val segments: List<LongRange>) {
    /** null se o instante cai num trecho removido. */
    fun map(ms: Long): Long? {
        var acc = 0L
        for (s in segments) {
            if (ms < s.first) return null
            if (ms < s.last) return acc + (ms - s.first)
            acc += s.last - s.first
        }
        return null
    }
}

/** Gera SubRip (.srt) com as legendas agrupadas do jeito que aparecem na tela. */
object SrtWriter {
    fun write(doc: SubtitleDoc, map: TimeMap, out: File) {
        val sb = StringBuilder()
        var n = 1
        doc.cues().forEach { cue ->
            val words = cue.wordIdx.map { doc.words[it] }
            val a = words.firstNotNullOfOrNull { map.map(it.startMs) } ?: return@forEach
            val b = words.lastOrNull()?.let { map.map(it.endMs - 1)?.plus(1) } ?: (a + 1000)
            val text = doc.style.display(words.joinToString(" ") { it.text.trim() })
            sb.append(n++).append('\n')
                .append(ts(a)).append(" --> ").append(ts(maxOf(b, a + 300))).append('\n')
                .append(text).append("\n\n")
        }
        out.writeText(sb.toString())
    }

    private fun ts(ms: Long) = String.format(Locale.US, "%02d:%02d:%02d,%03d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
}
