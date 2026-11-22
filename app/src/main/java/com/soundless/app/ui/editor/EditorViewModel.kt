package com.soundless.app.ui.editor

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.soundless.app.SoundlessApp
import com.soundless.app.core.Analysis
import com.soundless.app.core.CleanSettings
import com.soundless.app.core.ExportFormat
import com.soundless.app.core.ExportOptions
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.Monitor
import com.soundless.app.core.Preset
import com.soundless.app.core.RenderRequest
import com.soundless.app.core.TrimRange
import com.soundless.app.data.Project
import com.soundless.app.engine.LiveState
import com.soundless.app.media.Analyzer
import com.soundless.app.media.MediaProbe
import com.soundless.app.media.PreviewPlayer
import com.soundless.app.media.WaveformExtractor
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

/** Estado da análise (loudness e silêncios) do resultado atual. */
sealed interface AnalysisState {
    data object None : AnalysisState
    data class Running(val progress: Float) : AnalysisState
    data class Ready(val analysis: Analysis, val stale: Boolean) : AnalysisState
    data class Failed(val message: String) : AnalysisState
}

data class EditorUi(
    val media: MediaInfo? = null,
    val loading: Boolean = false,
    val settings: CleanSettings = CleanSettings(),
    val presetId: String? = null,
    val monitor: Monitor = Monitor.Processed,
    val trim: TrimRange = TrimRange(),
    val loop: Boolean = true,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val peaks: FloatArray? = null,
    val analysis: AnalysisState = AnalysisState.None,
    val export: ExportOptions = ExportOptions(),
    val spectrogram: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (other !is EditorUi) return false
        return media == other.media && loading == other.loading && settings == other.settings &&
            presetId == other.presetId && monitor == other.monitor && trim == other.trim && loop == other.loop &&
            canUndo == other.canUndo && canRedo == other.canRedo && peaks === other.peaks &&
            analysis == other.analysis && export == other.export && spectrogram == other.spectrogram
    }

    override fun hashCode() = settings.hashCode() * 31 + trim.hashCode()
}

