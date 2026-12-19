package com.soundless.app.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.soundless.app.core.BuiltInPresets
import com.soundless.app.core.CleanSettings
import com.soundless.app.core.Engine
import com.soundless.app.core.ExportFormat
import com.soundless.app.core.ExportOptions
import com.soundless.app.core.LoudnessTarget
import com.soundless.app.core.Preset
import com.soundless.app.core.SilenceCut
import com.soundless.app.core.TrimRange
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** (De)serialização tolerante: campos ausentes ficam com o padrão (compatível com versões futuras). */
object Codec {
    fun settingsToJson(s: CleanSettings) = JSONObject().apply {
        put("engine", s.engine.name); put("reductionDb", s.reductionDb); put("mix", s.mix)
        put("postFilter", s.postFilter); put("noiseFloorDb", s.noiseFloorDb); put("preserveDb", s.preserveDb); put("profileReduction", s.profileReduction)
        put("dereverb", s.dereverb); put("roomT60", s.roomT60); put("stereo", s.stereo); put("focus", s.focus)
        put("highPassHz", s.highPassHz); put("gateDb", s.gateDb); put("deEss", s.deEss)
        put("lowDb", s.lowDb); put("mudDb", s.mudDb); put("presenceDb", s.presenceDb); put("airDb", s.airDb)
        put("leveling", s.leveling); put("outputGainDb", s.outputGainDb); put("limiter", s.limiter)
        put("bodyDb", s.bodyDb); put("lowPassHz", s.lowPassHz); put("warmth", s.warmth); put("fullness", s.fullness); put("exciter", s.exciter)
        put("reverb", s.reverb); put("reverbSize", s.reverbSize); put("width", s.width)
    }

    fun settingsFromJson(o: JSONObject): CleanSettings {
        val d = CleanSettings()
        fun f(k: String, def: Float) = o.optDouble(k, def.toDouble()).toFloat()
        return CleanSettings(
            engine = runCatching { Engine.valueOf(o.optString("engine")) }.getOrDefault(d.engine),
            reductionDb = f("reductionDb", d.reductionDb), mix = f("mix", d.mix),
            postFilter = f("postFilter", d.postFilter), noiseFloorDb = f("noiseFloorDb", d.noiseFloorDb),
            preserveDb = f("preserveDb", d.preserveDb), dereverb = f("dereverb", d.dereverb), focus = f("focus", d.focus),
            profileReduction = f("profileReduction", d.profileReduction),
            roomT60 = f("roomT60", d.roomT60), stereo = o.optBoolean("stereo", d.stereo),
            highPassHz = f("highPassHz", d.highPassHz), gateDb = f("gateDb", d.gateDb), deEss = f("deEss", d.deEss),
            lowDb = f("lowDb", d.lowDb), mudDb = f("mudDb", d.mudDb), presenceDb = f("presenceDb", d.presenceDb),
            airDb = f("airDb", d.airDb), leveling = f("leveling", d.leveling),
            outputGainDb = f("outputGainDb", d.outputGainDb), limiter = o.optBoolean("limiter", d.limiter),
            bodyDb = f("bodyDb", d.bodyDb), lowPassHz = f("lowPassHz", d.lowPassHz), warmth = f("warmth", d.warmth), fullness = f("fullness", d.fullness),
            exciter = f("exciter", d.exciter), reverb = f("reverb", d.reverb), reverbSize = f("reverbSize", d.reverbSize),
            width = f("width", d.width),
        )
    }

    fun optionsToJson(e: ExportOptions) = JSONObject().apply {
        put("format", e.format.name); put("loudness", e.loudness.name)
        put("cut", e.silenceCut.enabled); put("cutMin", e.silenceCut.minSilenceMs)
        put("cutPad", e.silenceCut.paddingMs); put("cutDb", e.silenceCut.thresholdDb)
    }

