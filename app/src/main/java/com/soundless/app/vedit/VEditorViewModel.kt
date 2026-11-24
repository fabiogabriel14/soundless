package com.soundless.app.vedit

import android.app.Application
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.soundless.app.SoundlessApp
import com.soundless.app.core.CleanSettings
import com.soundless.app.core.TrimRange
import com.soundless.app.data.ErrorLog
import com.soundless.app.export.Publisher
import com.soundless.app.media.MediaProbe
import com.soundless.app.subtitles.Transcriber
import com.soundless.app.subtitles.WhisperModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** O que está selecionado na linha do tempo. */
sealed interface Sel {
    data object None : Sel
    data class Clip(val id: String) : Sel
    data class Overlay(val id: String) : Sel
    data class Audio(val id: String) : Sel
    /** Junção entre o clipe [index] e o seguinte (transição). */
    data class Joint(val index: Int) : Sel
}

/** Painel aberto embaixo (como no CapCut: substitui a barra de ferramentas). */
enum class Panel {
    Speed, Volume, Animation, Filters, Adjust, Transform, Stabilize, Transition, TextEdit, TextStyle,
    Canvas, Background, Captions, Stickers, Opacity, Export,
}

data class Busy(val label: String, val progress: Float)

data class VUi(
    val project: VProject = VProject(),
    val sel: Sel = Sel.None,
    val panel: Panel? = null,
    val positionMs: Long = 0,
    val playing: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val busy: Busy? = null,
    val message: String? = null,
    /** clipId → progresso da estabilização (0..1). */
    val stabilizing: Map<String, Float> = emptyMap(),
    val exportDone: String? = null,
)

