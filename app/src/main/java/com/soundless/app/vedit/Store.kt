package com.soundless.app.vedit

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Projetos do editor de vídeo, um JSON por projeto em filesDir/vprojects. */
class VProjectStore(context: Context) {
    private val dir = File(context.filesDir, "vprojects").apply { mkdirs() }
    private val _all = MutableStateFlow(loadAll())
    val all: StateFlow<List<VProject>> = _all.asStateFlow()

    private fun loadAll(): List<VProject> =
        dir.listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { f -> runCatching { VCodec.fromJson(JSONObject(f.readText())) }.getOrNull() }
            .sortedByDescending { it.updated }

    fun get(id: String): VProject? = _all.value.firstOrNull { it.id == id }

    @Synchronized
    fun save(p: VProject) {
        runCatching {
            val tmp = File(dir, "${p.id}.json.tmp")
            tmp.writeText(VCodec.toJson(p).toString())
            tmp.renameTo(File(dir, "${p.id}.json"))
        }
        _all.value = (listOf(p) + _all.value.filter { it.id != p.id }).sortedByDescending { it.updated }
    }

    fun delete(id: String) {
        File(dir, "$id.json").delete()
        _all.value = _all.value.filter { it.id != id }
    }
}

object VCodec {
    private fun anim(a: Anim?) = a?.let { JSONObject().put("k", it.kind.name).put("d", it.durMs) }
    private fun anim(o: JSONObject?) = o?.let { j ->
        runCatching { Anim(AnimKind.valueOf(j.getString("k")), j.optInt("d", 500)) }.getOrNull()
    }

    private fun style(s: TextStyle) = JSONObject().apply {
        put("f", s.fontId); put("c", s.color); put("sc", s.strokeColor); put("sw", s.strokeWidth.toDouble())
        s.bgColor?.let { put("bg", it) }; put("sh", s.shadow); put("sz", s.sizePct.toDouble()); put("al", s.align)
        put("up", s.uppercase); put("ls", s.letterSpacing.toDouble())
    }

    private fun style(o: JSONObject?): TextStyle {
        val d = TextStyle()
        if (o == null) return d
        return TextStyle(
            o.optString("f", d.fontId), o.optInt("c", d.color), o.optInt("sc", d.strokeColor), o.optDouble("sw", 0.0).toFloat(),
            if (o.has("bg")) o.getInt("bg") else null, o.optBoolean("sh", true), o.optDouble("sz", 6.0).toFloat(), o.optInt("al", 1),
            o.optBoolean("up", false), o.optDouble("ls", 0.0).toFloat(),
        )
    }

