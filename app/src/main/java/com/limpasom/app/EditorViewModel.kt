package com.limpasom.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.limpasom.app.audio.CleanSettings
import com.limpasom.app.audio.LiveSettings
import com.limpasom.app.audio.Meters
import com.limpasom.app.audio.Preset
import com.limpasom.app.audio.Presets
import com.limpasom.app.media.ExportState
import com.limpasom.app.media.Exporter
import com.limpasom.app.media.MediaInfo
import com.limpasom.app.media.MediaProbe
import com.limpasom.app.media.PreviewPlayer
import com.limpasom.app.media.WaveformExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Home : Screen
    data object Loading : Screen
    data class Editor(val media: MediaInfo) : Screen
}

@UnstableApi
class EditorViewModel(app: Application) : AndroidViewModel(app) {
    val live = LiveSettings()
    val meters = Meters()
    val player: ExoPlayer = PreviewPlayer.create(app, live, meters)
    private val exporter = Exporter(app)

    private val _screen = MutableStateFlow<Screen>(Screen.Home)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val _settings = MutableStateFlow(live.value)
    val settings: StateFlow<CleanSettings> = _settings.asStateFlow()

    /** Nome do preset ativo, ou null quando o usuário mexeu em algo ("Personalizado"). */
    private val _preset = MutableStateFlow<String?>(Presets.first().name)
    val preset: StateFlow<String?> = _preset.asStateFlow()

    private val _original = MutableStateFlow(false)
    val original: StateFlow<Boolean> = _original.asStateFlow()

    private val _peaks = MutableStateFlow<FloatArray?>(null)
    val peaks: StateFlow<FloatArray?> = _peaks.asStateFlow()

    private val _export = MutableStateFlow<ExportState>(ExportState.Idle)
    val export: StateFlow<ExportState> = _export.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var waveJob: Job? = null

    fun open(uri: Uri) {
        _screen.value = Screen.Loading
        viewModelScope.launch {
            val info = runCatching { withContext(Dispatchers.IO) { MediaProbe.probe(getApplication(), uri) } }
            info.onFailure {
                _error.value = it.message ?: "Não foi possível abrir este arquivo."
                _screen.value = Screen.Home
            }
            info.onSuccess { media ->
                _peaks.value = null
                PreviewPlayer.load(player, media.uri)
                _screen.value = Screen.Editor(media)
                waveJob?.cancel()
                waveJob = launch {
                    _peaks.value = runCatching {
                        WaveformExtractor.extract(getApplication(), media.uri, media.durationMs)
                    }.getOrElse { FloatArray(1) }
                }
            }
        }
    }

    fun close() {
        player.stop()
        player.clearMediaItems()
        waveJob?.cancel()
        _export.value = ExportState.Idle
        _screen.value = Screen.Home
    }

    fun update(transform: (CleanSettings) -> CleanSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        live.value = next
        _preset.value = Presets.firstOrNull { it.settings == next }?.name
    }

    fun applyPreset(p: Preset) {
        _settings.value = p.settings
        live.value = p.settings
        _preset.value = p.name
    }

    fun setOriginal(on: Boolean) {
        _original.value = on
        live.compareOriginal = on
    }

    fun togglePlay() {
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        player.playWhenReady = !player.playWhenReady
    }

    fun seekFraction(f: Float) {
        val d = player.duration
        if (d > 0) player.seekTo((d * f).toLong())
    }

    fun toggleLoop() {
        player.repeatMode = if (player.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
    }

    fun startExport(audioOnly: Boolean) {
        val media = (screen.value as? Screen.Editor)?.media ?: return
        player.pause()
        exporter.start(media, _settings.value, audioOnly) { _export.value = it }
    }

    fun cancelExport() {
        exporter.cancel()
        _export.value = ExportState.Idle
    }

    fun dismissExport() { _export.value = ExportState.Idle }
    fun clearError() { _error.value = null }

    override fun onCleared() {
        exporter.cancel()
        player.release()
    }
}