    fun optionsFromJson(o: JSONObject): ExportOptions {
        val d = ExportOptions()
        return ExportOptions(
            format = runCatching { ExportFormat.valueOf(o.optString("format")) }.getOrDefault(d.format),
            loudness = runCatching { LoudnessTarget.valueOf(o.optString("loudness")) }.getOrDefault(d.loudness),
            silenceCut = SilenceCut(
                enabled = o.optBoolean("cut", false),
                minSilenceMs = o.optInt("cutMin", d.silenceCut.minSilenceMs),
                paddingMs = o.optInt("cutPad", d.silenceCut.paddingMs),
                thresholdDb = o.optDouble("cutDb", d.silenceCut.thresholdDb.toDouble()).toFloat(),
            ),
        )
    }
}

/** Cortes/vídeo e música do projeto. */
object EditCodec {
    fun editToJson(e: com.soundless.app.core.VideoEdit) = JSONObject().apply {
        put("pauses", e.pauses); put("minPause", e.minPauseMs); put("breath", e.breathMs); put("thr", e.thresholdDb.toDouble()); put("sens", e.sensitivity.toDouble())
        put("fillers", e.fillers); put("repeats", e.repeats); put("sounds", e.sounds); put("retakes", e.retakes)
        put("textCuts", JSONArray().apply { e.textCuts.forEach { put(JSONArray().put(it.first).put(it.last)) } })
        put("keep", JSONArray().apply { e.keep.forEach { put(it) } })
        put("restored", JSONArray().apply { e.restored.forEach { put(JSONArray().put(it.first).put(it.last)) } })
        put("transition", e.transition.name); put("intensity", e.intensity.toDouble())
        put("slowZoom", e.slowZoom); put("emphZoom", e.emphasisZoom); put("face", e.followFace); put("frame", e.frame.name)
        put("fcam", e.followCam); put("fzoom", e.followZoom.toDouble()); put("fsmooth", e.followSmooth.toDouble())
        put("fxm", e.fxManual)
        put("fx", JSONArray().apply { e.fx.forEach { f -> put(JSONObject().put("t", f.atMs).put("m", f.move.name).put("d", f.durMs).put("l", f.level).put("in", f.inMs).put("out", f.outMs).put("a", f.amount.toDouble()).put("c", f.center).apply {
            if (f.steps.isNotEmpty()) put("st", JSONArray().apply { f.steps.forEach { st -> put(JSONArray().put(st.durMs).put(st.scale.toDouble()).put(st.curve.name)) } })
        }) } })
    }