    fun toJson(p: VProject): JSONObject = JSONObject().apply {
        put("v", 1); put("id", p.id); put("name", p.name); put("created", p.created); put("updated", p.updated)
        put("ratio", p.ratio.name); put("bg", p.background.name); put("muteMain", p.muteMain)
        put("exportHeight", p.exportHeight); put("fps", p.fps)
        put("clips", JSONArray().apply {
            p.clips.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id); put("uri", c.uri); put("name", c.name); put("img", c.isImage)
                    put("ss", c.srcStartMs); put("se", c.srcEndMs); put("fd", c.fileDurationMs); put("aud", c.hasAudio)
                    put("w", c.width); put("h", c.height); put("rot", c.rotation)
                    put("speed", c.speed.toDouble()); put("vol", c.volume.toDouble()); put("fi", c.fadeInMs); put("fo", c.fadeOutMs)
                    put("dn", c.denoise); put("turn", c.turn); put("fh", c.flipH); put("fv", c.flipV)
                    put("zoom", c.zoom.toDouble()); put("ox", c.offX.toDouble()); put("oy", c.offY.toDouble())
                    c.filter?.let { put("filter", it) }; put("fa", c.filterAmount.toDouble())
                    put("adj", JSONObject().apply {
                        val a = c.adjust
                        put("b", a.brightness.toDouble()); put("c", a.contrast.toDouble()); put("s", a.saturation.toDouble())
                        put("t", a.temperature.toDouble()); put("ti", a.tint.toDouble()); put("h", a.hue.toDouble()); put("v", a.vignette.toDouble())
                    })
                    c.transitionIn?.let { put("tr", it.name) }; put("trMs", c.transitionMs)
                    anim(c.animIn)?.let { put("ai", it) }; anim(c.animOut)?.let { put("ao", it) }
                    put("stab", c.stabilize)
                })
            }
        })
        put("overlays", JSONArray().apply {
            p.overlays.forEach { o ->
                put(JSONObject().apply {
                    put("id", o.id); put("k", o.kind.name); put("s", o.startMs); put("e", o.endMs); put("t", o.text)
                    put("st", style(o.style)); o.uri?.let { put("uri", it) }
                    put("x", o.x.toDouble()); put("y", o.y.toDouble()); put("sc", o.scale.toDouble()); put("r", o.rotation.toDouble())
                    put("op", o.opacity.toDouble()); anim(o.animIn)?.let { put("ai", it) }; anim(o.animOut)?.let { put("ao", it) }
                    put("cap", o.caption); put("lane", o.lane)
                })
            }
        })
        put("audios", JSONArray().apply {
            p.audios.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id); put("uri", a.uri); put("name", a.name); put("s", a.startMs); put("ss", a.srcStartMs)
                    put("se", a.srcEndMs); put("fd", a.fileDurationMs); put("vol", a.volume.toDouble()); put("fi", a.fadeInMs)
                    put("fo", a.fadeOutMs); put("dn", a.denoise); put("k", a.kind.name); put("lane", a.lane)
                })
            }
        })
    }

    fun fromJson(o: JSONObject): VProject {
        val clips = o.optJSONArray("clips")?.let { arr ->
            (0 until arr.length()).map { i ->
                val c = arr.getJSONObject(i)
                val a = c.optJSONObject("adj") ?: JSONObject()
                fun f(j: JSONObject, k: String, d: Double = 0.0) = j.optDouble(k, d).toFloat()
                VClip(
                    id = c.optString("id", newId()), uri = c.getString("uri"), name = c.optString("name"), isImage = c.optBoolean("img"),
                    srcStartMs = c.optLong("ss"), srcEndMs = c.getLong("se"), fileDurationMs = c.optLong("fd", c.getLong("se")),
                    hasAudio = c.optBoolean("aud", true), width = c.optInt("w"), height = c.optInt("h"), rotation = c.optInt("rot"),
                    speed = f(c, "speed", 1.0), volume = f(c, "vol", 1.0), fadeInMs = c.optInt("fi"), fadeOutMs = c.optInt("fo"),
                    denoise = c.optBoolean("dn"), turn = c.optInt("turn"), flipH = c.optBoolean("fh"), flipV = c.optBoolean("fv"),
                    zoom = f(c, "zoom", 1.0), offX = f(c, "ox"), offY = f(c, "oy"),
                    filter = c.optString("filter").ifBlank { null }, filterAmount = f(c, "fa", 0.8),
                    adjust = Adjust(f(a, "b"), f(a, "c"), f(a, "s"), f(a, "t"), f(a, "ti"), f(a, "h"), f(a, "v")),
                    transitionIn = c.optString("tr").takeIf { it.isNotBlank() }?.let { runCatching { TransitionKind.valueOf(it) }.getOrNull() },
                    transitionMs = c.optInt("trMs", 500), animIn = anim(c.optJSONObject("ai")), animOut = anim(c.optJSONObject("ao")),
                    stabilize = c.optInt("stab"),
                )
            }
        }.orEmpty()
        val overlays = o.optJSONArray("overlays")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val j = arr.getJSONObject(i)
                runCatching {
                    VOverlay(
                        id = j.optString("id", newId()), kind = VOverlay.Kind.valueOf(j.getString("k")), startMs = j.getLong("s"),
                        endMs = j.getLong("e"), text = j.optString("t"), style = style(j.optJSONObject("st")),
                        uri = j.optString("uri").ifBlank { null }, x = j.optDouble("x", 0.5).toFloat(), y = j.optDouble("y", 0.5).toFloat(),
                        scale = j.optDouble("sc", 1.0).toFloat(), rotation = j.optDouble("r", 0.0).toFloat(), opacity = j.optDouble("op", 1.0).toFloat(),
                        animIn = anim(j.optJSONObject("ai")), animOut = anim(j.optJSONObject("ao")), caption = j.optBoolean("cap"), lane = j.optInt("lane"),
                    )
                }.getOrNull()
            }
        }.orEmpty()
        val audios = o.optJSONArray("audios")?.let { arr ->
            (0 until arr.length()).map { i ->
                val j = arr.getJSONObject(i)
                VAudio(
                    id = j.optString("id", newId()), uri = j.getString("uri"), name = j.optString("name"), startMs = j.optLong("s"),
                    srcStartMs = j.optLong("ss"), srcEndMs = j.getLong("se"), fileDurationMs = j.optLong("fd", j.getLong("se")),
                    volume = j.optDouble("vol", 1.0).toFloat(), fadeInMs = j.optInt("fi"), fadeOutMs = j.optInt("fo"), denoise = j.optBoolean("dn"),
                    kind = runCatching { VAudio.Kind.valueOf(j.optString("k")) }.getOrDefault(VAudio.Kind.Music), lane = j.optInt("lane"),
                )
            }
        }.orEmpty()
        return VProject(
            id = o.getString("id"), name = o.optString("name", "Projeto"), created = o.optLong("created"), updated = o.optLong("updated"),
            ratio = runCatching { Ratio.valueOf(o.optString("ratio")) }.getOrDefault(Ratio.Original),
            background = runCatching { Background.valueOf(o.optString("bg")) }.getOrDefault(Background.Blur),
            clips = clips, overlays = overlays, audios = audios, muteMain = o.optBoolean("muteMain"),
            exportHeight = o.optInt("exportHeight", 1080), fps = o.optInt("fps", 30),
        )
    }
}