@UnstableApi
class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as SoundlessApp).container
    val live = LiveState(c.presets.defaultPreset().settings, live = true)
    val player: ExoPlayer = PreviewPlayer.create(app, live)
    val presets = c.presets

    private val _ui = MutableStateFlow(
        EditorUi(
            settings = live.settings,
            presetId = c.presets.defaultId,
            export = c.prefs.exportDefaults,
            loop = c.prefs.loopPreview,
            spectrogram = c.prefs.showSpectrogram,
        ),
    )
    val ui: StateFlow<EditorUi> = _ui.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    // histórico de ajustes (desfazer/refazer), com agrupamento de gestos contínuos
    private val undo = ArrayDeque<Pair<CleanSettings, String?>>()
    private val redo = ArrayDeque<Pair<CleanSettings, String?>>()
    private var lastPushAt = 0L

    private var waveJob: Job? = null
    private var analysisJob: Job? = null
    private var saveJob: Job? = null

    init {
        live.spectrumEnabled = _ui.value.spectrogram
        // vigia o fim do trecho para repetir (loop) ou parar
        viewModelScope.launch {
            while (isActive) {
                delay(25)
                val u = _ui.value
                val media = u.media ?: continue
                if (!player.isPlaying) continue
                val end = u.trim.end(media.durationMs)
                if (player.currentPosition >= end - 15) {
                    if (u.loop) player.seekTo(u.trim.startMs) else { player.pause(); player.seekTo(u.trim.startMs) }
                } else if (player.currentPosition < u.trim.startMs - 50) {
                    player.seekTo(u.trim.startMs)
                }
            }
        }
    }

    // ---------- abrir / fechar ----------

    fun open(uri: Uri, onOpened: () -> Unit = {}, onError: (String) -> Unit = {}) {
        _ui.update { it.copy(loading = true) }
        viewModelScope.launch {
            val probed = runCatching { withContext(Dispatchers.IO) { MediaProbe.probe(getApplication(), uri) } }
            probed.onFailure {
                _ui.update { u -> u.copy(loading = false) }
                onError(it.message ?: "Não foi possível abrir este arquivo.")
            }
            probed.onSuccess { media ->
                val saved = c.projects.get(uri)
                val settings = saved?.settings ?: c.presets.defaultPreset().settings
                undo.clear(); redo.clear()
                live.settings = settings
                live.monitor = Monitor.Processed
                live.specIn.clear(); live.specOut.clear()
                _ui.update {
                    it.copy(
                        media = media, loading = false, settings = settings,
                        presetId = saved?.presetId ?: if (saved == null) c.presets.defaultId else null,
                        monitor = Monitor.Processed, trim = saved?.trim ?: TrimRange(),
                        peaks = null, analysis = AnalysisState.None, canUndo = false, canRedo = false,
                    )
                }
                PreviewPlayer.load(player, media.uri)
                _ui.value.trim.startMs.takeIf { it > 0 }?.let { player.seekTo(it) }
                saveProject()
                onOpened()
                waveJob?.cancel()
                waveJob = launch {
                    val peaks = runCatching { WaveformExtractor.extract(getApplication(), media.uri, media.durationMs) }.getOrElse { FloatArray(1) }
                    _ui.update { it.copy(peaks = peaks) }
                }
            }
        }
    }

    fun close() {
        saveProjectNow()
        player.stop()
        player.clearMediaItems()
        waveJob?.cancel(); analysisJob?.cancel()
        _ui.update { it.copy(media = null, peaks = null, analysis = AnalysisState.None) }
    }

    // ---------- ajustes ----------

    fun update(transform: (CleanSettings) -> CleanSettings) {
        val cur = _ui.value
        val next = transform(cur.settings)
        if (next == cur.settings) return
        val now = System.currentTimeMillis()
        if (now - lastPushAt > 700) { // um gesto contínuo vira um único passo de desfazer
            undo.addLast(cur.settings to cur.presetId)
            if (undo.size > 100) undo.removeFirst()
            redo.clear()
        }
        lastPushAt = now
        commit(next, c.presets.all.firstOrNull { it.settings == next }?.id)
    }

    private fun commit(s: CleanSettings, presetId: String?) {
        live.settings = s
        _ui.update {
            it.copy(
                settings = s, presetId = presetId, canUndo = undo.isNotEmpty(), canRedo = redo.isNotEmpty(),
                analysis = (it.analysis as? AnalysisState.Ready)?.copy(stale = true) ?: it.analysis,
            )
        }
        saveProject()
    }

    fun undo() {
        val prev = undo.removeLastOrNull() ?: return
        redo.addLast(_ui.value.settings to _ui.value.presetId)
        lastPushAt = 0
        commit(prev.first, prev.second)
    }

    fun redo() {
        val next = redo.removeLastOrNull() ?: return
        undo.addLast(_ui.value.settings to _ui.value.presetId)
        lastPushAt = 0
        commit(next.first, next.second)
    }

    fun applyPreset(p: Preset) {
        val cur = _ui.value
        if (cur.settings != p.settings) {
            undo.addLast(cur.settings to cur.presetId)
            redo.clear()
        }
        lastPushAt = 0
        commit(p.settings, p.id)
    }

    fun savePreset(name: String): Preset {
        val p = c.presets.save(name, _ui.value.settings)
        _ui.update { it.copy(presetId = p.id) }
        return p
    }

    fun overwritePreset(id: String) {
        c.presets.update(id, settings = _ui.value.settings)
        _ui.update { it.copy(presetId = id) }
    }

    fun renamePreset(id: String, name: String) = c.presets.update(id, name = name)
    fun deletePreset(id: String) {
        c.presets.delete(id)
        if (_ui.value.presetId == id) _ui.update { it.copy(presetId = null) }
    }
    fun setDefaultPreset(id: String) { c.presets.defaultId = id }

    // ---------- monitoração ----------

    fun setMonitor(m: Monitor) {
        live.monitor = m
        _ui.update { it.copy(monitor = m) }
    }

    fun toggleSpectrogram() {
        val on = !_ui.value.spectrogram
        live.spectrumEnabled = on
        c.prefs.showSpectrogram = on
        _ui.update { it.copy(spectrogram = on) }
    }

    // ---------- transporte e corte ----------

    fun togglePlay() {
        val u = _ui.value
        val media = u.media ?: return
        if (player.isPlaying) { player.pause(); return }
        if (player.playbackState == Player.STATE_ENDED || player.currentPosition >= u.trim.end(media.durationMs) - 30) {
            player.seekTo(u.trim.startMs)
        }
        player.play()
    }

    fun seekTo(ms: Long) {
        val u = _ui.value
        val media = u.media ?: return
        player.seekTo(ms.coerceIn(0, media.durationMs))
    }

    fun nudge(deltaMs: Long) = seekTo(player.currentPosition + deltaMs)

    fun toggleLoop() {
        val on = !_ui.value.loop
        c.prefs.loopPreview = on
        _ui.update { it.copy(loop = on) }
    }

    fun setTrim(startMs: Long, endMs: Long?) {
        val media = _ui.value.media ?: return
        val minLen = 500L
        val s = startMs.coerceIn(0, media.durationMs - minLen)
        val e = endMs?.coerceIn(s + minLen, media.durationMs)?.takeIf { it < media.durationMs - 5 }
        _ui.update {
            it.copy(
                trim = TrimRange(s, e),
                analysis = (it.analysis as? AnalysisState.Ready)?.copy(stale = true) ?: it.analysis,
            )
        }
        saveProject()
    }

    fun markIn() {
        val u = _ui.value
        setTrim(player.currentPosition, u.trim.endMs)
    }

    fun markOut() {
        val u = _ui.value
        setTrim(u.trim.startMs, player.currentPosition)
    }

    fun clearTrim() = setTrim(0, null)

    // ---------- análise ----------

    fun analyze() {
        val u = _ui.value
        val media = u.media ?: return
        analysisJob?.cancel()
        _ui.update { it.copy(analysis = AnalysisState.Running(0f)) }
        analysisJob = viewModelScope.launch {
            runCatching {
                Analyzer.analyze(getApplication(), media, u.settings, u.trim) { p ->
                    _ui.update { it.copy(analysis = AnalysisState.Running(p)) }
                }
            }.onSuccess { a ->
                _ui.update { it.copy(analysis = AnalysisState.Ready(a, stale = false)) }
            }.onFailure { e ->
                if (e !is kotlinx.coroutines.CancellationException) {
                    _ui.update { it.copy(analysis = AnalysisState.Failed(e.message ?: "Falha na análise")) }
                }
            }
        }
    }

    fun cancelAnalysis() {
        analysisJob?.cancel()
        _ui.update { it.copy(analysis = AnalysisState.None) }
    }

    // ---------- exportação ----------

    fun setExportOptions(o: ExportOptions) {
        c.prefs.exportDefaults = o
        _ui.update { it.copy(export = o) }
    }

    /** Coloca a exportação na fila. Retorna o id do trabalho. */
    fun export(subtitles: com.soundless.app.core.SubtitleDoc? = null, burn: Boolean = false, srt: Boolean = false): String? {
        val u = _ui.value
        val media = u.media ?: return null
        player.pause()
        val opts = if (!media.hasVideo && u.export.format.needsVideo) u.export.copy(format = ExportFormat.M4a) else u.export
        val preset = c.presets.all.firstOrNull { it.id == u.presetId }?.name
        val subs = subtitles?.takeIf { !it.isEmpty }
        return c.exportQueue.enqueue(
            listOf(RenderRequest(media, u.settings, opts, u.trim, preset, subs, burn && subs != null && media.hasVideo, srt && subs != null)),
        ).first()
    }

    // ---------- persistência do projeto ----------

    private fun saveProject() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch { delay(800); saveProjectNow() }
    }

    private fun saveProjectNow() {
        val u = _ui.value
        val m = u.media ?: return
        c.projects.upsert(Project(m.uri, m.name, m.durationMs, m.hasVideo, System.currentTimeMillis(), u.settings, u.presetId, u.trim))
    }

    fun reportError(msg: String) { _error.value = msg }
    fun clearError() { _error.value = null }

    override fun onCleared() {
        saveProjectNow()
        player.release()
    }
}