    /** Efeito salvo; os do formato antigo (chegar/ficar/voltar e força) viram o bloco equivalente. */
    private fun fxFromJson(f: JSONObject): com.soundless.app.core.CamFx {
        val t = f.optLong("t")
        if (f.has("d")) {
            val m = runCatching { com.soundless.app.core.CamMove.valueOf(f.optString("m")) }.getOrDefault(com.soundless.app.core.CamMove.Zoom)
            // "si"/"so" (suave sim/não) das versões anteriores viram 300 ms
            val inMs = if (f.has("in")) f.optInt("in") else if (f.optBoolean("si", false)) 300 else 0
            val outMs = if (f.has("out")) f.optInt("out") else if (f.optBoolean("so", true)) 300 else 0
            val steps = f.optJSONArray("st")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val x = a.optJSONArray(i) ?: return@mapNotNull null
                    com.soundless.app.core.ZoomStep(x.optInt(0), x.optDouble(1, 1.0).toFloat(),
                        runCatching { com.soundless.app.core.StepCurve.valueOf(x.optString(2)) }.getOrDefault(com.soundless.app.core.StepCurve.Smooth))
                }
            }.orEmpty()
            return com.soundless.app.core.CamFx(t, m, f.optInt("d", 1600), f.optInt("l", 1), inMs, outMs, f.optDouble("a", 0.0).toFloat(), f.optBoolean("c", false), steps)
        }
        val amt = f.optDouble("a", 0.5)
        val lvl = if (amt < 0.3) 0 else if (amt < 0.6) 1 else 2
        val i = f.optInt("i", 350); val h = f.optInt("h", 1000); val o = f.optInt("o", 350)
        return when (f.optString("m")) {
            "PushStay" -> com.soundless.app.core.CamFx(t, com.soundless.app.core.CamMove.Zoom, i + 2000, lvl, if (i > 150) 300 else 0, 300)
            "Impact" -> com.soundless.app.core.CamFx(t, com.soundless.app.core.CamMove.Zoom, i.coerceAtLeast(300), lvl, 0, 300)
            "Flash" -> com.soundless.app.core.CamFx(t, com.soundless.app.core.CamMove.Flash, i, lvl)
            "Shake" -> com.soundless.app.core.CamFx(t, com.soundless.app.core.CamMove.Shake, i, lvl)
            "Whip" -> com.soundless.app.core.CamFx(t, com.soundless.app.core.CamMove.Whip, i, lvl)
            else -> if (i > 1500 && h < 600) com.soundless.app.core.CamFx(t, com.soundless.app.core.CamMove.SlowZoom, i + h + o, lvl, 0, if (o > 150) 300 else 0)
            else com.soundless.app.core.CamFx(t, com.soundless.app.core.CamMove.Zoom, i + h + o, lvl, i.coerceAtMost(800), o.coerceAtMost(800))
        }
    }

    fun editFromJson(o: JSONObject?): com.soundless.app.core.VideoEdit {
        val d = com.soundless.app.core.VideoEdit()
        if (o == null) return d
        val keep = o.optJSONArray("keep")
        val restored = o.optJSONArray("restored")
        return com.soundless.app.core.VideoEdit(
            pauses = o.optBoolean("pauses", d.pauses), minPauseMs = o.optInt("minPause", d.minPauseMs),
            breathMs = o.optInt("breath", d.breathMs), thresholdDb = o.optDouble("thr", d.thresholdDb.toDouble()).toFloat(),
            sensitivity = o.optDouble("sens", 0.0).toFloat(),
            fillers = o.optBoolean("fillers", d.fillers), repeats = o.optBoolean("repeats", d.repeats), sounds = o.optBoolean("sounds", d.sounds),
            retakes = o.optBoolean("retakes", d.retakes),
            textCuts = o.optJSONArray("textCuts")?.let { a -> (0 until a.length()).map { i -> val r = a.getJSONArray(i); r.getLong(0)..r.getLong(1) } } ?: emptyList(),
            keep = if (keep == null) emptySet() else (0 until keep.length()).map { keep.getLong(it) }.toSet(),
            restored = if (restored == null) emptyList() else (0 until restored.length()).map { i ->
                val r = restored.getJSONArray(i); r.getLong(0)..r.getLong(1)
            },
            transition = runCatching { com.soundless.app.core.Transition.valueOf(o.optString("transition")) }.getOrDefault(d.transition),
            intensity = o.optDouble("intensity", d.intensity.toDouble()).toFloat(),
            slowZoom = o.optBoolean("slowZoom", d.slowZoom), emphasisZoom = o.optBoolean("emphZoom", d.emphasisZoom),
            followFace = o.optBoolean("face", d.followFace),
            fxManual = o.optBoolean("fxm", false),
            fx = o.optJSONArray("fx")?.let { a -> (0 until a.length()).mapNotNull { k -> a.optJSONObject(k)?.let { f -> fxFromJson(f) } } } ?: emptyList(),
            frame = runCatching { com.soundless.app.core.Frame.valueOf(o.optString("frame")) }.getOrDefault(d.frame),
            followCam = o.optBoolean("fcam", false),
            followZoom = o.optDouble("fzoom", d.followZoom.toDouble()).toFloat(),
            followSmooth = o.optDouble("fsmooth", d.followSmooth.toDouble()).toFloat(),
        )
    }

    fun musicToJson(m: com.soundless.app.core.MusicSettings) = JSONObject().apply {
        put("uri", m.uri ?: ""); put("name", m.name); put("vol", m.volumeDb.toDouble()); put("duck", m.duckDb.toDouble())
        put("fi", m.fadeInMs); put("fo", m.fadeOutMs); put("start", m.startMs)
        put("in", m.inMs); put("out", m.outMs); put("loop", m.loop); put("len", m.lengthMs); put("fx", m.effect.name)
    }

    fun musicFromJson(o: JSONObject?): com.soundless.app.core.MusicSettings {
        val d = com.soundless.app.core.MusicSettings()
        if (o == null) return d
        return com.soundless.app.core.MusicSettings(
            uri = o.optString("uri").ifBlank { null }, name = o.optString("name"),
            volumeDb = o.optDouble("vol", d.volumeDb.toDouble()).toFloat(), duckDb = o.optDouble("duck", d.duckDb.toDouble()).toFloat(),
            fadeInMs = o.optInt("fi", d.fadeInMs), fadeOutMs = o.optInt("fo", d.fadeOutMs), startMs = o.optLong("start", 0),
            inMs = o.optLong("in", 0), outMs = o.optLong("out", -1), loop = o.optBoolean("loop", true), lengthMs = o.optLong("len", 0),
            effect = runCatching { com.soundless.app.core.MusicFx.valueOf(o.optString("fx")) }.getOrDefault(com.soundless.app.core.MusicFx.None),
        )
    }
}