@UnstableApi
class VEditorViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as SoundlessApp).container
    val store = c.vprojects
    val draw = OverlayDraw(app, c.fonts)
    val thumbs = Thumbs(app)
    private val factory = CompositionFactory(app, draw)
    private val live = LiveProject(VProject())

    private val _ui = MutableStateFlow(VUi())
    val ui: StateFlow<VUi> = _ui.asStateFlow()

    private val undo = ArrayDeque<VProject>()
    private val redo = ArrayDeque<VProject>()
    private var lastPush = 0L
    private val stabPaths = HashMap<String, StabPath>()

    /**
     * O CompositionPlayer só aceita uma composição por instância; por isso cada mudança
     * que exige remontar a prévia cria um player novo e libera o anterior.
     */
    private var current: CompositionPlayer? = null
    private var surface: android.view.SurfaceHolder? = null
    private var builtKey: Any? = null
    private var rebuildJob: Job? = null
    private var saveJob: Job? = null
    private var recoveries = 0

    val isPlaying: Boolean get() = current?.isPlaying == true
    fun pause() { current?.pause() }

    fun attachSurface(h: android.view.SurfaceHolder) {
        surface = h
        current?.setVideoSurfaceHolder(h)
    }

    fun detachSurface(h: android.view.SurfaceHolder) {
        if (surface === h) surface = null
        current?.clearVideoSurfaceHolder(h)
    }

    private fun newPlayer(): CompositionPlayer {
        val pl = CompositionPlayer.Builder(getApplication())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .build()
        pl.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (current === pl) _ui.update { it.copy(playing = isPlaying) } }
            override fun onPlayerError(error: PlaybackException) {
                if (current !== pl) return
                ErrorLog.record("Prévia do editor de vídeo", error, "Clipes: ${_ui.value.project.clips.size} · ${error.errorCodeName} · tentativa ${recoveries + 1}")
                if (recoveries < 3) {
                    // monta tudo de novo num player novo
                    recoveries++
                    builtKey = null
                    rebuild(_ui.value.positionMs, immediate = true)
                } else {
                    _ui.update { it.copy(message = "A prévia parou (${error.errorCodeName}). O motivo ficou no registro de erros.") }
                }
                if (recoveries == 2) {
                    _ui.update { it.copy(message = "Prévia em modo simples (sem efeitos) por causa de um erro. O motivo ficou no registro de erros.") }
                }
            }
        })
        return pl
    }

    init {
        viewModelScope.launch {
            while (isActive) {
                delay(33)
                val pl = current
                if (pl != null && pl.isPlaying) _ui.update { it.copy(positionMs = pl.currentPosition) }
            }
        }
    }

    // ---------------------------------------------------------------- projeto

    fun open(id: String) {
        val p = store.get(id) ?: return
        load(p)
    }

    /** Cria um projeto com os arquivos escolhidos (vídeos e fotos). */
    fun create(uris: List<Uri>, onReady: (String) -> Unit) {
        viewModelScope.launch {
            _ui.update { it.copy(busy = Busy("Importando", 0f)) }
            val clips = withContext(Dispatchers.IO) { uris.mapNotNull { clipFrom(it) } }
            _ui.update { it.copy(busy = null) }
            if (clips.isEmpty()) {
                _ui.update { it.copy(message = "Não consegui abrir esses arquivos.") }
                return@launch
            }
            val first = clips.first()
            val ratio = when {
                first.aspect < 0.7f -> Ratio.R9x16
                first.aspect > 1.4f -> Ratio.R16x9
                else -> Ratio.Original
            }
            val p = VProject(name = "Projeto ${java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.US).format(java.util.Date())}", clips = clips, ratio = ratio)
            store.save(p)
            load(p)
            onReady(p.id)
        }
    }

    private fun load(p: VProject) {
        undo.clear(); redo.clear()
        recoveries = 0
        stabPaths.clear()
        p.clips.filter { it.stabilize > 0 }.forEach { cl -> Stabilizer.cached(getApplication(), cl)?.let { stabPaths[cl.id] = it } }
        live.project = p
        _ui.value = VUi(project = p)
        builtKey = null
        rebuild(0, immediate = true)
        loadThumbs(p)
    }

    private fun loadThumbs(p: VProject) {
        viewModelScope.launch {
            p.clips.distinctBy { it.uri }.forEach { cl -> thumbs.ensure(cl.uri, cl.isImage, cl.fileDurationMs) }
        }
    }

    private fun clipFrom(uri: Uri): VClip? = runCatching {
        persist(uri)
        val ctx = getApplication<Application>()
        val mime = ctx.contentResolver.getType(uri) ?: ""
        if (mime.startsWith("image/")) {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
            VClip(
                uri = uri.toString(), name = "Foto", isImage = true, srcStartMs = 0, srcEndMs = 3000, fileDurationMs = 60_000,
                hasAudio = false, width = o.outWidth, height = o.outHeight,
            )
        } else {
            val m = MediaProbe.probe(ctx, uri)
            if (!m.hasVideo) return@runCatching null
            VClip(
                uri = uri.toString(), name = m.name, srcStartMs = 0, srcEndMs = m.durationMs, fileDurationMs = m.durationMs,
                hasAudio = m.sampleRate > 0, width = m.displayWidth, height = m.displayHeight, rotation = m.rotation,
            )
        }
    }.getOrNull()

    private fun persist(uri: Uri) {
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Toda alteração passa por aqui: guarda para desfazer (gestos contínuos viram um
     * passo só), salva e atualiza a prévia.
     */
    fun edit(coalesce: Boolean = false, transform: (VProject) -> VProject) {
        val cur = _ui.value.project
        val next = transform(cur).copy(updated = System.currentTimeMillis())
        if (next == cur) return
        val now = System.currentTimeMillis()
        if (!coalesce || now - lastPush > 700) {
            undo.addLast(cur)
            if (undo.size > 80) undo.removeFirst()
            redo.clear()
        }
        lastPush = now
        apply(next)
    }

    private fun apply(p: VProject) {
        // seleção que deixou de existir
        val sel = when (val s = _ui.value.sel) {
            is Sel.Clip -> if (p.clips.any { it.id == s.id }) s else Sel.None
            is Sel.Overlay -> if (p.overlays.any { it.id == s.id }) s else Sel.None
            is Sel.Audio -> if (p.audios.any { it.id == s.id }) s else Sel.None
            is Sel.Joint -> if (s.index < p.clips.lastIndex) s else Sel.None
            Sel.None -> s
        }
        live.project = p
        _ui.update { it.copy(project = p, sel = sel, canUndo = undo.isNotEmpty(), canRedo = redo.isNotEmpty(), panel = if (sel == Sel.None && it.panel in clipPanels) null else it.panel) }
        rebuild(_ui.value.positionMs)
        saveJob?.cancel()
        saveJob = viewModelScope.launch { delay(400); withContext(Dispatchers.IO) { store.save(p) } }
        loadThumbs(p)
    }

    private val clipPanels = setOf(Panel.Speed, Panel.Volume, Panel.Animation, Panel.Filters, Panel.Adjust, Panel.Transform, Panel.Stabilize, Panel.TextEdit, Panel.TextStyle, Panel.Opacity, Panel.Transition)

    fun undo() {
        val prev = undo.removeLastOrNull() ?: return
        redo.addLast(_ui.value.project)
        apply(prev)
    }

    fun redo() {
        val next = redo.removeLastOrNull() ?: return
        undo.addLast(_ui.value.project)
        apply(next)
    }

    fun rename(name: String) = edit { it.copy(name = name.ifBlank { it.name }) }

    // ---------------------------------------------------------------- prévia

    /** Recria a composição só quando muda algo que exige (textos/figurinhas são lidos ao vivo). */
    private fun rebuild(positionMs: Long, immediate: Boolean = false) {
        val p = _ui.value.project
        val key = p.copy(overlays = emptyList(), name = "", updated = 0, created = 0) to (p.overlays.isNotEmpty() to stabPaths.keys.toSet())
        if (key == builtKey) return
        rebuildJob?.cancel()
        rebuildJob = viewModelScope.launch {
            if (!immediate) delay(180)
            builtKey = key
            @Suppress("NAME_SHADOWING") val p = _ui.value.project
            val old = current
            val playing = old?.isPlaying == true
            if (p.clips.isEmpty()) {
                current = null
                old?.let { o -> surface?.let { o.clearVideoSurfaceHolder(it) }; o.release() }
                return@launch
            }
            val safe = recoveries >= 2
            val comp = runCatching { factory.build(p, live, 720, HashMap(stabPaths), safe) }.getOrElse { e ->
                ErrorLog.record("Montar a prévia do editor", e)
                _ui.update { it.copy(message = "Não deu para montar a prévia: ${e.message}") }
                return@launch
            }
            val pos = positionMs.coerceIn(0, (p.durationMs - 1).coerceAtLeast(0))
            // libera o anterior antes de criar o novo (decodificadores são limitados)
            current = null
            old?.let { o -> surface?.let { o.clearVideoSurfaceHolder(it) }; o.release() }
            val pl = newPlayer()
            current = pl
            runCatching {
                surface?.let { pl.setVideoSurfaceHolder(it) }
                pl.setComposition(comp)
                pl.prepare()
                if (pos > 0) pl.seekTo(pos)
                if (playing) pl.play()
            }.onFailure { e ->
                ErrorLog.record("Prévia do editor (composição)", e, "Clipes ${p.clips.size} · textos ${p.overlays.size} · áudios ${p.audios.size} · seguro=$safe")
                if (!safe) { recoveries = 2; builtKey = null; rebuild(pos, immediate = true) }
                else _ui.update { it.copy(message = "Não deu para montar a prévia. O motivo ficou no registro de erros.") }
            }
        }
    }

    fun togglePlay() {
        val pl = current ?: return
        if (pl.isPlaying) { pl.pause(); return }
        val p = _ui.value.project
        if (_ui.value.positionMs >= p.durationMs - 50) seek(0)
        pl.play()
    }

    fun seek(ms: Long) {
        val d = _ui.value.project.durationMs
        val t = ms.coerceIn(0, (d - 1).coerceAtLeast(0))
        _ui.update { it.copy(positionMs = t) }
        runCatching { current?.seekTo(t) }
    }

    fun setScrubbing(on: Boolean) {
        if (on) current?.pause()
        runCatching { current?.setScrubbingModeEnabled(on) }
    }

    fun select(s: Sel) {
        _ui.update { it.copy(sel = s, panel = if (s == Sel.None) null else it.panel.takeIf { p -> p !in clipPanels }) }
    }

    fun openPanel(p: Panel?) = _ui.update { it.copy(panel = p) }
    fun clearMessage() = _ui.update { it.copy(message = null) }

    // ---------------------------------------------------------------- ajudas

    private fun selectedClip(): VClip? {
        val p = _ui.value.project
        return when (val s = _ui.value.sel) {
            is Sel.Clip -> p.clips.firstOrNull { it.id == s.id }
            else -> null
        }
    }

    /** Clipe selecionado ou o que está embaixo do cursor. */
    fun targetClip(): VClip? = selectedClip() ?: _ui.value.project.let { p -> p.clips.getOrNull(p.clipAt(_ui.value.positionMs)) }

    fun updateClip(id: String, coalesce: Boolean = true, f: (VClip) -> VClip) =
        edit(coalesce) { p -> p.copy(clips = p.clips.map { if (it.id == id) f(it) else it }) }

    fun updateOverlay(id: String, coalesce: Boolean = true, f: (VOverlay) -> VOverlay) =
        edit(coalesce) { p -> p.copy(overlays = p.overlays.map { if (it.id == id) f(it) else it }) }

    fun updateAudio(id: String, coalesce: Boolean = true, f: (VAudio) -> VAudio) =
        edit(coalesce) { p -> p.copy(audios = p.audios.map { if (it.id == id) f(it) else it }) }

    // ---------------------------------------------------------------- clipes

    fun addMedia(uris: List<Uri>) {
        viewModelScope.launch {
            _ui.update { it.copy(busy = Busy("Importando", 0f)) }
            val clips = withContext(Dispatchers.IO) { uris.mapNotNull { clipFrom(it) } }
            _ui.update { it.copy(busy = null) }
            if (clips.isEmpty()) return@launch
            val p = _ui.value.project
            // entra depois do clipe embaixo do cursor
            val at = if (p.clips.isEmpty()) 0 else p.clipAt(_ui.value.positionMs) + 1
            edit { pr -> pr.copy(clips = pr.clips.take(at) + clips + pr.clips.drop(at)) }
            seek(_ui.value.project.clipStarts().getOrElse(at) { 0L })
        }
    }

    /** Divide no cursor o item selecionado (ou o clipe embaixo do cursor). */
    fun split() {
        val p = _ui.value.project
        val t = _ui.value.positionMs
        when (val s = _ui.value.sel) {
            is Sel.Overlay -> {
                val o = p.overlays.firstOrNull { it.id == s.id } ?: return
                if (t <= o.startMs + 100 || t >= o.endMs - 100) return
                edit { pr -> pr.copy(overlays = pr.overlays.flatMap { if (it.id == o.id) listOf(it.copy(endMs = t), it.copy(id = newId(), startMs = t)) else listOf(it) }) }
            }
            is Sel.Audio -> {
                val a = p.audios.firstOrNull { it.id == s.id } ?: return
                if (t <= a.startMs + 100 || t >= a.endMs - 100) return
                val cut = a.srcStartMs + (t - a.startMs)
                edit { pr ->
                    pr.copy(audios = pr.audios.flatMap {
                        if (it.id == a.id) listOf(it.copy(srcEndMs = cut, fadeOutMs = 0), it.copy(id = newId(), startMs = t, srcStartMs = cut, fadeInMs = 0)) else listOf(it)
                    })
                }
            }
            else -> {
                val i = p.clipAt(t)
                val cl = p.clips.getOrNull(i) ?: return
                val rel = t - p.clipStarts()[i]
                if (rel < 100 || rel > cl.durationMs - 100) return
                val cut = cl.srcStartMs + (rel * (if (cl.isImage) 1f else cl.speed)).toLong()
                val a = cl.copy(srcEndMs = cut, animOut = null, fadeOutMs = 0)
                val b = cl.copy(id = newId(), srcStartMs = cut, transitionIn = null, animIn = null, fadeInMs = 0)
                edit { pr -> pr.copy(clips = pr.clips.take(i) + listOf(a, b) + pr.clips.drop(i + 1)) }
                _ui.update { it.copy(sel = Sel.Clip(b.id)) }
            }
        }
    }

    fun deleteSelected() {
        when (val s = _ui.value.sel) {
            is Sel.Clip -> edit { p -> p.copy(clips = p.clips.filter { it.id != s.id }) }
            is Sel.Overlay -> edit { p -> p.copy(overlays = p.overlays.filter { it.id != s.id }) }
            is Sel.Audio -> edit { p -> p.copy(audios = p.audios.filter { it.id != s.id }) }
            is Sel.Joint -> edit { p -> p.copy(clips = p.clips.mapIndexed { i, c -> if (i == s.index + 1) c.copy(transitionIn = null) else c }) }
            Sel.None -> return
        }
        _ui.update { it.copy(sel = Sel.None, panel = null) }
    }

    fun duplicateSelected() {
        when (val s = _ui.value.sel) {
            is Sel.Clip -> edit { p ->
                val i = p.clips.indexOfFirst { it.id == s.id }
                if (i < 0) p else p.copy(clips = p.clips.take(i + 1) + p.clips[i].copy(id = newId()) + p.clips.drop(i + 1))
            }
            is Sel.Overlay -> edit { p ->
                val o = p.overlays.firstOrNull { it.id == s.id } ?: return@edit p
                p.copy(overlays = p.overlays + o.copy(id = newId(), startMs = o.endMs, endMs = o.endMs + o.durationMs))
            }
            is Sel.Audio -> edit { p ->
                val a = p.audios.firstOrNull { it.id == s.id } ?: return@edit p
                p.copy(audios = p.audios + a.copy(id = newId(), startMs = a.endMs))
            }
            else -> Unit
        }
    }

    fun moveClip(from: Int, to: Int) = edit { p ->
        if (from !in p.clips.indices) return@edit p
        val list = p.clips.toMutableList()
        val c = list.removeAt(from)
        list.add(to.coerceIn(0, list.size), c)
        p.copy(clips = list)
    }

    /** Apara o clipe arrastando a borda: [deltaMs] no tempo da linha do tempo. */
    fun trimClip(id: String, start: Boolean, deltaMs: Long) = updateClip(id) { c ->
        val sp = if (c.isImage) 1f else c.speed
        val d = (deltaMs * sp).toLong()
        if (c.isImage) {
            if (start) c else c.copy(srcEndMs = (c.srcEndMs + d).coerceIn(300, 60_000))
        } else if (start) {
            c.copy(srcStartMs = (c.srcStartMs + d).coerceIn(0, c.srcEndMs - 200))
        } else {
            c.copy(srcEndMs = (c.srcEndMs + d).coerceIn(c.srcStartMs + 200, c.fileDurationMs))
        }
    }

    fun trimOverlay(id: String, start: Boolean, deltaMs: Long) = updateOverlay(id) { o ->
        if (start) o.copy(startMs = (o.startMs + deltaMs).coerceIn(0, o.endMs - 200))
        else o.copy(endMs = (o.endMs + deltaMs).coerceAtLeast(o.startMs + 200))
    }

    fun moveOverlay(id: String, deltaMs: Long) = updateOverlay(id) { o ->
        val s = (o.startMs + deltaMs).coerceAtLeast(0)
        o.copy(startMs = s, endMs = s + o.durationMs)
    }

    fun trimAudio(id: String, start: Boolean, deltaMs: Long) = updateAudio(id) { a ->
        if (start) {
            val ns = (a.srcStartMs + deltaMs).coerceIn(0, a.srcEndMs - 200)
            a.copy(srcStartMs = ns, startMs = (a.startMs + (ns - a.srcStartMs)).coerceAtLeast(0))
        } else a.copy(srcEndMs = (a.srcEndMs + deltaMs).coerceIn(a.srcStartMs + 200, a.fileDurationMs))
    }

    fun moveAudio(id: String, deltaMs: Long) = updateAudio(id) { a -> a.copy(startMs = (a.startMs + deltaMs).coerceAtLeast(0)) }

    fun freezeFrame() {
        val p = _ui.value.project
        val t = _ui.value.positionMs
        val i = p.clipAt(t)
        val cl = p.clips.getOrNull(i) ?: return
        if (cl.isImage) return
        val rel = t - p.clipStarts()[i]
        val srcMs = cl.srcStartMs + (rel * cl.speed).toLong()
        viewModelScope.launch {
            _ui.update { it.copy(busy = Busy("Congelando quadro", 0f)) }
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(getApplication(), Uri.parse(cl.uri))
                        val b = mmr.getFrameAtTime(srcMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: return@runCatching null
                        val dir = File(getApplication<Application>().filesDir, "freeze").apply { mkdirs() }
                        val f = File(dir, "freeze_${System.currentTimeMillis()}.jpg")
                        FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                        f
                    } finally { mmr.release() }
                }.getOrNull()
            }
            _ui.update { it.copy(busy = null) }
            if (file == null) return@launch
            val img = VClip(
                uri = Uri.fromFile(file).toString(), name = "Quadro", isImage = true, srcStartMs = 0, srcEndMs = 3000,
                fileDurationMs = 60_000, hasAudio = false, width = cl.width, height = cl.height,
                zoom = cl.zoom, offX = cl.offX, offY = cl.offY, filter = cl.filter, filterAmount = cl.filterAmount, adjust = cl.adjust,
            )
            // divide no cursor e coloca o quadro congelado no meio
            val cut = cl.srcStartMs + (rel * cl.speed).toLong()
            edit { pr ->
                if (rel < 100 || rel > cl.durationMs - 100) pr.copy(clips = pr.clips.take(i + 1) + img + pr.clips.drop(i + 1))
                else pr.copy(clips = pr.clips.take(i) + listOf(cl.copy(srcEndMs = cut), img, cl.copy(id = newId(), srcStartMs = cut, transitionIn = null)) + pr.clips.drop(i + 1))
            }
        }
    }

    fun extractAudio() {
        val p = _ui.value.project
        val cl = selectedClip() ?: return
        if (cl.isImage || !cl.hasAudio) return
        val start = p.clipStarts()[p.clips.indexOf(cl)]
        val lane = (p.audios.maxOfOrNull { it.lane } ?: -1) + 1
        edit { pr ->
            pr.copy(
                clips = pr.clips.map { if (it.id == cl.id) it.copy(volume = 0f) else it },
                audios = pr.audios + VAudio(
                    uri = cl.uri, name = "Áudio de ${cl.name}", startMs = start, srcStartMs = cl.srcStartMs, srcEndMs = cl.srcEndMs,
                    fileDurationMs = cl.fileDurationMs, kind = VAudio.Kind.Extracted, lane = lane, volume = cl.volume.coerceAtLeast(0.01f),
                ),
            )
        }
    }

    fun applyTransitionToAll(kind: TransitionKind?, ms: Int) = edit { p ->
        p.copy(clips = p.clips.mapIndexed { i, c -> if (i == 0) c else c.copy(transitionIn = kind, transitionMs = ms) })
    }

    fun applyFilterToAll(filter: String?, amount: Float) = edit { p -> p.copy(clips = p.clips.map { it.copy(filter = filter, filterAmount = amount) }) }

    fun applyAdjustToAll(a: Adjust) = edit { p -> p.copy(clips = p.clips.map { it.copy(adjust = a) }) }

    // ---------------------------------------------------------------- estabilização

    fun stabilize(id: String, level: Int) {
        updateClip(id, coalesce = false) { it.copy(stabilize = level) }
        if (level == 0) { stabPaths.remove(id); builtKey = null; rebuild(_ui.value.positionMs); return }
        val clip = _ui.value.project.clips.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            _ui.update { it.copy(stabilizing = it.stabilizing + (id to 0f)) }
            val path = runCatching {
                Stabilizer.analyze(getApplication(), clip) { pr -> _ui.update { it.copy(stabilizing = it.stabilizing + (id to pr)) } }
            }.onFailure { ErrorLog.record("Estabilizar", it) }.getOrNull()
            _ui.update { it.copy(stabilizing = it.stabilizing - id) }
            if (path == null) {
                _ui.update { it.copy(message = "Não consegui estabilizar este clipe.") }
                return@launch
            }
            stabPaths[id] = path
            builtKey = null
            rebuild(_ui.value.positionMs)
        }
    }

    // ---------------------------------------------------------------- textos, figurinhas e imagens

    private fun freeLane(p: VProject, start: Long, end: Long, kinds: Set<VOverlay.Kind>): Int {
        var lane = 0
        while (p.overlays.any { it.kind in kinds && it.lane == lane && it.startMs < end && start < it.endMs }) lane++
        return lane
    }

    fun addText(text: String = "Seu texto") {
        val p = _ui.value.project
        val s = _ui.value.positionMs
        val e = (s + 3000).coerceAtMost(maxOf(p.durationMs, s + 1000))
        val o = VOverlay(kind = VOverlay.Kind.Text, startMs = s, endMs = e, text = text, style = TextStyle(strokeWidth = 8f), lane = freeLane(p, s, e, setOf(VOverlay.Kind.Text)))
        edit(false) { it.copy(overlays = it.overlays + o) }
        _ui.update { it.copy(sel = Sel.Overlay(o.id), panel = Panel.TextEdit) }
    }

    fun addSticker(emoji: String) {
        val p = _ui.value.project
        val s = _ui.value.positionMs
        val e = s + 3000
        val o = VOverlay(kind = VOverlay.Kind.Sticker, startMs = s, endMs = e, text = emoji, animIn = Anim(AnimKind.Pop, 400), lane = freeLane(p, s, e, setOf(VOverlay.Kind.Sticker, VOverlay.Kind.Image)))
        edit(false) { it.copy(overlays = it.overlays + o) }
        _ui.update { it.copy(sel = Sel.Overlay(o.id)) }
    }

    fun addImageOverlay(uri: Uri) {
        persist(uri)
        val p = _ui.value.project
        val s = _ui.value.positionMs
        val e = s + 4000
        val o = VOverlay(kind = VOverlay.Kind.Image, startMs = s, endMs = e, uri = uri.toString(), lane = freeLane(p, s, e, setOf(VOverlay.Kind.Sticker, VOverlay.Kind.Image)))
        edit(false) { it.copy(overlays = it.overlays + o) }
        _ui.update { it.copy(sel = Sel.Overlay(o.id)) }
    }

    // ---------------------------------------------------------------- áudio

    fun addAudio(uri: Uri, kind: VAudio.Kind) {
        viewModelScope.launch {
            persist(uri)
            val m = withContext(Dispatchers.IO) { runCatching { MediaProbe.probe(getApplication(), uri) }.getOrNull() } ?: return@launch
            val p = _ui.value.project
            val start = _ui.value.positionMs
            var lane = 0
            while (p.audios.any { it.lane == lane && it.startMs < start + m.durationMs && start < it.endMs }) lane++
            val a = VAudio(
                uri = uri.toString(), name = m.name.substringBeforeLast('.'), startMs = start, srcStartMs = 0,
                srcEndMs = minOf(m.durationMs, maxOf(1000L, p.durationMs - start)), fileDurationMs = m.durationMs, kind = kind, lane = lane,
                volume = if (kind == VAudio.Kind.Music) 0.6f else 1f,
            )
            edit(false) { it.copy(audios = it.audios + a) }
            _ui.update { it.copy(sel = Sel.Audio(a.id)) }
        }
    }

    // ---------------------------------------------------------------- legendas automáticas

    /** Transcreve a fala de todos os clipes (IA no aparelho) e cria um texto por frase. */
    fun autoCaptions(style: TextStyle) {
        val p = _ui.value.project
        val model = runCatching { WhisperModel.valueOf(c.prefs.whisperModel) }.getOrDefault(WhisperModel.Small)
        val pick = listOf(model, WhisperModel.Small, WhisperModel.Base, WhisperModel.Turbo).firstOrNull { c.models.isReady(it) }
        viewModelScope.launch {
            val m = pick ?: run {
                _ui.update { it.copy(busy = Busy("Baixando modelo de fala", 0f)) }
                val ok = runCatching { c.models.download(WhisperModel.Small) { pr -> _ui.update { it.copy(busy = Busy("Baixando modelo de fala", pr)) } } }.isSuccess
                if (!ok || !c.models.isReady(WhisperModel.Small)) {
                    _ui.update { it.copy(busy = null, message = "Não consegui baixar o modelo de fala. Verifique a internet.") }
                    return@launch
                }
                WhisperModel.Small
            }
            val starts = p.clipStarts()
            val captions = mutableListOf<VOverlay>()
            val tr = Transcriber(getApplication())
            try {
                p.clips.forEachIndexed { i, cl ->
                    if (cl.isImage || !cl.hasAudio || cl.volume <= 0f) return@forEachIndexed
                    val media = withContext(Dispatchers.IO) { MediaProbe.probe(getApplication(), Uri.parse(cl.uri)) }
                    val res = tr.run(media, CleanSettings(), TrimRange(cl.srcStartMs, cl.srcEndMs), m, c.models.file(m), "auto") { label, pr ->
                        _ui.update { it.copy(busy = Busy("$label · clipe ${i + 1}/${p.clips.size}", pr)) }
                    }
                    val doc = com.soundless.app.core.SubtitleDoc(res.words, language = res.language)
                    doc.cues().forEach { cue ->
                        val ws = cue.wordIdx.map { doc.words[it] }
                        val s = starts[i] + ((ws.first().startMs - cl.srcStartMs) / cl.speed).toLong()
                        val e = starts[i] + ((ws.last().endMs - cl.srcStartMs) / cl.speed).toLong() + 120
                        captions += VOverlay(
                            kind = VOverlay.Kind.Text, startMs = s.coerceAtLeast(starts[i]), endMs = e.coerceAtMost(starts[i] + cl.durationMs),
                            text = ws.joinToString(" ") { it.text.trim() }, style = style, x = 0.5f, y = 0.78f,
                            animIn = Anim(AnimKind.Pop, 180), caption = true, lane = 0,
                        )
                    }
                }
            } catch (e: Throwable) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    ErrorLog.record("Legendas automáticas (editor de vídeo)", e)
                    _ui.update { it.copy(busy = null, message = "Falha ao gerar legendas: ${e.message}") }
                }
                return@launch
            }
            _ui.update { it.copy(busy = null) }
            if (captions.isEmpty()) {
                _ui.update { it.copy(message = "Nenhuma fala encontrada nos clipes.") }
                return@launch
            }
            // legendas ficam numa faixa própria, acima dos outros textos
            edit(false) { pr ->
                val others = pr.overlays.filter { !it.caption }.map { if (it.kind == VOverlay.Kind.Text) it.copy(lane = it.lane + 1) else it }
                pr.copy(overlays = others + captions)
            }
            _ui.update { it.copy(message = "${captions.size} legendas criadas. Toque numa para editar.") }
        }
    }

    fun styleAllCaptions(style: TextStyle) = edit { p -> p.copy(overlays = p.overlays.map { if (it.caption) it.copy(style = style) else it }) }

    fun removeCaptions() = edit { p -> p.copy(overlays = p.overlays.filter { !it.caption }) }

    // ---------------------------------------------------------------- exportar

    private var transformer: Transformer? = null

    fun export(height: Int) {
        val p = _ui.value.project
        if (p.clips.isEmpty()) return
        current?.pause()
        val ctx = getApplication<Application>()
        val out = File(ctx.cacheDir, "export_${System.currentTimeMillis()}.mp4")
        val comp: Composition = runCatching { factory.build(p, LiveProject(p), height, HashMap(stabPaths)) }.getOrElse { e ->
            ErrorLog.record("Exportar vídeo (montar)", e)
            _ui.update { it.copy(message = "Não deu para exportar: ${e.message}") }
            return
        }
        _ui.update { it.copy(busy = Busy("Exportando ${height}p", 0f), exportDone = null) }
        val t = Transformer.Builder(ctx)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setLooper(Looper.getMainLooper())
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    transformer = null
                    viewModelScope.launch {
                        val saved = withContext(Dispatchers.IO) { runCatching { Publisher.publish(ctx, out, "video/mp4") }.getOrNull() }
                        out.delete()
                        _ui.update { it.copy(busy = null, exportDone = if (saved != null) "Vídeo salvo na galeria (Filmes/Soundless)." else "Exportado, mas não consegui salvar na galeria.") }
                    }
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    transformer = null
                    out.delete()
                    ErrorLog.record("Exportar vídeo", exportException, "Clipes ${p.clips.size} · ${height}p · ${exportException.errorCodeName}")
                    _ui.update { it.copy(busy = null, message = "A exportação falhou (${exportException.errorCodeName}). O motivo ficou no registro de erros.") }
                }
            })
            .build()
        transformer = t
        runCatching { t.start(comp, out.absolutePath) }.onFailure { e ->
            ErrorLog.record("Exportar vídeo (iniciar)", e)
            _ui.update { it.copy(busy = null, message = "Não deu para exportar: ${e.message}") }
            return
        }
        viewModelScope.launch {
            val holder = ProgressHolder()
            while (transformer === t) {
                if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    _ui.update { it.copy(busy = Busy("Exportando ${height}p", holder.progress / 100f)) }
                }
                delay(250)
            }
        }
    }

    fun cancelExport() {
        transformer?.cancel()
        transformer = null
        _ui.update { it.copy(busy = null) }
    }

    fun clearExportDone() = _ui.update { it.copy(exportDone = null) }

    override fun onCleared() {
        transformer?.cancel()
        current?.release()
        current = null
    }
}
