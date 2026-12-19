package com.soundless.app.ui.subtitles

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.soundless.app.SoundlessApp
import com.soundless.app.core.CleanSettings
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.SubWord
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.core.SubtitleStyle
import com.soundless.app.core.TrimRange
import com.soundless.app.core.WordStyle
import com.soundless.app.subtitles.FontEntry
import com.soundless.app.subtitles.SubtitleRenderer
import com.soundless.app.subtitles.Transcriber
import com.soundless.app.subtitles.WhisperModel
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface SubPhase {
    data object Idle : SubPhase
    data class Working(val label: String, val progress: Float) : SubPhase
    data class Error(val message: String) : SubPhase
}

/** O que o arrasto na prévia move. */
/** Áudio usado só para transcrever (a exportação não muda). */
enum class SubSource(val key: String, val label: String, val detail: String) {
    Original("original", "Áudio original", "O som do vídeo como foi gravado."),
    Treated("tratado", "Áudio limpo", "O som depois da limpeza do projeto."),
    /** Só para abrir projetos antigos (a opção não aparece mais). */
    Voice("voz", "Só a voz", "Voz separada da música."),
}

enum class MoveScope(val label: String, val short: String, val hint: String) {
    Block("Legenda desta tela", "Desta tela", "Posição, tamanho, inclinação, fonte, cor e 3D mudam só a legenda que está na tela."),
    All("Todas as legendas do vídeo", "Do vídeo todo", "O que você muda vale para todas as legendas do vídeo."),
}

data class SubtitlesUi(
    val doc: SubtitleDoc? = null,
    val selected: Int? = null,
    val phase: SubPhase = SubPhase.Idle,
    val model: WhisperModel = WhisperModel.Base,
    val language: String = "pt",
    val burn: Boolean = true,
    val saveSrt: Boolean = true,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    /** Arrastar/pinçar mexe só na legenda tocada (o padrão), ou em todas. */
    val moveScope: MoveScope = MoveScope.All,
    /** Áudio escolhido para gerar (null = ainda não escolhido: o botão Gerar fica desativado). */
    val audioSource: SubSource? = null,
    /** Tema e energia do modo dinâmico; [dynamicApplied] = layout dinâmico em uso. */
    val dynamicTheme: String = "editorial",
    val energy: com.soundless.app.core.Energy = com.soundless.app.core.Energy.Mid,
    val dynamicApplied: Boolean = false,
    /** Ao gerar legendas, já aplicar o modo dinâmico. */
    val autoDynamic: Boolean = true,
    val translation: com.soundless.app.subtitles.Translation = com.soundless.app.subtitles.Translation.None,
    /** Ao gerar (ou no modo dinâmico), colocar emojis nas palavras de destaque. */
    val autoEmoji: Boolean = false,
    val translateTo: String = "en",
    val translateMode: com.soundless.app.subtitles.SubTranslator.Mode = com.soundless.app.subtitles.SubTranslator.Mode.Replace,
    /** Aviso curto para mostrar nas ferramentas (ex.: resultado da tradução). */
    val notice: String? = null,
    /** A ferramenta Título está aberta: o gancho fica sempre visível e parado na prévia. */
    val editingHook: Boolean = false,
    /** Só áudio: vídeo com letra (fundo + legendas). */
    val lyric: com.soundless.app.core.LyricVideo = com.soundless.app.core.LyricVideo(),
    /** Música: separa a voz antes de transcrever (letras). null = automático (só áudio). */
    val musicMode: Boolean? = null,
    /** O arquivo aberto é só áudio. */
    val audioOnly: Boolean = false,
)

