package com.soundless.app.ui.editor

import android.app.Application
import com.soundless.app.data.Imports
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
import com.soundless.app.core.remapped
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
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Estado da análise (loudness e silêncios) do resultado atual. */
sealed interface AnalysisState {
    data object None : AnalysisState
    data class Running(val progress: Float) : AnalysisState
    data class Ready(val analysis: Analysis, val stale: Boolean) : AnalysisState
    data class Failed(val message: String) : AnalysisState
}

/** Detecção de rosto para o enquadramento e o zoom. */
sealed interface FaceState {
    data object None : FaceState
    data class Running(val progress: Float) : FaceState
    data class Ready(val found: Boolean) : FaceState
}

/** Resultado dos cortes inteligentes, recalculado a cada mudança. */
data class CutsState(
    /** Trechos que ficam (null = sem cortes). */
    val keep: List<LongRange>? = null,
    /** Trechos removidos (para a prévia). */
    val gaps: List<LongRange> = emptyList(),
    /** Cortes automáticos na linha do tempo, com os que o usuário manteve. */
    val marks: List<com.soundless.app.core.CutMark> = emptyList(),
    /** Vícios, repetições e sons encontrados (cortados ou mantidos). */
    val found: List<com.soundless.app.core.Disfluency> = emptyList(),
    val removedMs: Long = 0,
    /** Duração final. */
    val finalMs: Long = 0,
    /** O corte de pausas precisa da análise do áudio. */
    val waitingAnalysis: Boolean = false,
    /** Vícios/repetições precisam das legendas (transcrição). */
    val needsTranscript: Boolean = false,
    val face: FaceState = FaceState.None,
    /** Estabilizando (progresso) ou null. */
    val stabProgress: Float? = null,
)

data class MontageWork(val label: String, val progress: Float)

data class EditorUi(
    val media: MediaInfo? = null,
    val loading: Boolean = false,
    /** Texto mostrado enquanto abre (ex.: "Preparando arquivo… 40%"). */
    val loadingLabel: String = "Abrindo arquivo…",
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
    val edit: com.soundless.app.core.VideoEdit = com.soundless.app.core.VideoEdit(),
    val music: com.soundless.app.core.MusicSettings = com.soundless.app.core.MusicSettings(),
    val cuts: CutsState = CutsState(),
    val noiseLearned: Boolean = false,
    val learningNoise: Boolean = false,
    /** Vários clipes juntos (null = um arquivo só). */
    val montage: com.soundless.app.core.Montage? = null,
    /** Juntando os clipes num arquivo (rótulo e progresso). */
    val montageWork: MontageWork? = null,
    /** Trechos de clipes novos que ainda precisam de legenda (o resto foi aproveitado). */
    val pendingTranscribe: List<LongRange> = emptyList(),
) {
    override fun equals(other: Any?): Boolean {
        if (other !is EditorUi) return false
        return media == other.media && loading == other.loading && settings == other.settings &&
            presetId == other.presetId && monitor == other.monitor && trim == other.trim && loop == other.loop &&
            canUndo == other.canUndo && canRedo == other.canRedo && peaks === other.peaks &&
            analysis == other.analysis && export == other.export && spectrogram == other.spectrogram &&
            edit == other.edit && music == other.music && cuts == other.cuts &&
            noiseLearned == other.noiseLearned && learningNoise == other.learningNoise &&
            montage == other.montage && montageWork == other.montageWork && pendingTranscribe == other.pendingTranscribe
    }

    override fun hashCode() = settings.hashCode() * 31 + trim.hashCode()
}