/** Presets do usuário + qual preset abre por padrão. */
class PresetStore(context: Context) {
    private val prefs = context.getSharedPreferences("presets", Context.MODE_PRIVATE)
    private val _user = MutableStateFlow(load())
    val user: StateFlow<List<Preset>> = _user.asStateFlow()

    val all: List<Preset> get() = BuiltInPresets.all + BuiltInPresets.noiseTypes + _user.value

    var defaultId: String
        get() = prefs.getString("default", BuiltInPresets.default.id) ?: BuiltInPresets.default.id
        set(v) = prefs.edit().putString("default", v).apply()

    fun defaultPreset(): Preset = all.firstOrNull { it.id == defaultId } ?: BuiltInPresets.default

    fun save(name: String, settings: CleanSettings, description: String = "Preset salvo"): Preset {
        val p = Preset("u_" + UUID.randomUUID().toString().take(8), name.trim().ifBlank { "Meu preset" }, description, settings, false)
        persist(_user.value + p)
        return p
    }

    fun update(id: String, name: String? = null, settings: CleanSettings? = null) {
        persist(_user.value.map { if (it.id == id) it.copy(name = name ?: it.name, settings = settings ?: it.settings) else it })
    }

    fun delete(id: String) {
        persist(_user.value.filterNot { it.id == id })
        if (defaultId == id) defaultId = BuiltInPresets.default.id
    }

    private fun persist(list: List<Preset>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("desc", it.description).put("s", Codec.settingsToJson(it.settings)))
        }
        prefs.edit().putString("user", arr.toString()).apply()
        _user.value = list
    }

    private fun load(): List<Preset> = runCatching {
        val arr = JSONArray(prefs.getString("user", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Preset(o.getString("id"), o.getString("name"), o.optString("desc"), Codec.settingsFromJson(o.getJSONObject("s")), false)
        }
    }.getOrDefault(emptyList())
}

/** Um arquivo aberto recentemente, com os ajustes e o corte que o usuário deixou. */
data class Project(
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val hasVideo: Boolean,
    val lastOpened: Long,
    val settings: CleanSettings,
    val presetId: String?,
    val trim: TrimRange,
    val edit: com.soundless.app.core.VideoEdit = com.soundless.app.core.VideoEdit(),
    val music: com.soundless.app.core.MusicSettings = com.soundless.app.core.MusicSettings(),
    /** Perfil do ruído específico aprendido neste projeto. */
    val noiseProfile: FloatArray? = null,
    /** Tamanho do arquivo: reconhece o mesmo vídeo aberto de novo por outro caminho. */
    val sizeBytes: Long = 0,
)

class ProjectStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("projects", Context.MODE_PRIVATE)
    private val _recent = MutableStateFlow(load())
    val recent: StateFlow<List<Project>> = _recent.asStateFlow()

    fun get(uri: Uri): Project? = _recent.value.firstOrNull { it.uri == uri }

    /** Mesmo arquivo (tamanho e duração iguais) salvo com outro endereço. */
    fun findSame(uri: Uri, sizeBytes: Long, durationMs: Long): Project? =
        if (sizeBytes <= 0) null
        else _recent.value.firstOrNull { it.uri != uri && it.sizeBytes == sizeBytes && kotlin.math.abs(it.durationMs - durationMs) < 600 }

    fun upsert(p: Project) {
        val list = listOf(p) + _recent.value.filterNot { it.uri == p.uri }
        // projetos que saem da lista levam junto a cópia local (se houver)
        list.drop(MAX).forEach { Imports.forget(context, it.uri) }
        persist(list.take(MAX))
    }

    fun remove(uri: Uri) = persist(_recent.value.filterNot { it.uri == uri })

    /** Novo nome do projeto (vale para a lista e para o editor). */
    fun rename(uri: Uri, name: String) = persist(_recent.value.map { if (it.uri == uri) it.copy(name = name) else it })
    fun clear() = persist(emptyList())

    private fun persist(list: List<Project>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject().put("uri", it.uri.toString()).put("name", it.name).put("dur", it.durationMs)
                    .put("video", it.hasVideo).put("t", it.lastOpened).put("s", Codec.settingsToJson(it.settings))
                    .put("preset", it.presetId ?: "").put("ts", it.trim.startMs).put("te", it.trim.endMs ?: -1L)
                    .put("edit", EditCodec.editToJson(it.edit)).put("music", EditCodec.musicToJson(it.music))
                    .put("size", it.sizeBytes)
                    .apply { it.noiseProfile?.let { p -> put("np", JSONArray().apply { p.forEach { v -> put(v.toDouble()) } }) } },
            )
        }
        prefs.edit().putString("list", arr.toString()).apply()
        _recent.value = list
    }

    private fun load(): List<Project> = runCatching {
        val arr = JSONArray(prefs.getString("list", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Project(
                Uri.parse(o.getString("uri")), o.getString("name"), o.getLong("dur"), o.getBoolean("video"),
                o.getLong("t"), Codec.settingsFromJson(o.getJSONObject("s")),
                o.optString("preset").ifBlank { null },
                TrimRange(o.optLong("ts", 0), o.optLong("te", -1).takeIf { it >= 0 }),
                EditCodec.editFromJson(o.optJSONObject("edit")), EditCodec.musicFromJson(o.optJSONObject("music")),
                o.optJSONArray("np")?.let { a -> FloatArray(a.length()) { i -> a.optDouble(i).toFloat() } },
                o.optLong("size", 0),
            )
        }
    }.getOrDefault(emptyList())

    companion object { const val MAX = 30 }
}

/** Preferências gerais do app. */
class AppPrefs(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    var exportDefaults: ExportOptions
        get() = runCatching { Codec.optionsFromJson(JSONObject(prefs.getString("export", "{}")!!)) }.getOrDefault(ExportOptions())
        set(v) = prefs.edit().putString("export", Codec.optionsToJson(v).toString()).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("screenOn", true)
        set(v) = prefs.edit().putBoolean("screenOn", v).apply()

    var haptics: Boolean
        get() = prefs.getBoolean("haptics", true)
        set(v) = prefs.edit().putBoolean("haptics", v).apply()

    var showSpectrogram: Boolean
        get() = prefs.getBoolean("spectro", false)
        set(v) = prefs.edit().putBoolean("spectro", v).apply()

    var loopPreview: Boolean
        get() = prefs.getBoolean("loop", true)
        set(v) = prefs.edit().putBoolean("loop", v).apply()

    var whisperModel: String
        get() = prefs.getString("whisperModel", "Small") ?: "Small"
        set(v) = prefs.edit().putString("whisperModel", v).apply()

    var onboarded: Boolean
        get() = prefs.getBoolean("onboarded", false)
        set(v) = prefs.edit().putBoolean("onboarded", v).apply()
}