@UnstableApi
class SubtitlesViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as SoundlessApp).container
    val fonts = c.fonts
    val models = c.models
    val renderer = SubtitleRenderer(c.fonts)
    private val transcriber = Transcriber(app)

    private val _ui = MutableStateFlow(
        SubtitlesUi(model = run {
            // uma vez: passa a usar o Parakeet (muito mais rápido e esquenta menos)
            val prefs = app.getSharedPreferences("asr_migration", android.content.Context.MODE_PRIVATE)
            if (!prefs.getBoolean("parakeet", false)) {
                prefs.edit().putBoolean("parakeet", true).apply()
                // adaptativo: o Parakeet precisa de ~1,3 GB de RAM livre; em aparelhos com pouca
                // memória o Whisper Small é o melhor equilíbrio
                val am = app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                val ram = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
                c.prefs.whisperModel = WhisperModel.Parakeet.name
            }
            // só o modelo Recomendado (Parakeet) é usado agora
            WhisperModel.Parakeet
        }),
    )
    val ui: StateFlow<SubtitlesUi> = _ui.asStateFlow()

    val userFonts: StateFlow<List<FontEntry>> = c.fonts.user

    /** Move só a palavra [i] (arrasto na prévia). */
    fun moveWord(i: Int, dx: Float, dy: Float) {
        val d = _ui.value.doc ?: return
        if (i !in d.words.indices) return
        word(i) { w -> w.copy(style = w.style.copy(dx = ((w.style.dx ?: 0f) + dx).coerceIn(-0.9f, 0.9f), dy = ((w.style.dy ?: 0f) + dy).coerceIn(-0.9f, 0.9f))) }
    }

    /** Palavra [i] de volta ao lugar dela na legenda. */
    fun resetWordPosition(i: Int) = wordStyle(i) { it.copy(dx = null, dy = null) }

    /** Só a palavra [i] atrás (ou na frente) da pessoa. */
    fun setWordBehind(i: Int, on: Boolean) {
        val st = _ui.value.doc?.style ?: return
        wordStyle(i) { it.copy(behind = if (on == st.behind) null else on) }
        if (on) c.personMasks.ensure()
    }

    // ---------- texto atrás da pessoa ----------
    val maskState: StateFlow<com.soundless.app.media.MaskState> = c.personMasks.state

    /** Legendas atrás da pessoa (calcula o recorte da pessoa na primeira vez). */
    fun setSubsBehind(on: Boolean) {
        style { it.copy(behind = on) }
        if (on) c.personMasks.ensure()
    }

    /**
     * Cor de TODAS as palavras de destaque: uma cor só (tira também a cor que tinha ficado
     * gravada em palavras de destaque, que era o que fazia aparecer duas cores).
     */
    fun setAccentColor(color: Int) {
        val d = _ui.value.doc ?: return
        val words = d.words.map { w -> if (com.soundless.app.core.Accents.isAccent(w)) w.copy(style = w.style.copy(color = null, accent = true)) else w }
        setDoc(d.copy(words = words, style = d.style.copy(accentColor = color, accentColor2 = null, emphasisColor = color)), coalesce = false)
    }

    fun setAccentScale(v: Float) {
        val d = _ui.value.doc ?: return
        val words = d.words.map { w -> if (com.soundless.app.core.Accents.isAccent(w)) w.copy(style = w.style.copy(scale = null, accent = true)) else w }
        setDoc(d.copy(words = words, style = d.style.copy(accentScale = v)), coalesce = true)
    }

    /** Escolhe de novo, automaticamente, quais palavras são destaque (mantém o visual). */
    fun repickAccents() {
        val d = _ui.value.doc ?: return
        val u = _ui.value
        val cleared = d.copy(words = d.words.map { it.copy(style = it.style.copy(accent = null, fontId = null, scale = null, color = null, anim = null)) })
        val next = if (u.dynamicApplied) com.soundless.app.core.DynamicLayout.generate(cleared, com.soundless.app.core.DynamicThemes.byId(u.dynamicTheme), u.energy, keepAccents = false).copy(style = d.style)
        else com.soundless.app.core.DynamicLayout.pickAccents(cleared, u.energy)
        setDoc(next, coalesce = false)
    }

    /**
     * Escolhe um modelo: troca o visual INTEIRO (sai o layout do modo dinâmico, entram a
     * fonte, as cores e as animações do modelo). As palavras de destaque continuam as mesmas,
     * agora com o visual de destaque do modelo.
     */
    fun applyTemplate(p: com.soundless.app.core.SubPreset) {
        val d = _ui.value.doc ?: return
        var base = com.soundless.app.core.DynamicLayout.clear(d)
        if (base.words.isNotEmpty() && base.words.none { com.soundless.app.core.Accents.isAccent(it) }) {
            base = com.soundless.app.core.DynamicLayout.pickAccents(base, _ui.value.energy)
        }
        val style = com.soundless.app.core.SubtitlePresets.applied(p)
        setDoc(base.copy(style = style), coalesce = false)
        if (style.wall3d || style.behind) c.personMasks.ensure()
        _ui.update { it.copy(dynamicApplied = false, selected = null) }
    }

    /** Parede 3D: legenda presa ao cenário (mede o movimento da câmera na 1ª vez). */
    fun setWall3d(on: Boolean) {
        style { it.copy(wall3d = on) }
        if (on) c.personMasks.ensure()
    }
    fun setWallAngle(deg: Float) = style { it.copy(wallAngle = deg) }

    /** Título de gancho atrás da pessoa. */
    fun setHookBehind(on: Boolean) {
        setHook { h -> h?.copy(behind = on) }
        if (on) c.personMasks.ensure()
    }

    // ---------- meus estilos ----------
    private val myStore = com.soundless.app.subtitles.MyStyleStore(app)
    private val _myStyles = MutableStateFlow(myStore.all())
    val myStyles: StateFlow<List<com.soundless.app.subtitles.MyStyle>> = _myStyles.asStateFlow()

    /** Salva o estilo atual (fonte, cores, efeitos, transições, som) com um nome. */
    fun saveMyStyle(name: String) {
        val d = _ui.value.doc ?: return
        myStore.add(name.trim().ifBlank { "Meu estilo" }.take(32), d.style)
        _myStyles.value = myStore.all()
        _ui.update { it.copy(notice = "Estilo salvo em Meus estilos") }
    }

    fun renameMyStyle(id: String, name: String) { myStore.rename(id, name.trim().take(32)); _myStyles.value = myStore.all() }
    fun deleteMyStyle(id: String) { myStore.delete(id); _myStyles.value = myStore.all() }
    fun applyMyStyle(m: com.soundless.app.subtitles.MyStyle) = style { m.style }

    // ---------- som de entrada na prévia ----------
    private val sfx by lazy { com.soundless.app.media.SfxPlayer(app) }
    private var sfxDoc: SubtitleDoc? = null
    private var sfxStarts: LongArray = LongArray(0)
    private var lastHead = -1L

    /** Sons da prévia em ordem de tempo: os automáticos (se ligados) e os colocados à mão. */
    private var sfxEvents: List<com.soundless.app.core.SubSound> = emptyList()

    /** Chamado a cada quadro da prévia: toca cada som quando o cursor passa pelo começo dele. */
    fun onPlayhead(ms: Long, playing: Boolean) {
        val d = _ui.value.doc
        if (d == null || (d.style.sfx == com.soundless.app.core.SubSfx.None && d.sounds.isEmpty())) { lastHead = ms; return }
        if (sfxDoc !== d) {
            sfxDoc = d
            val cues = d.cues()
            val auto = if (d.style.sfx == com.soundless.app.core.SubSfx.None) emptyList()
            else com.soundless.app.core.SfxSynth.events(d, cues).map { com.soundless.app.core.SubSound(cues[it].startMs, d.style.sfx, 0, d.style.sfxDb) }
            sfxEvents = (auto + d.sounds).sortedBy { it.atMs }
            sfxStarts = sfxEvents.map { it.atMs }.toLongArray()
            sfxEvents.distinctBy { Triple(it.kind, it.durMs, it.src) }.forEach { sfx.prepare(it) }
        }
        val prev = lastHead
        lastHead = ms
        if (!playing || prev < 0 || ms <= prev || ms - prev > 400) return
        var k = java.util.Arrays.binarySearch(sfxStarts, prev + 1).let { if (it < 0) -it - 1 else it }
        while (k < sfxStarts.size && sfxStarts[k] <= ms) {
            val e = sfxEvents[k]
            sfx.play(e, k)
            k++
        }
    }

    /** Toca o som escolhido uma vez (ao escolher na lista). */
    fun previewSfx(kind: com.soundless.app.core.SubSfx, db: Float, durMs: Int = 0) = sfx.play(kind, db, 0, durMs)

    /** Ouve um som da biblioteca. */
    fun previewLib(src: String, db: Float = -10f) = sfx.playLib(src, db)

    /** Ouve um som colocado, do jeito que está (corte e volume). */
    fun previewSound(s: com.soundless.app.core.SubSound) { sfx.prepare(s); sfx.play(s, 0) }

    /** Biblioteca: sons que vêm com o app e os seus. Muda quando você importa ou apaga. */
    val library = kotlinx.coroutines.flow.MutableStateFlow(com.soundless.app.core.SoundLib.all())
    val importing = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Importa um arquivo de áudio ou vídeo: cada efeito separado por silêncio vira um som seu. */
    fun importSounds(uri: android.net.Uri, name: String) {
        if (importing.value) return
        importing.value = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val made = runCatching { com.soundless.app.media.UserSounds.import(getApplication(), uri, name) }
            importing.value = false
            library.value = com.soundless.app.core.SoundLib.all()
            made.onSuccess { list -> list.firstOrNull()?.let { previewLib(it.id) } }
                .onFailure { com.soundless.app.data.ErrorLog.record("importar sons", it) }
            val msg = made.fold({ if (it.size == 1) "1 som importado em Seus sons" else "${it.size} sons importados em Seus sons" }, { "Não deu para ler esse arquivo" })
            _ui.update { it.copy(notice = msg) }
        }
    }

    fun deleteLib(id: String) {
        com.soundless.app.media.UserSounds.delete(id)
        library.value = com.soundless.app.core.SoundLib.all()
    }

    fun renameLib(id: String, name: String) {
        com.soundless.app.media.UserSounds.rename(id, name)
        library.value = com.soundless.app.core.SoundLib.all()
        sfxDoc = null
    }

    private fun placed(l: com.soundless.app.core.LibSound, anchor: Long, db: Float = -12f) =
        com.soundless.app.core.SubSound((anchor - l.syncMs).coerceAtLeast(0), com.soundless.app.core.SubSfx.None, 0, db, l.id, l.ms)

    /** Coloca um som da biblioteca: o ponto forte dele cai na palavra escolhida (ou no cursor). */
    fun addLib(l: com.soundless.app.core.LibSound, positionMs: Long) {
        val d = _ui.value.doc ?: return
        val anchor = _ui.value.selected?.let { d.words.getOrNull(it)?.startMs } ?: positionMs
        val snd = placed(l, anchor)
        setSounds(d.sounds + snd, snd)
        previewLib(l.id, snd.db)
    }

    /** Troca o som colocado por outro, mantendo o ponto forte no mesmo lugar e o volume. */
    fun swapLib(i: Int, l: com.soundless.app.core.LibSound) {
        changeSound(i) { cur ->
            val oldSync = com.soundless.app.core.SoundLib.find(cur.src)?.syncMs ?: 0
            placed(l, cur.atMs + oldSync, cur.db)
        }
        previewLib(l.id)
    }

    /** O mesmo som em cada palavra de destaque (sem repetir em menos de 1,2 s). Depois cada um é editável. */
    fun libOnAccents(l: com.soundless.app.core.LibSound) {
        val d = _ui.value.doc ?: return
        var last = Long.MIN_VALUE / 2
        val add = d.words.filter { com.soundless.app.core.DynamicLayout.isAccent(it) }.mapNotNull { w ->
            if (w.startMs - last < 1200) return@mapNotNull null
            last = w.startMs
            placed(l, w.startMs)
        }
        setDoc(d.copy(sounds = d.sounds + add, style = d.style.copy(sfx = com.soundless.app.core.SubSfx.None)))
    }

    // ---------- sons colocados à mão ----------
    /** Som selecionado na faixa de sons (-1 = nenhum). */
    val soundSel = androidx.compose.runtime.mutableIntStateOf(-1)

    private fun setSounds(list: List<com.soundless.app.core.SubSound>, select: com.soundless.app.core.SubSound? = null) {
        val d = _ui.value.doc ?: return
        // a ordem da lista não muda ao arrastar (o índice do som selecionado fica estável);
        // a prévia e a exportação ordenam por tempo por conta própria
        setDoc(d.copy(sounds = list), coalesce = select != null && list.size == d.sounds.size)
        soundSel.intValue = select?.let { s -> list.indexOf(s) } ?: soundSel.intValue.coerceAtMost(list.lastIndex)
    }

    /**
     * Coloca um som: na palavra escolhida (se houver) ou no cursor. Sons de passagem terminam
     * na palavra, para o "whoosh" chegar junto com ela; impactos e toques começam nela.
     */
    /** Cópia de um som (duplicar). */
    fun addSoundCopy(s: com.soundless.app.core.SubSound) {
        val d = _ui.value.doc ?: return
        setSounds(d.sounds + s, s)
    }

    fun addSound(kind: com.soundless.app.core.SubSfx, positionMs: Long) {
        val d = _ui.value.doc ?: return
        val anchor = _ui.value.selected?.let { d.words.getOrNull(it)?.startMs } ?: positionMs
        val s = com.soundless.app.core.SubSound(0, kind, 0, -12f)
        val at = if (kind.group == "Passagem") anchor - s.lengthMs * 7 / 10 else anchor - 20
        val snd = s.copy(atMs = at.coerceAtLeast(0))
        setSounds(d.sounds + snd, snd)
        previewSfx(kind, snd.db)
    }

    fun changeSound(i: Int, f: (com.soundless.app.core.SubSound) -> com.soundless.app.core.SubSound) {
        val d = _ui.value.doc ?: return
        val cur = d.sounds.getOrNull(i) ?: return
        val next = f(cur)
        setSounds(d.sounds.toMutableList().also { it[i] = next }, next)
    }

    fun removeSound(i: Int) {
        val d = _ui.value.doc ?: return
        if (i !in d.sounds.indices) return
        soundSel.intValue = -1
        setSounds(d.sounds.filterIndexed { k, _ -> k != i })
    }

    fun clearSounds() { soundSel.intValue = -1; setSounds(emptyList()) }

    /** Um som em cada palavra de destaque (sem repetir em menos de 1,2 s). Depois cada um é editável. */
    fun soundsOnAccents(kind: com.soundless.app.core.SubSfx) {
        val d = _ui.value.doc ?: return
        val base = com.soundless.app.core.SubSound(0, kind, 0, -12f)
        var last = Long.MIN_VALUE / 2
        val add = d.words.filter { com.soundless.app.core.DynamicLayout.isAccent(it) }.mapNotNull { w ->
            if (w.startMs - last < 1200) return@mapNotNull null
            last = w.startMs
            val at = if (kind.group == "Passagem") w.startMs - base.lengthMs * 7 / 10 else w.startMs - 20
            base.copy(atMs = at.coerceAtLeast(0))
        }
        // o automático sai: agora cada som está no lugar e pode ser mudado ou apagado
        setDoc(d.copy(sounds = d.sounds + add, style = d.style.copy(sfx = com.soundless.app.core.SubSfx.None)))
    }

    // ---------- linha do tempo das legendas ----------
    /**
     * Novo início/fim de uma legenda (palavras [first]..[last]): as palavras de dentro são
     * reescaladas proporcionalmente, então o karaokê continua batendo. Não invade as vizinhas.
     */
    fun retimeCue(first: Int, last: Int, newStart: Long, newEnd: Long) {
        val d = _ui.value.doc ?: return
        if (first !in d.words.indices || last !in d.words.indices || last < first) return
        val oldS = d.words[first].startMs
        val oldE = d.words[last].endMs
        val minS = d.words.getOrNull(first - 1)?.endMs ?: 0L
        val maxE = d.words.getOrNull(last + 1)?.startMs ?: Long.MAX_VALUE
        var s = newStart.coerceAtLeast(minS)
        var e = newEnd.coerceAtMost(maxE)
        val minLen = 80L * (last - first + 1)
        if (e - s < minLen) { if (newStart != oldS) s = e - minLen else e = s + minLen }
        if (s < minS || e > maxE) return
        val k = (e - s).toDouble() / (oldE - oldS).coerceAtLeast(1)
        fun map(t: Long) = s + ((t - oldS) * k).toLong()
        val words = d.words.toMutableList()
        for (i in first..last) words[i] = words[i].copy(startMs = map(words[i].startMs), endMs = map(words[i].endMs).coerceAtLeast(map(words[i].startMs) + 30))
        setDoc(d.copy(words = words), coalesce = true)
    }

    private var uri: Uri? = null
    /** Pedido para o campo da palavra abrir já com o cursor e o teclado (vale uma vez). */
    val focusWordEdit = androidx.compose.runtime.mutableStateOf(false)
    private var job: Job? = null
    /** Última fonte de áudio escolhida: o "Tentar de novo" usa a mesma, sem perguntar outra vez. */
    private var lastSource: SubSource? = null
    private var saveJob: Job? = null
    private val undo = ArrayDeque<SubtitleDoc>()
    private val redo = ArrayDeque<SubtitleDoc>()
    private var lastPush = 0L

    /** Chamado quando o editor abre um arquivo. */
    fun attach(media: MediaInfo) {
        if (uri == media.uri) return
        job?.cancel()
        uri = media.uri
        undo.clear(); redo.clear()
        val doc = c.subtitles.load(media.uri)
        val dyn = doc?.words?.any { it.style.anim != null || it.lineBreak } == true
        _ui.update {
            it.copy(
                doc = doc, selected = null, phase = SubPhase.Idle, canUndo = false, canRedo = false, dynamicApplied = dyn,
                lyric = lyricStore.get(media.uri), musicMode = null, audioOnly = !media.hasVideo,
            )
        }
        loadPreviewFrame(media)
    }

    private val _previewFrame = MutableStateFlow<androidx.compose.ui.graphics.ImageBitmap?>(null)
    /** Um quadro do próprio vídeo: fundo das prévias de estilo, para ver o efeito como vai ficar. */
    val previewFrame: StateFlow<androidx.compose.ui.graphics.ImageBitmap?> = _previewFrame.asStateFlow()

    private fun loadPreviewFrame(media: MediaInfo) {
        _previewFrame.value = null
        if (!media.hasVideo) return
        viewModelScope.launch(Dispatchers.IO) {
            val bmp = runCatching {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(getApplication(), media.uri)
                    val dur = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    // um terço do vídeo: costuma ter a pessoa enquadrada, longe da abertura escura
                    r.getScaledFrameAtTime(dur / 3 * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 540, 960)
                } finally { r.release() }
            }.getOrNull()
            if (bmp != null && uri == media.uri) _previewFrame.value = bmp.asImageBitmap()
        }
    }

    private val lyricStore = com.soundless.app.core.LyricStore(app)
    private val aiEngine = com.soundless.app.ai.AiAudioEngine(app)

    fun setLyric(v: com.soundless.app.core.LyricVideo) {
        _ui.update { it.copy(lyric = v) }
        uri?.let { lyricStore.put(it, v) }
    }

    fun setMusicMode(on: Boolean) = _ui.update { it.copy(musicMode = on) }

    fun setModel(m: WhisperModel) { c.prefs.whisperModel = m.name; _ui.update { it.copy(model = m) } }
    fun setTranslation(t: com.soundless.app.subtitles.Translation) = _ui.update { it.copy(translation = t) }
    fun setLanguage(l: String) = _ui.update { it.copy(language = l) }
    fun setBurn(b: Boolean) = _ui.update { it.copy(burn = b) }
    fun setSaveSrt(b: Boolean) = _ui.update { it.copy(saveSrt = b) }

    // ---------- geração ----------

    fun setAudioSource(s: SubSource?) = _ui.update { it.copy(audioSource = s) }

    fun generate(media: MediaInfo, settings: CleanSettings, trim: TrimRange) {
        val u = _ui.value
        val source = u.audioSource ?: lastSource ?: SubSource.Treated
        lastSource = source
        _ui.update { it.copy(audioSource = null) }   // na próxima vez, pergunta de novo
        job?.cancel()
        job = viewModelScope.launch {
            try {
                // o Parakeet cobre 25 línguas europeias; nas outras (ex.: japonês) usa o Whisper
                val model = WhisperModel.Parakeet
                if (!models.isReady(model)) {
                    _ui.update { it.copy(phase = SubPhase.Working("Baixando modelo (${model.sizeMb} MB, só uma vez)", 0f)) }
                    c.downloads.run("sub_${model.name}", "modelo de legendas", { p -> _ui.update { it.copy(phase = SubPhase.Working("Baixando modelo (${model.sizeMb} MB, só uma vez)", p)) } }) { cb -> models.download(model, cb) }
                }
                // música: separa a voz da música primeiro (a IA não "inventa" letra nos solos)
                var srcMedia = media
                var srcSettings = settings
                if (source == SubSource.Voice) {
                    val sep = com.soundless.app.ai.AiSettings(separate = true, voice = 1f, music = 0f)
                    for (m in aiEngine.needed(sep)) if (!aiEngine.isReady(m)) {
                        _ui.update { it.copy(phase = SubPhase.Working("Baixando o separador de voz (${m.sizeMb} MB, só uma vez)", 0f)) }
                        c.downloads.run("ai_${m.name}", "modelo de ${m.label}", { p -> _ui.update { it.copy(phase = SubPhase.Working("Baixando o separador de voz (${m.sizeMb} MB, só uma vez)", p)) } }) { cb -> aiEngine.download(m, cb) }
                    }
                    val vocals = aiEngine.render(media, sep) { label, p -> _ui.update { it.copy(phase = SubPhase.Working("Isolando a voz · $label", p)) } }
                    srcMedia = media.copy(uri = android.net.Uri.fromFile(vocals), sampleRate = 48000, channels = 2)
                    // voz já isolada: sem redução de ruído (estragaria o canto)
                    srcSettings = CleanSettings().copy(engine = com.soundless.app.core.Engine.Off)
                }
                val musicOn = source == SubSource.Voice
                // Com o app minimizado, o Android pode tomar o decodificador de áudio de volta.
                // Nesse caso esperamos o app voltar para a frente e continuamos sozinhos.
                var attempt = 0
                var got: com.soundless.app.subtitles.Transcriber.Result? = null
                while (got == null) {
                    try {
                        got = transcriber.run(srcMedia, srcSettings, trim, model, models.file(model), u.language, if (model.isParakeet) com.soundless.app.subtitles.Translation.None else u.translation, music = musicOn, original = source == SubSource.Original) { label, p ->
                            _ui.update { it.copy(phase = SubPhase.Working(label, p)) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        if (++attempt > 3 || !interrupted(e)) throw e
                        com.soundless.app.data.ErrorLog.record("Legendas interrompidas (tentando de novo)", e)
                        if (!com.soundless.app.media.AppForeground.visible.value) {
                            _ui.update { it.copy(phase = SubPhase.Working("Pausado: volte para o app para continuar", 0f)) }
                            com.soundless.app.media.AppForeground.visible.first { it }
                        }
                        delay(400)
                    }
                }
                val res = got!!
                if (res.words.isEmpty()) {
                    _ui.update { it.copy(phase = SubPhase.Error("Não encontrei fala neste trecho.")) }
                    return@launch
                }
                val style = _ui.value.doc?.style ?: c.subtitles.lastStyle()
                // idioma "detectar": descobre pelo texto (evita traduzir inglês como se fosse português)
                val spoken = res.language.takeIf { it != "auto" }
                    ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.soundless.app.subtitles.SubTranslator.detectLanguage(res.words.joinToString(" ") { it.text.trim() })
                    } ?: "auto"
                val lang = if (u.translation == com.soundless.app.subtitles.Translation.English && !model.isParakeet) "en" else spoken
                var doc = SubtitleDoc(res.words, style, lang, res.translation, res.vocalizations, _ui.value.doc?.hook, audioSource = source.key)
                val cur = _ui.value
                if (cur.autoDynamic) {
                    doc = com.soundless.app.core.DynamicLayout.generate(doc, com.soundless.app.core.DynamicThemes.byId(cur.dynamicTheme), cur.energy)
                }
                if (cur.autoEmoji) doc = com.soundless.app.core.Emojis.auto(doc)
                // o Parakeet não traduz: a tradução para o inglês sai do tradutor do aparelho
                if (model.isParakeet && u.translation != com.soundless.app.subtitles.Translation.None) {
                    val mode = if (u.translation == com.soundless.app.subtitles.Translation.English) com.soundless.app.subtitles.SubTranslator.Mode.Replace
                    else com.soundless.app.subtitles.SubTranslator.Mode.Bilingual
                    doc = runCatching {
                        com.soundless.app.subtitles.SubTranslator.translate(doc.copy(language = spoken), "en", mode) { label, p ->
                            _ui.update { it.copy(phase = SubPhase.Working(label, p)) }
                        }
                    }.getOrElse { doc }
                }
                setDoc(doc, push = true)
                _ui.update { it.copy(phase = SubPhase.Idle, dynamicApplied = cur.autoDynamic) }
            } catch (e: CancellationException) {
                _ui.update { it.copy(phase = SubPhase.Idle) }
            } catch (e: Throwable) {
                com.soundless.app.data.ErrorLog.record("Gerar legendas", e, "Modelo ${_ui.value.model.name} · língua ${_ui.value.language}")
                val msg = when (e) {
                    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
                        "Sem conexão com a internet para baixar o modelo (só precisa na primeira vez). Conecte e tente de novo."
                    else -> e.message?.takeIf { it.isNotBlank() && !interrupted(e) }
                        ?: "A legenda parou no meio (o Android pode interromper o app minimizado). Toque em Tentar de novo."
                }
                _ui.update { it.copy(phase = SubPhase.Error(msg)) }
            }
        }
    }

    /** Falha por o Android ter tomado o decodificador ou o processamento (app em segundo plano). */
    private fun interrupted(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is android.media.MediaCodec.CodecException || t.message.isNullOrBlank() ||
                t.message?.contains("codec", ignoreCase = true) == true ||
                t.message?.contains("reclaim", ignoreCase = true) == true) return true
            t = t.cause
        }
        return false
    }

    fun cancel() {
        transcriber.abort()
        job?.cancel()
        _ui.update { it.copy(phase = SubPhase.Idle) }
    }

    fun clearAll() {
        uri?.let { c.subtitles.delete(it) }
        undo.clear(); redo.clear()
        _ui.update { it.copy(doc = null, selected = null, canUndo = false, canRedo = false) }
    }

    // ---------- edição ----------

    private fun setDoc(d: SubtitleDoc, push: Boolean = true, coalesce: Boolean = false) {
        val cur = _ui.value.doc
        if (push && cur != null) {
            val now = System.currentTimeMillis()
            if (!coalesce || now - lastPush > 700) {
                undo.addLast(cur)
                if (undo.size > 80) undo.removeFirst()
                redo.clear()
            }
            lastPush = now
        }
        _ui.update { it.copy(doc = d, canUndo = undo.isNotEmpty(), canRedo = redo.isNotEmpty()) }
        persist()
    }

    fun undo() {
        val prev = undo.removeLastOrNull() ?: return
        _ui.value.doc?.let { redo.addLast(it) }
        lastPush = 0
        _ui.update { it.copy(doc = prev, canUndo = undo.isNotEmpty(), canRedo = redo.isNotEmpty(), selected = it.selected?.takeIf { s -> s < prev.words.size }) }
        persist()
    }

    fun redo() {
        val next = redo.removeLastOrNull() ?: return
        _ui.value.doc?.let { undo.addLast(it) }
        lastPush = 0
        _ui.update { it.copy(doc = next, canUndo = undo.isNotEmpty(), canRedo = redo.isNotEmpty(), selected = it.selected?.takeIf { s -> s < next.words.size }) }
        persist()
    }

    fun style(transform: (SubtitleStyle) -> SubtitleStyle) {
        val d = _ui.value.doc ?: return
        setDoc(d.copy(style = transform(d.style)), coalesce = true)
    }

    fun select(i: Int?) = _ui.update { it.copy(selected = i) }

    fun selectRelative(delta: Int) {
        val d = _ui.value.doc ?: return
        val i = _ui.value.selected ?: return
        _ui.update { it.copy(selected = (i + delta).coerceIn(0, d.words.lastIndex)) }
    }

    private fun word(i: Int, coalesce: Boolean = true, f: (SubWord) -> SubWord) {
        val d = _ui.value.doc ?: return
        if (i !in d.words.indices) return
        setDoc(d.copy(words = d.words.toMutableList().also { it[i] = f(it[i]) }), coalesce = coalesce)
    }

    fun wordStyle(i: Int, f: (WordStyle) -> WordStyle) = word(i) { it.copy(style = f(it.style)) }
    /** Primeira palavra do bloco (legenda) que contém a palavra [i]: lá ficam os efeitos do bloco. */
    fun cueHead(i: Int): Int? {
        val d = _ui.value.doc ?: return null
        return d.cues().firstOrNull { i in it.wordIdx }?.wordIdx?.first()
    }

    fun setCueIn(i: Int, t: com.soundless.app.core.SubTransition?) { cueHead(i)?.let { h -> word(h, coalesce = false) { it.copy(cueIn = t) } } }
    fun setCueOut(i: Int, t: com.soundless.app.core.SubTransition?) { cueHead(i)?.let { h -> word(h, coalesce = false) { it.copy(cueOut = t) } } }
    fun setCueAnim(i: Int, a: com.soundless.app.core.SubAnimation?) { cueHead(i)?.let { h -> word(h, coalesce = false) { it.copy(cueAnim = a) } } }

    /**
     * Dá a CADA legenda uma entrada, saída e efeito de palavra próprios, sem repetir o da
     * legenda anterior. Fica gravado em cada legenda: dá para trocar um por um depois.
     */
    fun shuffleCueEffects() {
        val d = _ui.value.doc ?: return
        val ins = com.soundless.app.core.SubTransition.varied
        val anims = com.soundless.app.core.SubAnimation.varied
        val rnd = java.util.Random(System.nanoTime())
        var lastIn: com.soundless.app.core.SubTransition? = null
        var lastAnim: com.soundless.app.core.SubAnimation? = null
        val words = d.words.toMutableList()
        for (c in d.cues()) {
            var tin: com.soundless.app.core.SubTransition
            do { tin = ins[rnd.nextInt(ins.size)] } while (tin == lastIn)
            var an: com.soundless.app.core.SubAnimation
            do { an = anims[rnd.nextInt(anims.size)] } while (an == lastAnim)
            lastIn = tin; lastAnim = an
            val h = c.wordIdx.first()
            words[h] = words[h].copy(cueIn = tin, cueOut = com.soundless.app.core.SubTransition.exitFor(tin), cueAnim = an)
        }
        setDoc(d.copy(words = words))
    }

    /** Remove os efeitos próprios de cada legenda (todas voltam a seguir o geral). */
    fun clearCueEffects() {
        val d = _ui.value.doc ?: return
        if (d.words.none { it.cueIn != null || it.cueOut != null || it.cueAnim != null }) return
        setDoc(d.copy(words = d.words.map { it.copy(cueIn = null, cueOut = null, cueAnim = null) }))
    }

    /** Aplica o texto enquanto o usuário digita (um único passo de desfazer por palavra). */
    fun wordText(i: Int, text: String) {
        if (text.isBlank()) return
        word(i, coalesce = true) { it.copy(text = text, confidence = 1f) }
    }

    fun setMoveScope(m: MoveScope) = _ui.update { it.copy(moveScope = m) }

    /** Leva a posição (e o alinhamento) da legenda [firstWord] para TODAS as legendas do vídeo. */
    fun alignAllTo(firstWord: Int) {
        val d = _ui.value.doc ?: return
        val w = d.words.getOrNull(firstWord) ?: return
        val x = w.posX ?: d.style.positionX
        val y = w.posY ?: d.style.positionY
        val words = d.words.map { if (it.posX != null || it.posY != null) it.copy(posX = null, posY = null) else it }
        setDoc(d.copy(style = d.style.copy(positionX = x, positionY = y), words = words), coalesce = false)
    }

    fun setAutoDynamic(on: Boolean) = _ui.update { it.copy(autoDynamic = on) }

    /** Aplica (ou reaplica) o layout dinâmico com o tema e a energia escolhidos. */
    fun applyDynamic(themeId: String = _ui.value.dynamicTheme, energy: com.soundless.app.core.Energy = _ui.value.energy) {
        val d = _ui.value.doc ?: return
        val theme = com.soundless.app.core.DynamicThemes.byId(themeId)
        var next = com.soundless.app.core.DynamicLayout.generate(d, theme, energy)
        if (_ui.value.autoEmoji) next = com.soundless.app.core.Emojis.auto(com.soundless.app.core.Emojis.clear(next))
        setDoc(next)
        if (next.style.wall3d || next.anyBehind) c.personMasks.ensure()
        _ui.update { it.copy(dynamicTheme = themeId, energy = energy, dynamicApplied = true, selected = null) }
    }

    /** Volta para legenda simples (mantém o texto corrigido e o estilo geral). */
    fun clearDynamic() {
        val d = _ui.value.doc ?: return
        setDoc(com.soundless.app.core.DynamicLayout.clear(d))
        _ui.update { it.copy(dynamicApplied = false, selected = null) }
    }

    // ---------- emojis ----------

    fun setAutoEmoji(on: Boolean) {
        _ui.update { it.copy(autoEmoji = on) }
        val d = _ui.value.doc ?: return
        setDoc(if (on) com.soundless.app.core.Emojis.auto(d) else com.soundless.app.core.Emojis.clear(d))
    }

    fun setEditingHook(on: Boolean) { if (_ui.value.editingHook != on) _ui.update { it.copy(editingHook = on) } }

    fun setEmoji(i: Int, emoji: String?) = word(i, coalesce = false) { it.copy(emoji = emoji) }

    // ---------- título de gancho ----------

    fun setHook(transform: (com.soundless.app.core.HookTitle?) -> com.soundless.app.core.HookTitle?) {
        val d = _ui.value.doc ?: SubtitleDoc(style = c.subtitles.lastStyle())
        setDoc(d.copy(hook = transform(d.hook)), coalesce = true)
    }

    /** Logo do título: copia a imagem escolhida para dentro do app (o arquivo original pode sumir). */
    fun setHookImage(uri: android.net.Uri?) {
        if (uri == null) { setHook { h -> h?.copy(image = null) }; return }
        viewModelScope.launch {
            val path = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val dir = java.io.File(getApplication<Application>().filesDir, "hook_logos").apply { mkdirs() }
                    val f = java.io.File(dir, "logo_${System.currentTimeMillis()}.png")
                    getApplication<Application>().contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
                    // confirma que é uma imagem válida
                    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(f.path, o)
                    if (o.outWidth <= 0) { f.delete(); null } else f.path
                }.getOrNull()
            } ?: return@launch
            setHook { h -> (h ?: com.soundless.app.core.HookTitle("")).copy(image = path) }
        }
    }

    /** Liga/desliga o destaque da palavra [i] (com o visual de destaque do modelo/tema atual). */
    fun toggleAccent(i: Int) {
        val d = _ui.value.doc ?: return
        val u = _ui.value
        val next = com.soundless.app.core.DynamicLayout.toggleAccent(d, i, isolate = u.dynamicApplied)
        setDoc(next)
    }

    fun toggleLineBreak(i: Int) = word(i, coalesce = false) { it.copy(lineBreak = !it.lineBreak) }

    /** Alinhamento e inclinação do bloco que começa em [firstWord]. */
    fun setBlockAlign(firstWord: Int, align: Int) = word(firstWord, coalesce = false) { it.copy(align = align) }
    fun setBlockRotation(firstWord: Int, deg: Float) = word(firstWord) { it.copy(rotation = if (kotlin.math.abs(deg) < 0.3f) null else deg) }

    /**
     * Move a legenda para o centro (x, y) em frações da tela. Com escopo "Todas",
     * muda a posição geral; com "Só este bloco", só o bloco que começa em [firstWord].
     */
    /** Faixa permitida para o centro: no 3D a legenda pode sair da tela (fica presa ao cenário). */
    private fun posRange(d: SubtitleDoc) = if (d.style.wall3d) -1.5f..2.5f else 0.05f..0.95f

    fun moveTo(firstWord: Int, x: Float, y: Float) {
        val d = _ui.value.doc ?: return
        val r = posRange(d)
        val cx = x.coerceIn(r)
        val cy = y.coerceIn(r)
        if (_ui.value.moveScope == MoveScope.All) {
            // anda a partir de onde ESTA legenda está (que pode ter posição própria): todas
            // andam o mesmo tanto, sem pular para a posição geral no primeiro movimento
            val cue = d.cues().firstOrNull { firstWord in it.wordIdx }
            val (bx, by) = cue?.let { d.cuePosition(it) } ?: (d.style.positionX to d.style.positionY)
            moveAll(d.style.positionX + (cx - bx), d.style.positionY + (cy - by))
        } else {
            word(firstWord) { it.copy(posX = cx, posY = cy) }
        }
    }

    /**
     * Pinça na prévia: aumenta/diminui a legenda. Com uma palavra selecionada, só ela;
     * no modo "todas", o tamanho geral; no modo "esta legenda", só as palavras dela.
     */
    fun pinch(firstWord: Int, factor: Float) {
        val d = _ui.value.doc ?: return
        if (!factor.isFinite() || factor <= 0f) return
        val sel = _ui.value.selected?.takeIf { it in d.words.indices }
        when {
            sel != null -> word(sel) { w -> w.copy(style = w.style.copy(scale = ((w.style.scale ?: 1f) * factor).coerceIn(0.4f, 3.5f))) }
            _ui.value.moveScope == MoveScope.All ->
                setDoc(d.copy(style = d.style.copy(sizePct = (d.style.sizePct * factor).coerceIn(2f, 14f))), coalesce = true)
            else -> {
                val cue = d.cues().firstOrNull { firstWord in it.wordIdx } ?: return
                val words = d.words.toMutableList()
                for (i in cue.wordIdx) words[i] = words[i].copy(style = words[i].style.copy(scale = ((words[i].style.scale ?: 1f) * factor).coerceIn(0.4f, 3.5f)))
                setDoc(d.copy(words = words), coalesce = true)
            }
        }
    }

    /**
     * Move TODAS as legendas: muda a posição geral e desloca junto os blocos que têm
     * posição própria (o modo dinâmico dá posição a cada bloco), mantendo o desenho.
     */
    fun moveAll(x: Float, y: Float) {
        val d = _ui.value.doc ?: return
        val r = posRange(d)
        val nx = x.coerceIn(r)
        val ny = y.coerceIn(r)
        val dx = nx - d.style.positionX
        val dy = ny - d.style.positionY
        val words = if (d.words.any { it.posX != null || it.posY != null }) d.words.map { w ->
            if (w.posX == null && w.posY == null) w
            else w.copy(posX = w.posX?.let { (it + dx).coerceIn(r) }, posY = w.posY?.let { (it + dy).coerceIn(r) })
        } else d.words
        setDoc(d.copy(style = d.style.copy(positionX = nx, positionY = ny), words = words), coalesce = true)
    }

    fun resetBlockPosition(firstWord: Int) = word(firstWord, coalesce = false) { it.copy(posX = null, posY = null, align = null, rotation = null, depth = null) }

    /** Inclinação: de todas (geral) ou só desta legenda, conforme o alvo escolhido. */
    fun setRotation(firstWord: Int?, deg: Float) {
        val v = if (kotlin.math.abs(deg) < 0.3f) 0f else deg.coerceIn(-30f, 30f)
        if (_ui.value.moveScope == MoveScope.All || firstWord == null) style { it.copy(rotation = v) }
        else word(firstWord) { it.copy(rotation = v) }
    }

    /** Girar com dois dedos na prévia. */
    fun rotateBy(firstWord: Int, delta: Float) {
        val d = _ui.value.doc ?: return
        if (!delta.isFinite() || delta == 0f) return
        if (_ui.value.moveScope == MoveScope.All) { setRotation(null, d.style.rotation + delta); return }
        val cue = d.cues().firstOrNull { firstWord in it.wordIdx } ?: return
        setRotation(firstWord, d.cueRotation(cue) + delta)
    }

    /** Profundidade 3D: geral ou só desta legenda. */
    fun setDepth(firstWord: Int?, pct: Float) {
        if (_ui.value.moveScope == MoveScope.All || firstWord == null) style { it.copy(depthPct = pct) }
        else word(firstWord) { it.copy(depth = pct) }
    }

    /** Muda o estilo de TODAS as palavras da legenda que começa em [firstWord]. */
    fun blockWordStyle(firstWord: Int, f: (WordStyle) -> WordStyle) {
        val d = _ui.value.doc ?: return
        val cue = d.cues().firstOrNull { firstWord in it.wordIdx } ?: return
        val words = d.words.toMutableList()
        for (i in cue.wordIdx) words[i] = words[i].copy(style = f(words[i].style))
        setDoc(d.copy(words = words), coalesce = true)
    }

    /** Tamanho só desta legenda (todas as palavras dela, mantendo a proporção entre elas). */
    fun setBlockScale(firstWord: Int, scale: Float) {
        val d = _ui.value.doc ?: return
        val cue = d.cues().firstOrNull { firstWord in it.wordIdx } ?: return
        val old = d.words[firstWord].style.scale ?: 1f
        val f = scale / old
        if (!f.isFinite() || f <= 0f) return
        val words = d.words.toMutableList()
        for (i in cue.wordIdx) words[i] = words[i].copy(style = words[i].style.copy(scale = ((words[i].style.scale ?: 1f) * f).coerceIn(0.4f, 3.5f)))
        setDoc(d.copy(words = words), coalesce = true)
    }

    fun resetAllBlockPositions() {
        val d = _ui.value.doc ?: return
        setDoc(d.copy(words = d.words.map { it.copy(posX = null, posY = null, align = null, rotation = null, depth = null) }))
    }

    /** Primeira palavra do bloco em que a palavra [i] está (ou do bloco no instante [ms]). */
    fun blockStart(i: Int?, ms: Long): Int? {
        val d = _ui.value.doc ?: return null
        val cues = d.cues()
        val cue = if (i != null) cues.firstOrNull { i in it.wordIdx } else d.cueAt(ms, cues)
        return cue?.wordIdx?.first()
    }
    fun toggleBreak(i: Int) = word(i, coalesce = false) { it.copy(breakAfter = !it.breakAfter, joinNext = false) }

    /** A palavra [i] aparece junto com a anterior (mesmo instante). */
    fun setWithPrev(i: Int, on: Boolean) {
        if (i <= 0) return
        word(i, coalesce = false) { it.copy(withPrev = on) }
    }

    /** O que vem depois da palavra [i]: segue na linha, pula linha ou começa legenda nova. */
    fun setAfter(i: Int, after: WordAfter) = word(i, coalesce = false) {
        when (after) {
            // "junto": força a próxima palavra na MESMA legenda (mesmo que a divisão automática separasse)
            WordAfter.Continue -> it.copy(lineBreak = false, breakAfter = false, joinNext = true)
            WordAfter.NewLine -> it.copy(lineBreak = true, breakAfter = false, joinNext = true)
            WordAfter.NewCue -> it.copy(lineBreak = false, breakAfter = true, joinNext = false)
        }
    }

    /** A legenda passa a começar na palavra [i] (separa da anterior). */
    fun splitBefore(i: Int) {
        if (i <= 0) return
        word(i - 1, coalesce = false) { it.copy(breakAfter = true, joinNext = false) }
    }

    /** A legenda que termina na palavra [last] passa a incluir a próxima legenda inteira. */
    fun joinWithNext(last: Int) {
        val d = _ui.value.doc ?: return
        val cues = d.cues()
        val k = cues.indexOfFirst { last in it.wordIdx }
        val next = cues.getOrNull(k + 1) ?: return
        val words = d.words.toMutableList()
        // une as duas: nenhuma quebra entre a última desta e as palavras da próxima
        for (i in last until next.wordIdx.last()) words[i] = words[i].copy(breakAfter = false, joinNext = true)
        setDoc(d.copy(words = words))
    }
    fun resetWordStyle(i: Int) = word(i, coalesce = false) { it.copy(style = WordStyle()) }

    fun nudgeWord(i: Int, startDelta: Long, endDelta: Long) = word(i) {
        val s = (it.startMs + startDelta).coerceAtLeast(0)
        it.copy(startMs = s, endMs = (it.endMs + endDelta).coerceAtLeast(s + 40))
    }

    fun deleteWord(i: Int) {
        val d = _ui.value.doc ?: return
        if (i !in d.words.indices) return
        setDoc(d.copy(words = d.words.filterIndexed { k, _ -> k != i }))
        _ui.update { it.copy(selected = null) }
    }

    /** Aplica o estilo desta palavra a todas as palavras iguais (ignorando maiúsculas e pontuação). */
    fun applyStyleToSame(i: Int) {
        val d = _ui.value.doc ?: return
        val key = norm(d.words.getOrNull(i)?.text ?: return)
        val st = d.words[i].style
        setDoc(d.copy(words = d.words.map { if (norm(it.text) == key) it.copy(style = st) else it }))
    }

    fun resetAllWordStyles() {
        val d = _ui.value.doc ?: return
        setDoc(d.copy(words = d.words.map { it.copy(style = WordStyle()) }))
    }

    /** Desloca todas as legendas (corrige atraso/adiantamento). */
    // ---------- tradução (no aparelho) ----------

    fun setTranslateTarget(code: String) = _ui.update { it.copy(translateTo = code) }
    fun setTranslateMode(m: com.soundless.app.subtitles.SubTranslator.Mode) = _ui.update { it.copy(translateMode = m) }

    /** Traduz as legendas para [ui.translateTo]; dá para desfazer. */
    fun translate() {
        val d = _ui.value.doc ?: return
        if (d.words.isEmpty()) return
        val u = _ui.value
        job?.cancel()
        job = viewModelScope.launch {
            _ui.update { it.copy(phase = SubPhase.Working("Preparando tradução", 0f), notice = null) }
            try {
                var next = com.soundless.app.subtitles.SubTranslator.translate(d, u.translateTo, u.translateMode) { label, p ->
                    _ui.update { it.copy(phase = SubPhase.Working(label, p)) }
                }
                // a legenda trocada de idioma ganha de novo o visual dinâmico, se estava em uso
                if (u.translateMode == com.soundless.app.subtitles.SubTranslator.Mode.Replace && u.dynamicApplied) {
                    next = com.soundless.app.core.DynamicLayout.generate(next, com.soundless.app.core.DynamicThemes.byId(u.dynamicTheme), u.energy)
                    if (u.autoEmoji) next = com.soundless.app.core.Emojis.auto(next)
                }
                setDoc(next, push = true)
                val lang = com.soundless.app.subtitles.SubTranslator.languages.firstOrNull { it.code == u.translateTo }?.label ?: u.translateTo
                val fails = com.soundless.app.subtitles.SubTranslator.lastFailures
                val back = u.translateMode == com.soundless.app.subtitles.SubTranslator.Mode.Replace && next.sourceWords.isEmpty() && d.sourceWords.isNotEmpty()
                _ui.update {
                    it.copy(
                        phase = SubPhase.Idle,
                        notice = when {
                            back -> "Voltou para o idioma original."
                            fails > 0 -> "Traduzido para $lang, mas $fails frase(s) ficaram no original. Toque em Traduzir de novo para tentar."
                            else -> "Traduzido para $lang. Dá para trocar de idioma quando quiser: parte sempre do original."
                        },
                    )
                }
            } catch (e: CancellationException) {
                _ui.update { it.copy(phase = SubPhase.Idle) }
            } catch (e: Throwable) {
                com.soundless.app.data.ErrorLog.record("Traduzir legendas", e, "De ${d.language} para ${u.translateTo} · ${u.translateMode}")
                _ui.update {
                    it.copy(
                        phase = SubPhase.Idle,
                        notice = e.message?.takeIf { m -> m.contains("idioma") } ?: "Não deu para traduzir. Verifique a internet na primeira vez (para baixar o idioma).",
                    )
                }
            }
        }
    }

    fun removeTranslation() {
        val d = _ui.value.doc ?: return
        setDoc(d.copy(translation = emptyList()), push = true)
    }

    fun clearNotice() = _ui.update { it.copy(notice = null) }

    fun shiftAll(deltaMs: Long) {
        val d = _ui.value.doc ?: return
        setDoc(
            d.copy(
                words = d.words.map { it.copy(startMs = (it.startMs + deltaMs).coerceAtLeast(0), endMs = (it.endMs + deltaMs).coerceAtLeast(40)) },
                // a tradução acompanha o atraso/adiantamento
                translation = d.translation.map { it.copy(startMs = (it.startMs + deltaMs).coerceAtLeast(0), endMs = (it.endMs + deltaMs).coerceAtLeast(40)) },
            ),
            coalesce = true,
        )
    }

    /**
     * Move uma linha traduzida de bloco em bloco. [edge]: 0 = a linha toda, 1 = só o
     * começo, 2 = só o fim; [dir] = −1 (frase anterior) ou +1 (próxima). As traduções
     * vizinhas cedem o espaço.
     */
    fun moveTranslation(i: Int, edge: Int, dir: Int): Int {
        val d = _ui.value.doc ?: return i
        val line = d.translation.getOrNull(i) ?: return i
        val cues = d.cues()
        if (cues.isEmpty()) return i
        val owned = d.translationCues(cues)[i]
        var a: Int
        var b: Int
        if (owned.isNullOrEmpty()) {
            val mid = (line.startMs + line.endMs) / 2
            val k = cues.indices.minBy { kotlin.math.abs((cues[it].startMs + cues[it].endMs) / 2 - mid) }
            a = k; b = k
        } else {
            a = owned.min(); b = owned.max()
        }
        when (edge) {
            0 -> { if (a + dir !in cues.indices || b + dir !in cues.indices) return i; a += dir; b += dir }
            1 -> { a = (a + dir).coerceIn(0, b) }
            else -> { b = (b + dir).coerceIn(a, cues.lastIndex) }
        }
        val ns = d.speechOf(cues[a]).first
        val ne = d.speechOf(cues[b]).last
        val moved = line.copy(startMs = ns, endMs = ne)
        val others = d.translation.mapIndexedNotNull { j, l ->
            if (j == i) null
            else when {
                l.endMs <= ns || l.startMs >= ne -> l
                l.startMs >= ns && l.endMs <= ne -> l.copy(endMs = l.startMs) // ficou sem frase
                l.startMs < ns -> l.copy(endMs = ns)
                else -> l.copy(startMs = ne)
            }
        }
        val list = (others + moved).sortedBy { it.startMs }
        setDoc(d.copy(translation = list))
        return list.indexOfFirst { it === moved }
    }

    fun editTranslation(i: Int, text: String) {
        val d = _ui.value.doc ?: return
        val l = d.translation.getOrNull(i) ?: return
        setDoc(d.copy(translation = d.translation.toMutableList().also { it[i] = l.copy(text = text.trim()) }))
    }

    /** Busca e substitui em todo o texto. Retorna quantas palavras mudaram. */
    fun replaceAll(find: String, replace: String): Int {
        val d = _ui.value.doc ?: return 0
        val f = norm(find)
        if (f.isBlank()) return 0
        var n = 0
        val words = d.words.map { w ->
            if (norm(w.text) == f) {
                n++
                val trailing = w.text.takeLastWhile { !it.isLetterOrDigit() }
                w.copy(text = replace.trim() + trailing)
            } else w
        }
        if (n > 0) setDoc(d.copy(words = words))
        return n
    }

    fun importFont(uri: Uri, onDone: (FontEntry?, String?) -> Unit) {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { fonts.import(uri) } }
            r.onSuccess { onDone(it, null) }.onFailure { onDone(null, it.message) }
        }
    }

    fun deleteFont(id: String) {
        fonts.delete(id)
        val d = _ui.value.doc ?: return
        // quem usava a fonte volta para a padrão
        setDoc(
            d.copy(
                style = if (d.style.fontId == id) d.style.copy(fontId = SubtitleStyle().fontId) else d.style,
                words = d.words.map { if (it.style.fontId == id) it.copy(style = it.style.copy(fontId = null)) else it },
            ),
        )
    }

    private fun persist() {
        val u = uri ?: return
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(500)
            val d = _ui.value.doc ?: return@launch
            withContext(Dispatchers.IO) { c.subtitles.save(u, d) }
        }
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    override fun onCleared() {
        runCatching { sfx.release() }
        transcriber.abort()
        val u = uri
        val d = _ui.value.doc
        if (u != null && d != null) c.subtitles.save(u, d)
    }
}


/** O que acontece depois de uma palavra. */
enum class WordAfter(val label: String) { Continue("Mesma linha"), NewLine("Linha de baixo"), NewCue("Legenda nova") }