@UnstableApi
class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as SoundlessApp).container
    val live = LiveState(c.presets.defaultPreset().settings, live = true)
    /** O player pode ser trocado por um novo (para sair de um erro ou desligar efeitos de vídeo). */
    private val _player = MutableStateFlow(PreviewPlayer.create(app, live))
    val playerFlow: StateFlow<ExoPlayer> = _player.asStateFlow()
    val player: ExoPlayer get() = _player.value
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
    /** Estado da edição que o desfazer/refazer guarda: som, cortes, clipes, início/fim e música. */
    private data class Snap(
        val settings: CleanSettings, val presetId: String?, val edit: com.soundless.app.core.VideoEdit,
        val montage: com.soundless.app.core.Montage, val hadMontage: Boolean, val trim: TrimRange,
        val music: com.soundless.app.core.MusicSettings,
    )
    private val undo = ArrayDeque<Snap>()
    private val redo = ArrayDeque<Snap>()
    private var lastPushAt = 0L
    private var lastPushKind = ""
    private var restoring = false

    private var waveJob: Job? = null
    private var analysisJob: Job? = null
    private var saveJob: Job? = null

    // recuperação automática: um erro do decodificador (comum quando o aparelho
    // disputa decodificadores) não pode deixar a prévia parada para sempre
    private val errorTimes = ArrayDeque<Long>()

    private var lastErrorPos = -1L

    private val recovery = object : Player.Listener {
        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            val media = _ui.value.media
            val pos = livePos
            val wasPlaying = livePlaying
            com.soundless.app.data.ErrorLog.record("Prévia parou", error, playerDetail(error, pos, wasPlaying))
            val now = android.os.SystemClock.elapsedRealtime()
            while (errorTimes.isNotEmpty() && now - errorTimes.first() > 20_000) errorTimes.removeFirst()
            errorTimes.addLast(now)
            if (media == null) return
            if (errorTimes.size > 4) {
                _error.value = "A prévia parou (${error.errorCodeName}). O motivo ficou salvo em Configurações › Registro de erros."
                return
            }
            // erro sempre no mesmo ponto: provavelmente um pedaço danificado do arquivo, pula ele
            val samePlace = lastErrorPos >= 0 && kotlin.math.abs(pos - lastErrorPos) < 1500
            lastErrorPos = pos
            val resumeAt = if (samePlace) (pos + 700).coerceAtMost(media.durationMs) else pos
            viewModelScope.launch {
                delay(250)
                if (effectsOn) {
                    // efeitos de vídeo na prévia são o suspeito: player novo, sem eles
                    effectsBroken = true
                    effectsOn = false
                    effectsFrame = null
                    previewMotion = null
                    previewFlash = null
                    rebuildPlayer(null, media, resumeAt, wasPlaying)
                    _error.value = "Os efeitos de vídeo não rodam na prévia deste aparelho. A exportação sai com eles."
                } else {
                    // player novo: cadeia de áudio e decodificadores zerados
                    rebuildPlayer(null, media, resumeAt, wasPlaying)
                }
            }
        }
    }

    /** Detalhes do erro da prévia para o registro: código, arquivo, decodificador e estado do editor. */
    private fun playerDetail(error: androidx.media3.common.PlaybackException, pos: Long, playing: Boolean): String = buildString {
        val u = _ui.value
        val m = u.media
        append("Código: ").append(error.errorCodeName).append(" (").append(error.errorCode).append(")\n")
        (error as? androidx.media3.exoplayer.ExoPlaybackException)?.let { e ->
            val type = when (e.type) {
                androidx.media3.exoplayer.ExoPlaybackException.TYPE_SOURCE -> "leitura do arquivo"
                androidx.media3.exoplayer.ExoPlaybackException.TYPE_RENDERER -> "decodificação/saída"
                androidx.media3.exoplayer.ExoPlaybackException.TYPE_REMOTE -> "remoto"
                else -> "inesperado"
            }
            append("Tipo: ").append(type)
            e.rendererName?.let { append(" · componente: ").append(it) }
            e.rendererFormat?.let { f ->
                append("\nFormato: ").append(f.sampleMimeType ?: "?")
                f.codecs?.let { append(" (").append(it).append(")") }
                if (f.width > 0) append(" ").append(f.width).append("x").append(f.height)
                if (f.sampleRate > 0) append(" ").append(f.sampleRate).append(" Hz")
                if (f.channelCount > 0) append(" ").append(f.channelCount).append(" canais")
            }
            append('\n')
        }
        // decodificador exato que falhou
        var c: Throwable? = error
        while (c != null) {
            when (c) {
                is androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException ->
                    append("Decodificador: ").append(c.codecInfo?.name ?: "?").append(" · ").append(c.diagnosticInfo ?: "").append('\n')
                is androidx.media3.exoplayer.mediacodec.MediaCodecRenderer.DecoderInitializationException ->
                    append("Falha ao iniciar decodificador ").append(c.codecInfo?.name ?: "?").append(" para ").append(c.mimeType).append(" · ").append(c.diagnosticInfo ?: "").append('\n')
                is androidx.media3.exoplayer.audio.AudioSink.InitializationException ->
                    append("Saída de áudio não iniciou (estado ").append(c.audioTrackState).append(") formato ").append(c.format).append('\n')
                is androidx.media3.exoplayer.audio.AudioSink.WriteException ->
                    append("Falha ao escrever áudio (código ").append(c.errorCode).append(")\n")
                is androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException ->
                    append("Formato de áudio não suportado pela cadeia: ").append(c.inputAudioFormat).append('\n')
            }
            c = c.cause
        }
        if (m != null) {
            append("Arquivo: ").append(m.name).append(" · ").append(m.durationMs / 1000.0).append(" s · ")
            if (m.hasVideo) append(m.width).append("x").append(m.height).append(" rot ").append(m.rotation).append(" · ")
            append(m.sampleRate).append(" Hz ").append(m.channels).append(" canais · ").append(m.sizeBytes / 1024).append(" KB\n")
        }
        append("Posição: ").append(pos / 1000.0).append(" s · tocando: ").append(if (playing) "sim" else "não").append('\n')
        append("Motor: ").append(u.settings.engine.short)
        append(" · ruído aprendido: ").append(if (live.noiseProfile != null) "sim" else "não")
        append(" · efeitos de vídeo: ").append(if (effectsOn) "ligados" else "desligados")
        append(" · cortes: ").append(((u.cuts.keep?.size ?: 1) - 1).coerceAtLeast(0))
        append(" · música: ").append(if (u.music.enabled) "sim" else "não")
        live.engineError?.let { append("\nIA: ").append(it) }
    }

    /** Troca o player por um novo (o antigo é liberado). [effects] = efeitos de vídeo desde o início. */
    private fun rebuildPlayer(effects: List<androidx.media3.common.Effect>?, media: MediaInfo?, pos: Long, play: Boolean) {
        val old = player
        old.removeListener(recovery)
        val p = PreviewPlayer.create(getApplication(), live)
        p.addListener(recovery)
        if (effects != null) p.setVideoEffects(effects)
        _player.value = p
        if (media != null) {
            setSource(p, media)
            p.prepare()
            p.seekTo(pos)
            if (play) p.play()
        }
        runCatching { old.release() }
    }

    init {
        player.addListener(recovery)
        live.spectrumEnabled = _ui.value.spectrogram
        // vigia o fim do trecho para repetir (loop) ou parar
        viewModelScope.launch {
            while (isActive) {
                delay(15)
                livePos = player.currentPosition
                livePosAt = android.os.SystemClock.elapsedRealtime()
                livePlaying = player.isPlaying
                val u = _ui.value
                val media = u.media ?: continue
                if (!player.isPlaying) { musicPlayer?.takeIf { it.isPlaying }?.pause(); continue }
                val end = u.trim.end(media.durationMs)
                if (player.currentPosition >= end - 15) {
                    if (u.loop) player.seekTo(u.trim.startMs) else { player.pause(); player.seekTo(u.trim.startMs) }
                } else if (player.currentPosition < u.trim.startMs - 50) {
                    player.seekTo(u.trim.startMs)
                } else {
                    skipCutGaps()
                }
                syncMusic()
            }
        }
    }

    // ---------- abrir / fechar ----------

    fun open(uri: Uri, onOpened: () -> Unit = {}, onError: (String) -> Unit = {}) {
        _ui.update { it.copy(loading = true, loadingLabel = "Abrindo arquivo…") }
        viewModelScope.launch {
            // sem acesso (a permissão da galeria expirou, o arquivo foi apagado...): avisa em vez de travar
            val readable = runCatching {
                kotlinx.coroutines.withTimeout(8_000) {
                    withContext(Dispatchers.IO) { getApplication<Application>().contentResolver.openFileDescriptor(uri, "r")!!.close() }
                }
            }.isSuccess
            if (!readable) {
                _ui.update { u -> u.copy(loading = false) }
                onError(
                    if (c.projects.get(uri) != null) "Não tenho mais acesso a este arquivo. Abra o vídeo de novo em Vídeo: suas legendas e ajustes voltam junto."
                    else "Não consegui acessar este arquivo.",
                )
                return@launch
            }
            val probed = runCatching { kotlinx.coroutines.withTimeout(25_000) { withContext(Dispatchers.IO) { MediaProbe.probe(getApplication(), uri) } } }
            probed.onFailure {
                _ui.update { u -> u.copy(loading = false) }
                onError(if (it is kotlinx.coroutines.TimeoutCancellationException) "O arquivo demorou demais para abrir." else it.message ?: "Não foi possível abrir este arquivo.")
            }
            probed.onSuccess { probedMedia ->
                // o mesmo vídeo aberto por outro caminho: traz legendas e ajustes do projeto antigo
                var media = probedMedia
                val same = if (c.projects.get(uri) != null) null else c.projects.findSame(uri, media.sizeBytes, media.durationMs)
                    // projetos antigos (sem tamanho salvo): mesma duração e o antigo não abre mais
                    ?: c.projects.recent.value.firstOrNull { p ->
                        p.uri != uri && p.sizeBytes == 0L && p.hasVideo == media.hasVideo && kotlin.math.abs(p.durationMs - media.durationMs) < 150 &&
                            withContext(Dispatchers.IO) { runCatching { getApplication<Application>().contentResolver.openFileDescriptor(p.uri, "r")!!.close() }.isFailure }
                    }
                if (same != null) {
                    withContext(Dispatchers.IO) {
                        c.subtitles.load(same.uri)?.let { d -> if (c.subtitles.load(uri) == null) c.subtitles.save(uri, d) }
                    }
                    if (MediaProbe.friendlyName(same.name) == same.name) media = media.copy(name = same.name)
                    c.projects.upsert(same.copy(uri = uri, name = media.name, lastOpened = System.currentTimeMillis()))
                    c.projects.remove(same.uri)
                    Imports.forget(getApplication(), same.uri)
                }
                val saved = c.projects.get(uri)
                // nome dado pelo usuário vale sobre o nome do arquivo
                if (saved != null && saved.name.isNotBlank()) media = media.copy(name = saved.name)
                c.personMasks.attach(media)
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
                        edit = saved?.edit ?: com.soundless.app.core.VideoEdit(),
                        noiseLearned = saved?.noiseProfile != null, learningNoise = false,
                        music = saved?.music?.takeIf { m -> m.uri == null || canRead(m.uri) } ?: com.soundless.app.core.MusicSettings(),
                        cuts = CutsState(),
                        montage = c.montages.get(uri), montageWork = null, pendingTranscribe = emptyList(),
                    )
                }
                faceTrack = null
                denseTried = false
                faceJob?.cancel()
                doc = null
                live.noiseProfile = saved?.noiseProfile
                errorTimes.clear()
                lastErrorPos = -1
                // player limpo a cada vídeo: efeitos de vídeo do projeto anterior não "vazam"
                previewMotion = null
                previewFlash = null
                effectsFrame = null
                if (effectsOn) { rebuildPlayer(null, null, 0, false); effectsOn = false }
                // se o projeto já usa câmera virtual, liga os efeitos antes do primeiro prepare
                val savedEdit = saved?.edit
                if (media.hasVideo && !effectsBroken && savedEdit?.movesVideo == true) {
                    runCatching {
                        player.setVideoEffects(newPreviewEffects(media, savedEdit.frame, null))
                        effectsOn = true
                        effectsFrame = savedEdit.frame
                    }
                }
                loadAi(media)
                setSource(player, media)
                player.prepare()
                loadMusicPreview()
                _ui.value.trim.startMs.takeIf { it > 0 }?.let { player.seekTo(it) }
                saveProject()
                recompute()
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
        musicPlayer?.stop()
        player.stop()
        player.clearMediaItems()
        waveJob?.cancel(); analysisJob?.cancel()
        montageJob?.cancel()
        _ui.update { it.copy(media = null, peaks = null, analysis = AnalysisState.None, montage = null, montageWork = null, pendingTranscribe = emptyList()) }
    }

    // ---------- ajustes ----------

    fun update(transform: (CleanSettings) -> CleanSettings) {
        val cur = _ui.value
        val next = transform(cur.settings)
        if (next == cur.settings) return
        pushUndo("audio")
        commit(next, c.presets.all.firstOrNull { it.settings == next }?.id)
    }

    private fun snap(): Snap? {
        val u = _ui.value
        val m = u.media ?: return null
        return Snap(u.settings, u.presetId, u.edit, u.montage ?: single(m, u.trim), u.montage != null, u.trim, u.music)
    }

    /** Guarda o estado antes de uma mudança. Um gesto contínuo do mesmo tipo vira um passo só. */
    private fun pushUndo(kind: String, group: Boolean = true) {
        if (restoring) return
        val now = System.currentTimeMillis()
        if (group && kind == lastPushKind && now - lastPushAt < 700) { lastPushAt = now; return }
        val s = snap() ?: return
        undo.addLast(s)
        if (undo.size > 100) undo.removeFirst()
        redo.clear()
        lastPushAt = now
        lastPushKind = kind
        _ui.update { it.copy(canUndo = true, canRedo = false) }
    }

    private fun restore(s: Snap) {
        val m = _ui.value.media ?: return
        lastPushAt = 0
        val cur = _ui.value.montage ?: single(m, _ui.value.trim)
        // o arquivo atual serve para o estado guardado? (excluir/aparar/dividir não mudam o arquivo)
        val sameFile = cur.sameFileAs(s.montage)
        restoring = true
        try {
            live.settings = s.settings
            val musicChanged = s.music.uri != _ui.value.music.uri
            _ui.update {
                it.copy(
                    settings = s.settings, presetId = s.presetId, edit = s.edit, trim = s.trim, music = s.music,
                    montage = if (sameFile) (if (s.hadMontage) s.montage else null) else it.montage,
                    canUndo = undo.isNotEmpty(), canRedo = redo.isNotEmpty(),
                    analysis = (it.analysis as? AnalysisState.Ready)?.copy(stale = true) ?: it.analysis,
                )
            }
            if (sameFile) { if (s.hadMontage) c.montages.put(m.uri, s.montage) else c.montages.remove(m.uri) }
            if (musicChanged) { if (s.music.uri != null) loadMusicPreview() else musicPlayer?.stop() }
            saveProject()
            scheduleRecompute(0)
            if (!sameFile) rebuild(s.montage, "Desfazendo")
        } finally {
            restoring = false
        }
    }

    private fun commit(s: CleanSettings, presetId: String?) {
        live.settings = s
        _ui.update {
            it.copy(
                settings = s, presetId = presetId,
                analysis = (it.analysis as? AnalysisState.Ready)?.copy(stale = true) ?: it.analysis,
            )
        }
        saveProject()
    }

    fun undo() {
        if (_ui.value.montageWork != null) return
        val prev = undo.removeLastOrNull() ?: return
        snap()?.let { redo.addLast(it) }
        restore(prev)
    }

    fun redo() {
        if (_ui.value.montageWork != null) return
        val next = redo.removeLastOrNull() ?: return
        snap()?.let { undo.addLast(it) }
        restore(next)
    }

    /** [keepMix]: modelos por tipo de ruído só mexem na limpeza, não no mixer. */
    fun applyPreset(p: Preset, keepMix: Boolean = false) {
        val cur = _ui.value
        if (cur.settings != p.settings) pushUndo("preset", group = false)
        // o ruído específico aprendido é do vídeo, não do modelo: continua ligado
        val next = p.settings.copy(profileReduction = cur.settings.profileReduction)
        commit(if (keepMix) next.withMixFrom(cur.settings) else next, p.id)
    }

    // ---------- ruído específico (aprendido) ----------

    /**
     * Aprende o ruído a partir de ~2,5 s em volta do cursor (deve ser um trecho SÓ com o
     * barulho, sem fala) e liga a remoção dele.
     */
    fun learnNoise() {
        val u = _ui.value
        val media = u.media ?: return
        val pos = player.currentPosition.coerceIn(0, media.durationMs)
        val start = if (pos + 2500 <= media.durationMs) pos else (media.durationMs - 2500).coerceAtLeast(0)
        val end = (start + 2500).coerceAtMost(media.durationMs)
        _ui.update { it.copy(learningNoise = true) }
        viewModelScope.launch {
            val samples = com.soundless.app.media.FloatArrayBuilder()
            val ok = runCatching {
                com.soundless.app.media.HeavyWork.mutex.withLock {
                    val st = LiveState(u.settings.copy(profileReduction = 0f), live = false).apply { monitor = Monitor.Original }
                    com.soundless.app.media.OfflineRenderer.render(getApplication(), media, TrimRange(start, end), st, {}) { buf, frames, ch, _ ->
                        for (f in 0 until frames) {
                            var m = 0f
                            for (k in 0 until ch) m += buf[f * ch + k]
                            samples.add(m / ch)
                        }
                    }
                }
            }.isSuccess
            val profile = if (ok) com.soundless.app.engine.NoiseProfile.learn(samples.toArray()) else null
            if (!ok) com.soundless.app.data.ErrorLog.record("Aprender ruído", null, "Falha ao ler o trecho do áudio", withSystemLog = true)
            _ui.update { it.copy(learningNoise = false) }
            if (profile == null) {
                _error.value = "Não consegui aprender o ruído. Coloque o cursor num trecho de 2–3 s só com o barulho."
                return@launch
            }
            live.noiseProfile = profile
            _ui.update { it.copy(noiseLearned = true) }
            if (_ui.value.settings.profileReduction < 0.05f) update { it.copy(profileReduction = 0.7f) }
            saveProject()
        }
    }

    fun forgetNoise() {
        live.noiseProfile = null
        _ui.update { it.copy(noiseLearned = false) }
        update { it.copy(profileReduction = 0f) }
        saveProject()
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
        if (TrimRange(s, e) != _ui.value.trim) pushUndo("trim")
        _ui.update {
            it.copy(
                trim = TrimRange(s, e),
                analysis = (it.analysis as? AnalysisState.Ready)?.copy(stale = true) ?: it.analysis,
            )
        }
        saveProject()
        scheduleRecompute()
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
                com.soundless.app.media.HeavyWork.mutex.withLock {
                    Analyzer.analyze(getApplication(), media, u.settings, u.trim, live.noiseProfile) { p ->
                        _ui.update { it.copy(analysis = AnalysisState.Running(p)) }
                    }
                }
            }.onSuccess { a ->
                _ui.update { it.copy(analysis = AnalysisState.Ready(a, stale = false)) }
                recompute()
            }.onFailure { e ->
                if (e !is kotlinx.coroutines.CancellationException) {
                    com.soundless.app.data.ErrorLog.record("Análise do áudio", e)
                    _ui.update { it.copy(analysis = AnalysisState.Failed(e.message ?: "Falha na análise")) }
                }
            }
        }
    }

    // ---------- exportação ----------

    fun setExportOptions(o: ExportOptions) {
        c.prefs.exportDefaults = o
        _ui.update { it.copy(export = o) }
    }

    /** Coloca a exportação na fila. Retorna o id do trabalho. */
    fun export(
        subtitles: com.soundless.app.core.SubtitleDoc? = null, burn: Boolean = false, srt: Boolean = false,
        lyric: com.soundless.app.core.LyricVideo? = null,
        /** Várias versões de formato (9:16, 1:1, 16:9...): um arquivo por formato. */
        frames: List<com.soundless.app.core.Frame>? = null,
    ): String? {
        val u = _ui.value
        val media = u.media ?: return null
        player.pause()
        // só áudio: MP4 apenas como vídeo com letra
        val lyricOn = !media.hasVideo && lyric?.enabled == true && u.export.format == ExportFormat.Mp4
        val base = if (!media.hasVideo && u.export.format.needsVideo && !lyricOn) u.export.copy(format = ExportFormat.M4a) else u.export
        // o corte de pausas agora mora na aba Cortes
        val opts = base.copy(silenceCut = com.soundless.app.core.SilenceCut())
        val preset = c.presets.all.firstOrNull { it.id == u.presetId }?.name
        val subs = subtitles?.takeIf { !it.isEmpty }
        val trimR = u.trim.startMs..u.trim.end(media.durationMs)
        val keep = u.cuts.keep ?: listOf(trimR)
        val motion = if (media.hasVideo && u.edit.movesVideo) {
            com.soundless.app.core.MotionPlan(
                camSegments(keep, subs ?: doc), u.edit,
                com.soundless.app.core.MotionPlan.impactsFrom(subs ?: doc), faceTrack, hardStarts(keep),
                u.montage?.junctionKinds().orEmpty(), stabTrack.takeIf { u.edit.stabilize },
            )
        } else null
        val baseEdit = if (media.hasVideo) u.edit else u.edit.copy(transition = com.soundless.app.core.Transition.None, slowZoom = false, emphasisZoom = false, frame = com.soundless.app.core.Frame.Original)
        val srcAspect = media.displayWidth.toFloat() / media.displayHeight.coerceAtLeast(1)
        val designAspect = baseEdit.frame.aspect ?: srcAspect
        val list = frames?.takeIf { media.hasVideo && opts.format == ExportFormat.Mp4 && it.isNotEmpty() } ?: listOf(baseEdit.frame)
        return c.exportQueue.enqueue(
            list.mapIndexed { k, frame ->
                val edit = baseEdit.copy(frame = frame)
                val s = subs?.forAspect(designAspect, frame.aspect ?: srcAspect)
                RenderRequest(
                    media, u.settings, opts, u.trim, preset, s, (burn && s != null && media.hasVideo) || (lyricOn && s != null),
                    // o .srt sai uma vez só
                    srt && s != null && k == 0,
                    keep = keep, edit = edit,
                    motion = motion, music = u.music.takeIf { it.enabled }, noiseProfile = live.noiseProfile,
                    aiAudio = aiFileForExport()?.let { Uri.fromFile(it) },
                    bypassCleaner = aiFileForExport() != null && aiUi.value.settings.bypassCleaner,
                    lyric = lyric?.takeIf { lyricOn },
                )
            },
        ).first()
    }

    // ---------- cortes inteligentes, câmera virtual e música ----------

    /** Legendas atuais (vêm do editor de legendas): base dos vícios, ênfases e ducking. */
    private var doc: com.soundless.app.core.SubtitleDoc? = null
    private var faceTrack: com.soundless.app.core.FaceTrack? = null
    private var faceJob: Job? = null
    private var recomputeJob: Job? = null
    private var envelope: com.soundless.app.core.DuckEnvelope? = null
    @Volatile private var keepNow: List<LongRange>? = null
    @Volatile private var gapsNow: List<LongRange> = emptyList()

    fun hasWords() = doc?.words?.isNotEmpty() == true

    /** Recorte da pessoa no instante [sourceMs] alinhado à prévia de [w]x[h] (texto atrás dela). */
    fun behindMask(sourceMs: Long, w: Int, h: Int): com.soundless.app.media.BehindMask? {
        val f = (c.personMasks.state.value as? com.soundless.app.media.MaskState.Ready)?.file ?: return null
        val m = _ui.value.media ?: return null
        val bmp = f.at(sourceMs) ?: return null
        val src = m.displayWidth.toFloat() / m.displayHeight.coerceAtLeast(1)
        val motion = previewMotion
        val frame = if (motion != null) _ui.value.edit.frame.aspect else null
        return com.soundless.app.media.BehindMask(bmp, com.soundless.app.media.PersonMasks.matrix(f.width, f.height, w, h, src, frame, motion?.plan, sourceMs))
    }

    /** Movimento do cenário no instante [sourceMs] (Parede 3D). */
    fun sceneAt(sourceMs: Long, out: FloatArray): Boolean =
        (c.personMasks.state.value as? com.soundless.app.media.MaskState.Ready)?.file?.sceneAt(sourceMs, out) == true

    /** Editor de texto: apagar as palavras [a]..[b] corta o trecho delas do vídeo. */
    fun cutWords(a: Int, b: Int) {
        val w = doc?.words ?: return
        if (a !in w.indices || b !in w.indices || b < a) return
        val r = com.soundless.app.core.Disfluencies.cutRange(w, a, b)
        updateEdit { e ->
            // remove o "manter" que porventura cobria este trecho
            e.copy(textCuts = (e.textCuts + listOf(r)).sortedBy { it.first }, restored = e.restored.filterNot { it.first < r.last && r.first < it.last })
        }
    }

    /** Devolve ao vídeo as palavras [a]..[b], cortadas por você ou automaticamente. */
    fun restoreWords(a: Int, b: Int) {
        val w = doc?.words ?: return
        if (a !in w.indices || b !in w.indices || b < a) return
        val s = w[a].startMs
        val e = w[b].endMs
        updateEdit { ed ->
            val mine = ed.textCuts.filterNot { it.first < e && s < it.last }
            // corte automático por cima (pausa, vício, tomada): marca o trecho para manter
            val auto = _ui.value.cuts.gaps.any { it.first < e && s < it.last }
            val prevEnd = w.getOrNull(a - 1)?.endMs ?: (s - 200)
            val nextStart = w.getOrNull(b + 1)?.startMs ?: (e + 200)
            val keepR = (s - minOf(120, (s - prevEnd) / 2).coerceAtLeast(0))..(e + minOf(150, (nextStart - e) / 2).coerceAtLeast(0))
            ed.copy(textCuts = mine, restored = if (auto) ed.restored + listOf(keepR) else ed.restored)
        }
    }

    private var docKey = 0

    fun onSubtitles(d: com.soundless.app.core.SubtitleDoc?) {
        if (d === doc) return
        doc = d
        // só recalcula cortes/câmera/música quando muda o que eles usam (texto, tempos,
        // ênfases); mexer em cor, fonte ou posição da legenda não custa nada aqui
        var k = d?.language?.hashCode() ?: 0
        d?.words?.forEach { w ->
            k = 31 * k + w.text.hashCode()
            k = 31 * k + w.startMs.hashCode()
            k = 31 * k + w.endMs.hashCode()
            k = 31 * k + (w.style.scale ?: 0f).hashCode()
        }
        k = 31 * k + (d?.vocalizations?.size ?: -1)
        if (k == docKey) return
        docKey = k
        scheduleRecompute(300)
    }

    fun updateEdit(transform: (com.soundless.app.core.VideoEdit) -> com.soundless.app.core.VideoEdit) {
        val next = transform(_ui.value.edit)
        if (next == _ui.value.edit) return
        pushUndo("edit")
        _ui.update { it.copy(edit = next) }
        saveProject()
        scheduleRecompute(40)
    }

    fun applyCutStyle(style: com.soundless.app.core.CutStyle) = updateEdit(style.apply)

    /** Toque num corte da linha do tempo: mantém aquele trecho, ou volta a cortar. */
    fun toggleCut(mark: com.soundless.app.core.CutMark) = updateEdit { e ->
        if (mark.restored) {
            val mid = (mark.range.first + mark.range.last) / 2
            e.copy(restored = e.restored.filterNot { mid in it || (it.first < mark.range.last && mark.range.first < it.last) })
        } else e.copy(restored = e.restored + listOf(mark.range))
    }

    fun restoreAllCuts() = updateEdit { it.copy(restored = emptyList(), keep = emptySet()) }

    /** Mantém (não corta) ou volta a cortar um item detectado. */
    fun toggleKeep(id: Long) = updateEdit { e -> e.copy(keep = if (id in e.keep) e.keep - id else e.keep + id) }

    private fun scheduleRecompute(delayMs: Long = 120) {
        recomputeJob?.cancel()
        recomputeJob = viewModelScope.launch { delay(delayMs); recompute() }
    }

    private fun recompute() {
        val u = _ui.value
        val media = u.media ?: return
        val edit = u.edit
        val trimR = u.trim.startMs..u.trim.end(media.durationMs)
        val d = doc
        val found = d?.let { com.soundless.app.core.Disfluencies.detect(it) }.orEmpty()
        val removes = found.filter { f ->
            f.id !in edit.keep && when (f.kind) {
                com.soundless.app.core.DisfluencyKind.Filler -> edit.fillers
                com.soundless.app.core.DisfluencyKind.Repeat -> edit.repeats
                com.soundless.app.core.DisfluencyKind.Sound -> edit.sounds
                com.soundless.app.core.DisfluencyKind.Retake -> edit.retakes
            }
        }.map { it.cut } + edit.textCuts
        val analysis = (u.analysis as? AnalysisState.Ready)?.analysis
        // pausas: palavras do reconhecimento + energia da voz (limiar medido do próprio arquivo)
        val map = com.soundless.app.core.SpeechMap(analysis?.frameDb, analysis?.offsetMs ?: u.trim.startMs, edit.sensitivity)
        val words = d?.words?.takeIf { it.isNotEmpty() }
        val base = if (edit.pauses && (analysis != null || words != null)) {
            map.keepWithoutPauses(trimR, words, edit.minPauseMs, edit.breathMs)
        } else null
        // cortes de vícios no ponto mais silencioso, sem entrar nas palavras vizinhas
        val snapped = if (map.hasEnergy && words != null) removes.map { r ->
            val prevEnd = words.lastOrNull { it.endMs <= r.first + 5 }?.endMs ?: (r.first - 1000)
            val nextStart = words.firstOrNull { it.startMs >= r.last - 5 }?.startMs ?: (r.last + 1000)
            val s0 = map.quietest(maxOf(prevEnd, r.first - 40), r.first + 40, r.first)
            val e0 = map.quietest(r.last - 40, minOf(nextStart, r.last + 40), r.last)
            if (e0 > s0) s0..e0 else r
        } else removes
        val auto = if ((base != null || snapped.isNotEmpty())) {
            com.soundless.app.core.CutPlanner.keep(trimR, base, snapped).ifEmpty { listOf(trimR) }
        } else null
        // cortes automáticos (para a linha do tempo) e o resultado com os trechos que o usuário manteve
        val autoGaps = if (auto != null) com.soundless.app.core.CutPlanner.gaps(trimR, auto) else emptyList()
        val restoredKeep = auto?.let { com.soundless.app.core.CutPlanner.withRestored(it, edit.restored, trimR) }
        // clipes aparados ou excluídos: corte por cima de tudo (o "manter" não traz de volta)
        val clipCuts = u.montage?.clipCuts().orEmpty()
        val keep = if (clipCuts.isNotEmpty()) com.soundless.app.core.CutPlanner.keep(trimR, restoredKeep, clipCuts).ifEmpty { listOf(trimR.first..trimR.first + 200) } else restoredKeep
        val segs = keep ?: listOf(trimR)
        val gaps = if (keep != null) com.soundless.app.core.CutPlanner.gaps(trimR, keep) else emptyList()
        val marks = autoGaps.map { g ->
            val mid = (g.first + g.last) / 2
            com.soundless.app.core.CutMark(g, edit.restored.any { mid in it })
        }
        val finalMs = segs.sumOf { it.last - it.first }
        // a análise de energia refina os cortes; sem legendas ela é obrigatória
        if (edit.pauses && analysis == null && u.analysis !is AnalysisState.Running) analyze()
        val waiting = edit.pauses && analysis == null && words == null

        keepNow = keep
        gapsNow = gaps
        val camSegs = camSegments(segs, d)
        motionSegs = camSegs
        val plan = if (media.hasVideo && edit.movesVideo) {
            com.soundless.app.core.MotionPlan(camSegs, edit, com.soundless.app.core.MotionPlan.impactsFrom(d), faceTrack, hardStarts(segs), u.montage?.junctionKinds().orEmpty(), stabTrack.takeIf { edit.stabilize })
        } else null
        applyPreviewEffects(media, edit, plan)
        maybeTrackFace(media, edit)
        maybeStabilize(media, edit)

        envelope = if (u.music.enabled) {
            val speech = com.soundless.app.core.DuckEnvelope.speechTimeline(segs, analysis, d?.words)
            com.soundless.app.core.DuckEnvelope.build(u.music, finalMs, speech)
        } else null

        _ui.update {
            it.copy(
                cuts = it.cuts.copy(
                    keep = keep, gaps = gaps, marks = marks, found = found, removedMs = (trimR.last - trimR.first) - finalMs, finalMs = finalMs,
                    waitingAnalysis = waiting, needsTranscript = (edit.fillers || edit.repeats || edit.sounds || edit.retakes) && (d == null || d.words.isEmpty()),
                ),
            )
        }
    }

    /** Trechos da câmera: os que ficam, divididos também nas emendas dos clipes (o efeito de transição entra ali). */
    private fun camSegments(keep: List<LongRange>, d: com.soundless.app.core.SubtitleDoc?): List<LongRange> {
        val js = _ui.value.montage?.junctions().orEmpty()
        val split = if (js.isEmpty()) keep else keep.flatMap { s ->
            val pts = js.filter { it > s.first + 80 && it < s.last - 80 }
            (listOf(s.first) + pts).zip(pts + listOf(s.last)).map { (a, b) -> a..b }
        }
        // a divisão por frases não passa por cima das emendas
        return com.soundless.app.core.MotionPlan.segmentsFor(split, d)
    }

    /** Onde há corte de verdade (trecho removido) ou emenda de clipes. */
    private fun hardStarts(keep: List<LongRange>): Set<Long> =
        (keep.drop(1).map { it.first } + _ui.value.montage?.junctions().orEmpty()).toSet()

    /** Tempo do vídeo final para um instante do original. */
    fun outputTime(ms: Long): Long {
        val u = _ui.value
        val k = keepNow
        if (k == null) return ms - u.trim.startMs
        com.soundless.app.core.CutPlanner.toOutput(k, ms)?.let { return it }
        // dentro de um corte: tempo do início do próximo trecho
        var acc = 0L
        for (s in k) { if (ms < s.first) return acc; acc += s.last - s.first }
        return acc
    }

    // ---- estabilização

    private var stabTrack: com.soundless.app.core.StabTrack? = null
    private var stabFor: Uri? = null
    private var stabJob: Job? = null

    private fun maybeStabilize(media: MediaInfo, edit: com.soundless.app.core.VideoEdit) {
        if (!media.hasVideo || !edit.stabilize) return
        if (stabFor == media.uri && stabTrack != null) return
        if (stabJob?.isActive == true) return
        val app = getApplication<Application>()
        val f = com.soundless.app.media.Stabilizer.fileFor(app, media)
        stabJob = viewModelScope.launch {
            val loaded = if (f.exists()) withContext(Dispatchers.IO) { com.soundless.app.media.Stabilizer.load(f) } else null
            val t = loaded ?: runCatching {
                _ui.update { it.copy(cuts = it.cuts.copy(stabProgress = 0f)) }
                com.soundless.app.media.Stabilizer.compute(app, media, f) { p -> _ui.update { it.copy(cuts = it.cuts.copy(stabProgress = p)) } }
            }.onFailure { e ->
                if (e !is kotlinx.coroutines.CancellationException) {
                    com.soundless.app.data.ErrorLog.record("Estabilizar", e, media.name)
                    _error.value = "Não consegui estabilizar este vídeo."
                }
            }.getOrNull()
            _ui.update { it.copy(cuts = it.cuts.copy(stabProgress = null)) }
            if (t != null && _ui.value.media?.uri == media.uri) { stabTrack = t; stabFor = media.uri; scheduleRecompute(0) }
        }
    }

    // ---- blocos da linha do tempo (o que fica de cada clipe, depois dos cortes)

    /** Trechos que ficam (tempo do arquivo), já separados por clipe: os blocos da linha do tempo. */
    fun pieces(): List<Pair<String, LongRange>> {
        val u = _ui.value
        val mt = clips() ?: return emptyList()
        val keep = u.cuts.keep ?: mt.visible.map { it.kept }
        val out = mutableListOf<Pair<String, LongRange>>()
        for (r in keep) for (p in mt.visible) {
            val a = maxOf(r.first, p.kept.first); val b = minOf(r.last, p.kept.last)
            if (b - a > 30) out += p.clip.id to a..b
        }
        return out.sortedBy { it.second.first }
    }

    private fun com.soundless.app.core.VideoEdit.restoring(r: LongRange) = copy(
        textCuts = textCuts.flatMap { t ->
            if (t.last <= r.first || t.first >= r.last) listOf(t)
            else listOfNotNull((t.first..r.first).takeIf { r.first - t.first > 20 }, (r.last..t.last).takeIf { t.last - r.last > 20 })
        },
        restored = restored + listOf(r),
    )

    /**
     * Arrastar a alça de um bloco: para fora traz de volta o que tinha sido cortado (pausa,
     * vício, pedaço apagado ou ponta aparada); para dentro corta. [old] e [new] em tempo do arquivo.
     */
    fun adjustPiece(old: LongRange, new: LongRange) {
        val u = _ui.value
        val m = u.media ?: return
        val mt = clips() ?: return
        val p = mt.placed.firstOrNull { old.first >= it.atMs && old.first < it.endMs } ?: return
        val clip = p.clip
        val ns = new.first.coerceIn(p.atMs, (new.last - 200).coerceAtLeast(p.atMs))
        val ne = new.last.coerceIn(ns + 200, p.endMs)
        if (ns == old.first && ne == old.last) return
        fun src(t: Long) = clip.srcStart + (t - p.atMs)
        var e = u.edit
        var inMs = clip.inMs
        var outMs = clip.outMs
        if (ns < old.first) { if (ns < p.kept.first) inMs = src(ns); e = e.restoring(ns..old.first) }
        else if (ns > old.first) { if (old.first <= p.kept.first + 5) inMs = src(ns) else e = e.copy(textCuts = e.textCuts + listOf(old.first..ns)) }
        if (ne > old.last) { if (ne > p.kept.last) outMs = src(ne); e = e.restoring(old.last..ne) }
        else if (ne < old.last) { if (old.last >= p.kept.last - 5) outMs = src(ne) else e = e.copy(textCuts = e.textCuts + listOf(ne..old.last)) }
        pushUndo("piece", group = false)
        if (u.montage == null) {
            _ui.update { it.copy(edit = e, trim = TrimRange(inMs, outMs.takeIf { it < m.durationMs - 5 })) }
        } else {
            val next = u.montage.update(clip.id) { it.copy(inMs = inMs, outMs = outMs) }
            c.montages.put(m.uri, next)
            _ui.update { it.copy(edit = e, montage = next) }
        }
        _ui.update { it.copy(analysis = (it.analysis as? AnalysisState.Ready)?.copy(stale = true) ?: it.analysis) }
        saveProject()
        scheduleRecompute(0)
    }

    /** Exclui um bloco: o clipe inteiro (se for só ele) ou só aquele trecho. */
    fun deletePiece(r: LongRange) {
        val u = _ui.value
        val mt = clips() ?: return
        val p = mt.visible.firstOrNull { r.first >= it.kept.first - 5 && r.first < it.kept.last } ?: return
        val all = pieces()
        if (all.size < 2) return
        val ofClip = all.filter { it.first == p.clip.id }
        if (ofClip.size == 1 && u.montage != null && mt.visible.size > 1) { removeClip(p.clip.id); return }
        updateEdit { it.copy(textCuts = it.textCuts + listOf(r)) }
    }

    /** Transição de uma emenda (ou de todas). Sem clipes, vale para os cortes. */
    fun setJunctionTransition(clipId: String?, t: com.soundless.app.core.Transition, all: Boolean) {
        val mt = _ui.value.montage
        if (mt == null || (clipId == null && !all)) { updateEdit { it.copy(transition = t) }; return }
        val first = mt.visible.firstOrNull()?.clip?.id
        commitMontage(
            com.soundless.app.core.Montage(mt.clips.map { c -> if (c.id != first && (all || c.id == clipId)) c.copy(transitionIn = t) else c }),
        )
    }

    fun setStabilize(on: Boolean) = updateEdit { it.copy(stabilize = on) }

    // ---- rosto

    /** Já tentou o trajeto denso neste vídeo (não repete se não achou rosto). */
    private var denseTried = false

    private fun maybeTrackFace(media: MediaInfo, edit: com.soundless.app.core.VideoEdit) {
        if (!media.hasVideo || !(edit.followFace || edit.followCam) || !edit.movesVideo) return
        if (faceJob?.isActive == true) return
        // a câmera que segue precisa do trajeto denso; o resto se contenta com o leve
        val needDense = edit.followCam
        val have = faceTrack
        if (have != null && (!needDense || have.density >= 2.5f)) return
        if (needDense && denseTried) return
        if (have == null && _ui.value.cuts.face is FaceState.Ready && !needDense) return
        val trim = _ui.value.trim
        faceJob = viewModelScope.launch {
            _ui.update { it.copy(cuts = it.cuts.copy(face = FaceState.Running(0f))) }
            val track = runCatching {
                com.soundless.app.media.FaceTracker.track(getApplication(), media.uri, 0L..media.durationMs, dense = needDense) { p ->
                    _ui.update { it.copy(cuts = it.cuts.copy(face = FaceState.Running(p))) }
                }
            }.getOrNull()
            faceTrack = track ?: faceTrack
            if (needDense) denseTried = true
            _ui.update { it.copy(cuts = it.cuts.copy(face = FaceState.Ready(faceTrack != null))) }
            if (trim == _ui.value.trim) recompute() else scheduleRecompute()
        }
    }

    // ---- prévia com câmera virtual

    @Volatile private var livePos = 0L
    @Volatile private var livePosAt = 0L
    @Volatile private var livePlaying = false

    /** Posição atual do player, lida de qualquer thread (para os efeitos da prévia). */
    private val livePosition: () -> Long = {
        livePos + if (livePlaying) android.os.SystemClock.elapsedRealtime() - livePosAt else 0L
    }

    /** Trechos da câmera na prévia (inclui os inícios de frase). */
    @Volatile private var motionSegs: List<LongRange> = emptyList()

    /** Toca o próximo ponto com efeito, para ver na hora o efeito escolhido. */
    fun previewEffect() {
        val segs = motionSegs
        if (segs.size < 2) return
        val pos = player.currentPosition
        val next = segs.drop(1).firstOrNull { it.first > pos + 300 } ?: segs[1]
        val prevSeg = segs.lastOrNull { it.last <= next.first } ?: next
        player.seekTo(maxOf(prevSeg.first, next.first - 900))
        if (!player.isPlaying) player.play()
    }

    private var effectsOn = false
    /** Os efeitos de vídeo falharam na prévia deste aparelho: não tenta de novo. */
    private var effectsBroken = false
    private var effectsFrame: com.soundless.app.core.Frame? = null
    private var previewMotion: com.soundless.app.media.MotionEffect? = null
    private var previewFlash: com.soundless.app.media.FlashEffect? = null

    private fun newPreviewEffects(media: MediaInfo, frame: com.soundless.app.core.Frame, plan: com.soundless.app.core.MotionPlan?): List<androidx.media3.common.Effect> {
        val m = com.soundless.app.media.MotionEffect(
            plan, com.soundless.app.media.ClipClock(null, livePosition), media.displayWidth, media.displayHeight, media.rotation, frame.aspect,
        )
        val f = com.soundless.app.media.FlashEffect(plan, com.soundless.app.media.ClipClock(null, livePosition))
        previewMotion = m
        previewFlash = f
        return listOf(m, f)
    }

    private fun applyPreviewEffects(media: MediaInfo, edit: com.soundless.app.core.VideoEdit, plan: com.soundless.app.core.MotionPlan?) {
        if (!media.hasVideo || effectsBroken) return
        val need = edit.movesVideo
        runCatching {
            when {
                // sem efeitos: player novo, sem o processamento de vídeo extra (mais leve e estável)
                !need && effectsOn -> {
                    effectsOn = false
                    effectsFrame = null
                    previewMotion = null
                    previewFlash = null
                    rebuildPlayer(null, media, player.currentPosition, player.isPlaying)
                    return
                }
                !need -> return
                // liga os efeitos: precisam estar no player desde o prepare
                !effectsOn -> {
                    rebuildPlayer(newPreviewEffects(media, edit.frame, plan), media, player.currentPosition, player.isPlaying)
                    effectsOn = true
                    effectsFrame = edit.frame
                }
                // formato mudou: novos efeitos (o tamanho do quadro de saída muda)
                // formato mudou: player novo (trocar os efeitos no mesmo player deixava a imagem fora do lugar)
                effectsFrame != edit.frame || previewMotion == null -> {
                    rebuildPlayer(newPreviewEffects(media, edit.frame, plan), media, player.currentPosition, player.isPlaying)
                    effectsFrame = edit.frame
                }
            }
        }.onFailure {
            com.soundless.app.data.ErrorLog.record("Ligar efeitos de vídeo na prévia", it)
            _error.value = "A prévia dos efeitos de vídeo não funcionou neste aparelho. A exportação continua com eles."
        }
        previewMotion?.plan = plan
        previewFlash?.plan = plan
    }

    /** Pula os trechos cortados na prévia. Chamado pelo relógio da prévia. */
    private var lastSkipAt = 0L

    private fun skipCutGaps() {
        val gaps = gapsNow
        if (gaps.isEmpty()) return
        if (player.playbackState != Player.STATE_READY) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastSkipAt < 200) return
        val pos = player.currentPosition
        // 30 ms de antecipação: a busca leva um instante
        val g = gaps.firstOrNull { pos >= it.first - 30 && pos < it.last - 10 } ?: return
        lastSkipAt = now
        player.seekTo(g.last)
    }

    // ---- música

    var musicPlayer: ExoPlayer? = null
        private set
    private var musicDurationMs = 0L

    private fun canRead(uri: String): Boolean = runCatching {
        getApplication<Application>().contentResolver.openInputStream(Uri.parse(uri))?.close(); true
    }.getOrDefault(false)

    fun setMusic(uri: Uri, name: String) {
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        pushUndo("music", group = false)
        _ui.update { it.copy(music = it.music.copy(uri = uri.toString(), name = name, startMs = 0)) }
        saveProject()
        loadMusicPreview()
        scheduleRecompute(0)
    }

    fun removeMusic() {
        musicPlayer?.stop()
        pushUndo("music", group = false)
        _ui.update { it.copy(music = com.soundless.app.core.MusicSettings()) }
        saveProject()
        scheduleRecompute(0)
    }

    fun updateMusic(transform: (com.soundless.app.core.MusicSettings) -> com.soundless.app.core.MusicSettings) {
        val before = _ui.value.music
        val next = transform(before)
        if (next == before) return
        pushUndo("music")
        _ui.update { it.copy(music = next) }
        saveProject()
        if (next.startMs != before.startMs) musicPlayer?.seekTo(next.startMs)
        scheduleRecompute(60)
    }

    private fun loadMusicPreview() {
        val m = _ui.value.music
        val uri = m.uri ?: return
        val p = musicPlayer ?: ExoPlayer.Builder(getApplication()).build().also { mp ->
            mp.repeatMode = Player.REPEAT_MODE_ONE
            mp.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) musicDurationMs = mp.duration.coerceAtLeast(0)
                }
            })
            musicPlayer = mp
        }
        musicDurationMs = 0
        p.setMediaItem(androidx.media3.common.MediaItem.fromUri(Uri.parse(uri)))
        p.prepare()
        p.volume = 0f
    }

    /** Sincroniza a música da prévia com o vídeo e aplica o volume automático. */
    private fun syncMusic() {
        val mp = musicPlayer ?: return
        val u = _ui.value
        val env = envelope
        if (!u.music.enabled || env == null) { if (mp.isPlaying) mp.pause(); return }
        if (!player.isPlaying) { if (mp.isPlaying) mp.pause(); return }
        val out = outputTime(player.currentPosition).coerceAtLeast(0)
        val len = (musicDurationMs - u.music.startMs).coerceAtLeast(1)
        val expected = u.music.startMs + if (musicDurationMs > 0) out % len else out
        if (kotlin.math.abs(mp.currentPosition - expected) > 220) mp.seekTo(expected)
        mp.volume = env.at(out).coerceIn(0f, 1f)
        if (!mp.isPlaying) mp.play()
    }

    // ---------- montagem (vários clipes) ----------

    private var montageJob: Job? = null

    /** Clipes do projeto. Sem montagem, o próprio arquivo é o único clipe (aparar = início/fim). */
    fun clips(): com.soundless.app.core.Montage? {
        val u = _ui.value
        val m = u.media ?: return null
        return u.montage ?: single(m, u.trim)
    }

    private fun single(m: MediaInfo, trim: TrimRange) = com.soundless.app.core.Montage(
        listOf(com.soundless.app.core.MontageClip(SINGLE, m.uri.toString(), m.name, m.durationMs, 0, m.durationMs, trim.startMs, trim.end(m.durationMs))),
    )

    /** Início e fim mostrados nas alças da linha do tempo (com clipes: o começo do primeiro e o fim do último). */
    fun timelineTrim(): Pair<Long, Long> {
        val u = _ui.value
        val m = u.media ?: return 0L to 0L
        val mt = u.montage ?: return u.trim.startMs to u.trim.end(m.durationMs)
        val v = mt.visible
        return (v.firstOrNull()?.kept?.first ?: 0L) to (v.lastOrNull()?.kept?.last ?: m.durationMs)
    }

    /** Alças da linha do tempo: com clipes, aparam o primeiro e o último. */
    fun setTimelineTrim(startMs: Long, endMs: Long) {
        val mt = _ui.value.montage ?: return setTrim(startMs, endMs)
        val v = mt.visible
        val first = v.firstOrNull() ?: return
        val last = v.last()
        var next = mt.update(first.clip.id) { c ->
            val src = (c.srcStart + (startMs - first.atMs)).coerceIn(c.srcStart, c.outMs - MIN_CLIP)
            c.copy(inMs = src)
        }
        next.visible.lastOrNull()?.takeIf { it.clip.id == last.clip.id }?.let { lp ->
            next = next.update(lp.clip.id) { c -> c.copy(outMs = (c.srcStart + (endMs - lp.atMs)).coerceIn(c.inMs + MIN_CLIP, c.srcEnd)) }
        }
        commitMontage(next)
    }

    /** Apara o clipe [id]: [inMs]..[outMs] em tempo do original dele. */
    fun trimClip(id: String, inMs: Long, outMs: Long) {
        val u = _ui.value
        val mt = u.montage
        if (mt == null) { setTrim(inMs, outMs); return }
        commitMontage(mt.update(id) { c ->
            val a = inMs.coerceIn(c.srcStart, c.srcEnd - MIN_CLIP)
            c.copy(inMs = a, outMs = outMs.coerceIn(a + MIN_CLIP, c.srcEnd))
        })
    }

    /** Divide o clipe no ponto em que o vídeo está. Instantâneo. */
    fun splitHere(): Boolean {
        val u = _ui.value
        val m = u.media ?: return false
        val base = u.montage ?: single(m, u.trim)
        val next = base.splitAt(player.currentPosition, com.soundless.app.core.Montage.newId()) ?: return false
        // o primeiro clipe deixa de ser "o arquivo": o início/fim vira o aparar dos clipes
        if (u.montage == null) _ui.update { it.copy(trim = TrimRange()) }
        commitMontage(next)
        return true
    }

    /** Exclui o clipe (some na hora; sai do arquivo na próxima montagem). */
    fun removeClip(id: String) {
        val mt = _ui.value.montage ?: return
        if (mt.visible.size < 2) return
        commitMontage(mt.update(id) { it.copy(removed = true) })
    }

    /** Muda o clipe de lugar ([delta] = −1 para a esquerda, +1 para a direita). Monta o arquivo de novo. */
    fun moveClip(id: String, delta: Int) {
        val mt = _ui.value.montage ?: return
        val vis = mt.clips.filterNot { it.removed }.toMutableList()
        val i = vis.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in vis.indices) return
        vis.add(j, vis.removeAt(i))
        pushUndo("order", group = false)
        rebuild(com.soundless.app.core.Montage(vis), "Reorganizando os clipes")
    }

    /** Leva o clipe para a posição [index] (entre os que aparecem). Monta o arquivo de novo. */
    fun moveClipTo(id: String, index: Int) {
        val mt = _ui.value.montage ?: return
        val vis = mt.clips.filterNot { it.removed }.toMutableList()
        val i = vis.indexOfFirst { it.id == id }
        if (i < 0) return
        val j = index.coerceIn(0, vis.lastIndex)
        if (i == j) return
        vis.add(j, vis.removeAt(i))
        pushUndo("order", group = false)
        rebuild(com.soundless.app.core.Montage(vis), "Reorganizando os clipes")
    }

    /** Nova ordem dos clipes (ids na ordem desejada). Monta o arquivo de novo uma vez só. */
    fun reorderClips(ids: List<String>) {
        val mt = _ui.value.montage ?: return
        val vis = mt.clips.filterNot { it.removed }
        if (vis.map { it.id } == ids) return
        val byId = vis.associateBy { it.id }
        val next = ids.mapNotNull { byId[it] }
        if (next.size != vis.size) return
        pushUndo("order", group = false)
        rebuild(com.soundless.app.core.Montage(next), "Reorganizando os clipes")
    }

    /** Duplica o clipe logo depois dele (a cópia ganha legenda própria). */
    fun duplicateClip(id: String) {
        val u = _ui.value
        val m = u.media ?: return
        if (!m.hasVideo) return
        val base = u.montage ?: single(m, u.trim)
        val i = base.clips.indexOfFirst { it.id == id }
        if (i < 0) return
        val copy = base.clips[i].copy(id = com.soundless.app.core.Montage.newId())
        pushUndo("order", group = false)
        rebuild(com.soundless.app.core.Montage(base.clips.toMutableList().apply { add(i + 1, copy) }), "Duplicando o clipe")
    }

    /** Coloca mais clipes no fim do vídeo. Monta o arquivo de novo; só os clipes novos ganham legenda nova. */
    fun addClips(uris: List<Uri>) {
        val u = _ui.value
        val m = u.media ?: return
        if (uris.isEmpty() || !m.hasVideo) return
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching { MediaProbe.probe(getApplication(), uri) }.getOrNull()?.takeIf { it.hasVideo }?.let { info ->
                        com.soundless.app.core.MontageClip(com.soundless.app.core.Montage.newId(), uri.toString(), info.name, info.durationMs, 0, info.durationMs)
                    }
                }
            }
            if (added.isEmpty()) { _error.value = "Não consegui abrir os vídeos escolhidos."; return@launch }
            val base = _ui.value.montage ?: single(m, _ui.value.trim)
            pushUndo("order", group = false)
            rebuild(com.soundless.app.core.Montage(base.clips + added), if (added.size == 1) "Juntando o clipe novo" else "Juntando ${added.size} clipes novos")
        }
    }

    fun clearPendingTranscribe() = _ui.update { it.copy(pendingTranscribe = emptyList()) }

    private fun commitMontage(next: com.soundless.app.core.Montage) {
        val m = _ui.value.media ?: return
        if (next == _ui.value.montage) return
        pushUndo("clips", group = false)
        c.montages.put(m.uri, next)
        _ui.update { it.copy(montage = next, analysis = (it.analysis as? AnalysisState.Ready)?.copy(stale = true) ?: it.analysis) }
        saveProject()
        scheduleRecompute(40)
    }

    /**
     * Monta um arquivo novo com [next] e reabre o projeto nele, levando junto tudo o que já
     * foi feito: legendas (cada palavra segue o seu clipe), cortes à mão, ajustes de som,
     * música, estilo. Clipes novos ficam marcados para ganhar legenda.
     */
    private fun rebuild(next: com.soundless.app.core.Montage, label: String) {
        val u = _ui.value
        val media = u.media ?: return
        val old = u.montage ?: single(media, u.trim)
        val target = next.compacted()
        montageJob?.cancel()
        montageJob = viewModelScope.launch {
            player.pause()
            _ui.update { it.copy(montageWork = MontageWork(label, 0f)) }
            val app = getApplication<Application>()
            val out = java.io.File(com.soundless.app.data.MontageStore.dir(app), "montagem_${System.currentTimeMillis()}.mp4")
            val tmp = java.io.File(out.parentFile, "tmp_" + out.name)
            try {
                com.soundless.app.media.HeavyWork.mutex.withLock {
                    com.soundless.app.media.MontageRenderer.render(app, target, tmp) { p -> _ui.update { it.copy(montageWork = MontageWork(label, p)) } }
                }
                if (!tmp.renameTo(out)) error("Não consegui salvar o vídeo montado.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                tmp.delete()
                _ui.update { it.copy(montageWork = null) }
                throw e
            } catch (e: Throwable) {
                tmp.delete()
                com.soundless.app.data.ErrorLog.record("Juntar clipes", e, target.clips.joinToString { it.name })
                _ui.update { it.copy(montageWork = null) }
                _error.value = e.message ?: "Não consegui juntar os clipes."
                return@launch
            }
            val newUri = Uri.fromFile(out)
            val f = com.soundless.app.core.Montage.mapper(old, target)
            // o histórico passa a valer no arquivo novo
            fun remapSnap(x: Snap) = x.copy(edit = x.edit.remapped(f), trim = TrimRange(), hadMontage = true)
            val u2 = undo.map(::remapSnap); undo.clear(); undo.addAll(u2)
            val r2 = redo.map(::remapSnap); redo.clear(); redo.addAll(r2)
            val d = doc ?: withContext(Dispatchers.IO) { c.subtitles.load(media.uri) }
            withContext(Dispatchers.IO) {
                d?.let { c.subtitles.save(newUri, it.remapped(f, target.junctions())) }
            }
            aiStore.put(newUri, aiStore.get(media.uri))
            c.montages.put(newUri, target)
            c.projects.upsert(
                Project(
                    newUri, media.name, target.durationMs, true, System.currentTimeMillis(), u.settings, u.presetId, TrimRange(),
                    _ui.value.edit.remapped(f), u.music, live.noiseProfile, out.length(),
                ),
            )
            // o projeto mudou de arquivo: o antigo sai da lista (o vídeo original do usuário fica intacto)
            c.projects.remove(media.uri)
            c.montages.remove(media.uri)
            val pending = if (d != null && d.words.isNotEmpty()) com.soundless.app.core.Montage.newRanges(old, target) else emptyList()
            open(newUri, onOpened = {
                _ui.update { it.copy(pendingTranscribe = pending) }
                if (com.soundless.app.data.MontageStore.isOwned(app, media.uri)) runCatching { java.io.File(media.uri.path!!).delete() }
            }, onError = { e -> _error.value = e })
        }
    }

    /** Abre vários vídeos de uma vez como uma montagem (na ordem escolhida). */
    fun openMontage(uris: List<Uri>, onOpened: () -> Unit = {}, onError: (String) -> Unit = {}) {
        if (uris.size == 1) { open(uris.first(), onOpened, onError); return }
        _ui.update { it.copy(loading = true, loadingLabel = "Juntando ${uris.size} vídeos…") }
        viewModelScope.launch {
            val app = getApplication<Application>()
            val clips = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching { MediaProbe.probe(app, uri) }.getOrNull()?.takeIf { it.hasVideo }?.let { info ->
                        com.soundless.app.core.MontageClip(com.soundless.app.core.Montage.newId(), uri.toString(), info.name, info.durationMs, 0, info.durationMs)
                    }
                }
            }
            if (clips.isEmpty()) { _ui.update { it.copy(loading = false) }; onError("Não consegui abrir os vídeos escolhidos."); return@launch }
            val mt = com.soundless.app.core.Montage(clips)
            val out = java.io.File(com.soundless.app.data.MontageStore.dir(app), "montagem_${System.currentTimeMillis()}.mp4")
            val tmp = java.io.File(out.parentFile, "tmp_" + out.name)
            val ok = runCatching {
                com.soundless.app.media.HeavyWork.mutex.withLock {
                    com.soundless.app.media.MontageRenderer.render(app, mt, tmp) { p ->
                        _ui.update { it.copy(loadingLabel = "Juntando ${clips.size} vídeos… ${(p * 100).toInt()}%") }
                    }
                }
                tmp.renameTo(out)
            }.onFailure { e ->
                tmp.delete()
                com.soundless.app.data.ErrorLog.record("Juntar vídeos", e, clips.joinToString { it.name })
            }.getOrDefault(false)
            if (!ok) { _ui.update { it.copy(loading = false) }; onError("Não consegui juntar os vídeos."); return@launch }
            val uri = Uri.fromFile(out)
            c.montages.put(uri, mt)
            val name = clips.first().name.let { MediaProbe.friendlyName(it).substringBeforeLast('.') } + " + ${clips.size - 1}"
            c.projects.upsert(
                Project(uri, name, mt.durationMs, true, System.currentTimeMillis(), c.presets.defaultPreset().settings, c.presets.defaultId, TrimRange(), sizeBytes = out.length()),
            )
            open(uri, onOpened, onError)
        }
    }

    // ---------- persistência do projeto ----------

    /**
     * Arquivo da galeria cujo acesso não pode ser guardado: copia para o app (com progresso)
     * para o projeto continuar abrindo depois que o app for fechado.
     */
    fun importAndOpen(uri: Uri, onOpened: () -> Unit = {}, onError: (String) -> Unit = {}) {
        _ui.update { it.copy(loading = true, loadingLabel = "Preparando arquivo…") }
        viewModelScope.launch {
            val local = runCatching {
                withContext(Dispatchers.IO) {
                    Imports.copy(getApplication(), uri) { p -> _ui.update { it.copy(loadingLabel = "Preparando arquivo… ${(p * 100).toInt()}%") } }
                }
            }.getOrNull()
            if (local == null) open(uri, onOpened, onError) else open(local, onOpened, onError)
        }
    }

    private fun saveProject() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch { delay(800); saveProjectNow() }
    }

    private fun saveProjectNow() {
        val u = _ui.value
        val m = u.media ?: return
        c.projects.upsert(Project(m.uri, m.name, m.durationMs, m.hasVideo, System.currentTimeMillis(), u.settings, u.presetId, u.trim, u.edit, u.music, live.noiseProfile, m.sizeBytes))
    }

    fun clearError() { _error.value = null }

    // ---------- IA de áudio (voz de estúdio e separação voz/música) ----------

    data class AiUi(
        val settings: com.soundless.app.ai.AiSettings = com.soundless.app.ai.AiSettings(),
        /** WAV processado em uso na prévia (null = áudio original). */
        val file: java.io.File? = null,
        /** Os ajustes mudaram e ainda não foram processados. */
        val pending: Boolean = false,
        val busy: String? = null,
        val progress: Float = 0f,
        val error: String? = null,
    )

    private val aiEngine = com.soundless.app.ai.AiAudioEngine(app)
    private val aiStore = com.soundless.app.ai.AiStore(app)
    private val _aiUi = MutableStateFlow(AiUi())
    val aiUi: StateFlow<AiUi> = _aiUi.asStateFlow()
    private var aiJob: Job? = null
    private var aiMixJob: Job? = null

    /** Modelos que ainda precisam ser baixados para os ajustes atuais (MB). */
    fun aiDownloadMb(): Int = aiEngine.needed(_aiUi.value.settings).filter { !aiEngine.isReady(it) }.sumOf { it.sizeMb }

    private fun aiFileForExport(): java.io.File? = _aiUi.value.takeIf { it.settings.active && !it.pending }?.file?.takeIf { it.exists() }

    /** Abre os ajustes salvos deste arquivo (e o resultado, se já estiver no cache). */
    private fun loadAi(media: MediaInfo) {
        aiJob?.cancel(); aiMixJob?.cancel()
        val s = aiStore.get(media.uri)
        val file = aiEngine.cached(media, s)
        _aiUi.value = AiUi(settings = s, file = file, pending = s.active && file == null)
        live.bypass = file != null && s.bypassCleaner
    }

    /** Coloca a fonte certa no player: original, ou vídeo original + áudio da IA. */
    private fun setSource(p: ExoPlayer, media: MediaInfo) {
        val file = _aiUi.value.file?.takeIf { it.exists() && _aiUi.value.settings.active }
        if (file == null) {
            p.setMediaItem(androidx.media3.common.MediaItem.fromUri(media.uri))
            return
        }
        val ctx = getApplication<Application>()
        val factory = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(ctx))
        val audio = factory.createMediaSource(androidx.media3.common.MediaItem.fromUri(Uri.fromFile(file)))
        if (!media.hasVideo) { p.setMediaSource(audio); return }
        val video = androidx.media3.exoplayer.source.FilteringMediaSource(
            factory.createMediaSource(androidx.media3.common.MediaItem.fromUri(media.uri)), androidx.media3.common.C.TRACK_TYPE_VIDEO,
        )
        p.setMediaSource(androidx.media3.exoplayer.source.MergingMediaSource(true, video, audio))
    }

    /** Recarrega a prévia mantendo a posição (após trocar o áudio da IA). */
    private fun reloadSource() {
        val media = _ui.value.media ?: return
        val pos = player.currentPosition
        val playing = player.isPlaying
        setSource(player, media)
        player.prepare()
        player.seekTo(pos)
        if (playing) player.play()
    }

    private fun applyAiFile(file: java.io.File?) {
        val s = _aiUi.value.settings
        _aiUi.update { it.copy(file = file, pending = s.active && file == null, busy = null, progress = 0f) }
        live.bypass = file != null && s.bypassCleaner
        reloadSource()
    }

    /** Muda os ajustes. Só volumes: remixa sozinho; etapas pesadas esperam o botão "Processar". */
    fun setAi(s: com.soundless.app.ai.AiSettings) {
        val media = _ui.value.media ?: return
        aiStore.put(media.uri, s)
        _aiUi.update { it.copy(settings = s, error = null) }
        aiMixJob?.cancel()
        if (!s.active) {
            aiJob?.cancel()
            applyAiFile(null)
            return
        }
        aiEngine.cached(media, s)?.let { applyAiFile(it); return }
        _aiUi.update { it.copy(pending = true) }
        if (!aiEngine.needsHeavy(media, s) && aiEngine.needed(s).all { aiEngine.isReady(it) }) {
            aiMixJob = viewModelScope.launch {
                delay(450)
                runAi()
            }
        }
    }

    /** Baixa o que faltar e processa. */
    fun processAi() {
        aiJob?.cancel()
        aiJob = viewModelScope.launch { runAi() }
    }

    private suspend fun runAi() {
        val media = _ui.value.media ?: return
        val s = _aiUi.value.settings
        if (!s.active) return
        try {
            for (m in aiEngine.needed(s)) {
                if (aiEngine.isReady(m)) continue
                _aiUi.update { it.copy(busy = "Baixando o modelo de ${m.label} (${m.sizeMb} MB)", progress = 0f) }
                // continua baixando mesmo com o app minimizado/fechado
                c.downloads.run("ai_${m.name}", "modelo de ${m.label}", { p -> _aiUi.update { it.copy(progress = p) } }) { cb -> aiEngine.download(m, cb) }
            }
            val file = aiEngine.render(media, s) { label, p -> _aiUi.update { it.copy(busy = label, progress = p) } }
            if (_aiUi.value.settings == s) applyAiFile(file)
        } catch (e: kotlinx.coroutines.CancellationException) {
            _aiUi.update { it.copy(busy = null, progress = 0f) }
            throw e
        } catch (e: OutOfMemoryError) {
            com.soundless.app.data.ErrorLog.record("IA de áudio (memória)", e, media.name)
            _aiUi.update { it.copy(busy = null, error = "Faltou memória no aparelho para esta etapa. Feche outros apps e tente de novo.") }
        } catch (e: Throwable) {
            com.soundless.app.data.ErrorLog.record("IA de áudio", e, "${media.name} · ${s}")
            _aiUi.update { it.copy(busy = null, error = e.message ?: "Falha ao processar o áudio.") }
        }
    }

    fun cancelAi() {
        aiJob?.cancel(); aiMixJob?.cancel()
        _aiUi.update { it.copy(busy = null, progress = 0f) }
    }

    private companion object {
        const val SINGLE = "orig"
        const val MIN_CLIP = 300L
    }

    override fun onCleared() {
        saveProjectNow()
        musicPlayer?.release()
        player.release()
    }
}
