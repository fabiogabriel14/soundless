package com.soundless.app.ui.editor

import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.offset
import com.soundless.app.ui.theme.card
import com.soundless.app.ui.theme.glass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.min
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.Monitor
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.LiveSpectrogram
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.SecondaryButton
import com.soundless.app.ui.components.SegmentMeter
import com.soundless.app.ui.components.Segmented
import com.soundless.app.ui.components.Timeline
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.icons.Ph
import com.soundless.app.core.label
import com.soundless.app.ui.subtitles.OverlayEditing
import com.soundless.app.ui.subtitles.SubtitleHost
import com.soundless.app.ui.subtitles.SubtitleOverlay
import com.soundless.app.ui.subtitles.SubtitleTools
import com.soundless.app.ui.subtitles.SubtitlesViewModel
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import java.util.Locale

/**
 * Editor: a prévia (vídeo, linha do tempo e transporte) fica FIXA no topo; só as
 * ferramentas embaixo rolam. Assim qualquer ajuste é visto na hora.
 */
@kotlin.OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@OptIn(UnstableApi::class)
@Composable
fun EditorScreen(
    vm: EditorViewModel,
    onBack: () -> Unit,
    onExport: () -> Unit,
    onOpenQueue: () -> Unit,
    subs: SubtitlesViewModel,
    subHost: SubtitleHost,
) {
    val u by vm.ui.collectAsState()
    val su by subs.ui.collectAsState()
    val media = u.media ?: return
    var tab by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(media.uri) { subs.attach(media) }
    // as legendas alimentam os cortes de vícios, o zoom nas ênfases e o volume da música
    LaunchedEffect(su.doc) { vm.onSubtitles(su.doc) }
    val pickMusic = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.setMusic(uri, displayName(vm, uri)) }

    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            position = vm.player.currentPosition
            playing = vm.player.isPlaying
            subs.onPlayhead(position, playing)
            if (!playing) vm.live.meters.decay()
        }
    }

    val modeColor by animateColorAsState(
        when (u.monitor) { Monitor.Processed -> Palette.Signal; Monitor.Original -> Palette.Raw; Monitor.Removed -> Palette.Danger },
        label = "mode",
    )
    val removed = u.cuts.gaps

    val editingSubs = tab == 2
    // fora da edição de legendas, as palavras cortadas (vícios) somem também da prévia
    val doc = remember(su.doc, removed, editingSubs) { if (editingSubs) su.doc else su.doc?.without(removed) }
    val overlay: @Composable () -> Unit = {
        if (doc != null && !doc.isEmpty) {
            SubtitleOverlay(
                subs.renderer, doc, position, if (editingSubs) su.selected else null,
                // com a ferramenta Título aberta, o gancho aparece parado (já depois da animação de entrada)
                outputMs = if (editingSubs && su.editingHook) (su.doc?.hook?.let { it.startMs + minOf(it.durationMs / 2, 1000L) } ?: 1000L)
                else vm.outputTime(position).let { if (!playing && it < 900) 900L else it },
                editing = if (editingSubs) OverlayEditing(
                    onTapWord = { i -> subs.select(i); if (i != null) vm.player.pause() },
                    onMove = { first, x, y -> subs.moveTo(first, x, y) },
                    onMoveEnd = {},
                    onDoubleTapWord = { i -> subs.select(i); subs.toggleAccent(i); vm.player.pause() },
                    onPinch = { first, f -> subs.pinch(first, f) },
                    onMoveWord = { i, dx, dy -> subs.moveWord(i, dx, dy) },
                    onRotate = { first, deg -> subs.rotateBy(first, deg) },
                ) else null,
                behindAt = vm::behindMask,
                sceneAt = vm::sceneAt,
                paused = !playing,
            )
        }
    }

    // Com o teclado aberto, o editor fica compacto: prévia menor e só o campo de texto,
    // para o que está sendo digitado ficar visível acima do teclado.
    val keyboard = WindowInsets.ime
        .getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    // a prévia ocupa no máximo ~40% da altura da tela (22% com o teclado aberto)
    // a prévia tem altura ajustável: arraste a alça abaixo dela (toque alterna pequena/grande)
    val screenH = LocalConfiguration.current.screenHeightDp
    // sem a linha separada do play, a prévia ganha a altura dela
    var stageFrac by rememberSaveable { mutableStateOf(if (screenH < 720) 0.31f else 0.37f) }
    val maxStage = (screenH * if (keyboard) 0.22f else stageFrac).dp

    // ---------- partes do editor (montadas em pé ou deitado) ----------
    val stagePart: @Composable (Dp) -> Unit = { maxStage ->
            if (media.hasVideo) {
                VideoStage(vm, media, u.monitor, modeColor, maxStage, (screenH * 0.55f).dp, u.edit.frame.aspect) {
                    overlay()
                    if (tab == 1) FxNowPill(u.cuts.fx, position)
                    Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.TopCenter) { ClipWarning(vm, playing) }
                }
            } else if (su.lyric.enabled && doc != null && !doc.isEmpty) {
                // vídeo com letra: o fundo escolhido, no formato do vídeo, com a letra por cima
                val lv = su.lyric
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val bg by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, lv) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        runCatching { com.soundless.app.core.LyricBackground.render(ctx, lv, lv.aspect.w / 3, lv.aspect.h / 3) }.getOrNull()
                    }
                }
                val h = min(maxStage, 360.dp)
                Box(Modifier.fillMaxWidth().height(h), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.fillMaxHeight().aspectRatio(lv.aspect.w.toFloat() / lv.aspect.h, matchHeightConstraintsFirst = true)
                            .clip(RoundedCornerShape(10.dp)).background(Color.Black),
                    ) {
                        bg?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                        overlay()
                    }
                }
            } else if (editingSubs && doc != null && !doc.isEmpty) {
                // áudio: prévia da legenda num quadro escuro
                Box(Modifier.fillMaxWidth().height(min(maxStage, 200.dp)).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
                    overlay()
                    Box(Modifier.padding(8.dp)) { ModeBadge(u.monitor, modeColor) }
                }
            }
    }
    // ---------- edição no modelo profissional: faixas + barra de categorias ----------
    var panel by rememberSaveable { mutableStateOf<EditorPanel?>(null) }
    LaunchedEffect(panel) { tab = panel?.tab ?: -1 }
    var selTrack by remember { mutableStateOf<Track?>(null) }
    var capSel by remember { mutableStateOf<Int?>(null) }
    // ferramenta em que o menu Legendas abre (palavra tocada: "Text"; som: "Sounds")
    var capStart by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(panel) { if (panel != EditorPanel.Captions) capStart = null }
    // bloco sendo arrastado: só na tela até soltar (o cálculo pesado roda uma vez no fim)
    var fxDraft by remember { mutableStateOf<Pair<Int, com.soundless.app.core.CamFx>?>(null) }
    var sndDraft by remember { mutableStateOf<Pair<Int, com.soundless.app.core.SubSound>?>(null) }
    val sounds = su.doc?.sounds.orEmpty()
    val cues = remember(su.doc) { su.doc?.cues().orEmpty() }
    // os gestos guardam as funções por mais tempo que uma composição: leem sempre o valor atual
    val cuesNow by rememberUpdatedState(cues)
    val soundsNow by rememberUpdatedState(sounds)
    val fxListNow by rememberUpdatedState(u.cuts.fx)
    val trackSel: TrackSel? = when (selTrack) {
        Track.Camera -> vm.fxSel.intValue.takeIf { it in u.cuts.fx.indices }?.let { TrackSel(Track.Camera, it) }
        Track.Sounds -> subs.soundSel.intValue.takeIf { it in sounds.indices }?.let { TrackSel(Track.Sounds, it) }
        Track.Captions -> capSel?.takeIf { it in cues.indices }?.let { TrackSel(Track.Captions, it) }
        Track.Music -> if (u.music.enabled) TrackSel(Track.Music, 0) else null
        else -> null
    }
    fun select(ts: TrackSel?) {
        selTrack = ts?.track
        vm.fxSel.intValue = if (ts?.track == Track.Camera) ts.index else -1
        subs.soundSel.intValue = if (ts?.track == Track.Sounds) ts.index else -1
        capSel = if (ts?.track == Track.Captions) ts.index else null
        if (ts?.track == Track.Captions) cuesNow.getOrNull(ts.index)?.let {
            // legenda tocada: direto para a edição da palavra (sem passo intermediário)
            subs.focusWordEdit.value = true
            subs.select(it.wordIdx.first())
            capStart = "Text"
            panel = EditorPanel.Captions
        }
        if (ts != null) vm.player.pause()
    }
    // legenda: a edição é o próprio menu; fechou o menu, a legenda deixa de estar selecionada
    // (nunca fica aquela barra "Editar" sozinha embaixo)
    LaunchedEffect(panel) { if (panel == null && selTrack == Track.Captions) { selTrack = null; capSel = null } }
    val fxStart = remember { mutableStateOf<com.soundless.app.core.CamFx?>(null) }
    val sndStart = remember { mutableStateOf<com.soundless.app.core.SubSound?>(null) }
    val onDrag = { ts: TrackSel, part: Int, dms: Long, begin: Boolean ->
        when (ts.track) {
            Track.Camera -> {
                if (begin) fxStart.value = fxListNow.getOrNull(ts.index)
                // a tela não anda durante o arraste: a ponta fica embaixo do dedo
                fxStart.value?.let { st -> fxDragged(st, part, dms) }?.let { nx -> fxDraft = ts.index to nx }
            }
            Track.Sounds -> {
                if (begin) sndStart.value = soundsNow.getOrNull(ts.index)
                sndStart.value?.let { st -> com.soundless.app.ui.subtitles.soundDragged(st, part, dms) }?.let { nx -> sndDraft = ts.index to nx }
            }
            else -> Unit
        }
        Unit
    }
    val filmstrip = rememberFilmstrip(media.uri, media.durationMs, media.hasVideo)
    val musicBlock = if (u.music.enabled) {
        val total = u.cuts.finalMs.takeIf { it > 0 } ?: (u.trim.end(media.durationMs) - u.trim.startMs)
        TrackBlock(vm.sourceTime(u.music.inMs), vm.sourceTime(u.music.endIn(total)), u.music.name.ifBlank { "Música" }, Color(0xFF9AD0F5), endEdge = false)
    } else null
    val tracks: @Composable (Modifier) -> Unit = { mod ->
        MultiTrack(
            durationMs = media.durationMs, positionMs = position, playing = playing,
            onSeek = vm::seekTo, onScrub = { on -> if (on) vm.player.pause() },
            trimStart = u.trim.startMs, trimEnd = u.trim.end(media.durationMs), onTrim = vm::setTrim,
            peaks = u.peaks, gaps = removed, thumbs = filmstrip, hasVideo = media.hasVideo,
            fx = if (media.hasVideo) u.cuts.fx.let { l -> fxDraft?.let { (k, f) -> l.mapIndexed { i, x -> if (i == k) f else x } } ?: l } else emptyList(),
            captions = cues.map { c ->
                val d = su.doc!!
                TrackBlock(c.startMs, c.endMs, c.wordIdx.joinToString(" ") { d.words[it].text.trim() }, Palette.Lilac, endEdge = false)
            },
            sounds = sounds.let { l -> sndDraft?.let { (k, x) -> l.mapIndexed { i, y -> if (i == k) x else y } } ?: l }.map { snd ->
                val l = com.soundless.app.core.SoundLib.find(snd.src)
                TrackBlock(snd.atMs, snd.endMs, snd.label, com.soundless.app.ui.subtitles.soundColor(snd), l?.let { snd.atMs + it.syncMs }, snd.src != null || snd.kind.stretch)
            },
            music = musicBlock,
            selected = trackSel, onSelect = ::select, onDrag = onDrag,
            onDragEnd = { ts ->
                fxDraft?.let { (k, f) -> vm.changeFx(k) { f } }; fxDraft = null
                sndDraft?.let { (k, x) -> subs.changeSound(k) { x } }; sndDraft = null
            },
            onAdd = { t ->
                when (t) {
                    Track.Camera -> panel = EditorPanel.Camera
                    Track.Captions -> panel = EditorPanel.Captions
                    Track.Sounds -> { capStart = "Sounds"; panel = EditorPanel.Captions }
                    Track.Music -> panel = EditorPanel.Music
                    else -> Unit
                }
            },
            modifier = mod.background(Color(0xF00E0E10)),
        )
    }
    val transport: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${fmtTime(position)} / ${fmtTime(media.durationMs)}",
                style = Type.Small.copy(color = Palette.TextDim, fontSize = 11.sp), maxLines = 1, modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(Palette.Text).clickable(onClick = vm::togglePlay),
                contentAlignment = Alignment.Center,
            ) { Icon(if (playing) Ph.PauseFill else Ph.PlayFill, if (playing) "Pausar" else "Tocar", tint = Palette.Bg, modifier = Modifier.size(18.dp)) }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Ph.ArrowUUpLeft, "Desfazer", vm::undo, enabled = u.canUndo, size = 36.dp)
                IconBtn(Ph.ArrowUUpRight, "Refazer", vm::redo, enabled = u.canRedo, size = 36.dp)
                IconBtn(Ph.Repeat, "Repetir", vm::toggleLoop, active = u.loop, size = 36.dp)
            }
        }
    }
    val bottomBar: @Composable () -> Unit = {
        val ts = trackSel?.takeIf { it.track != Track.Captions }
        if (ts == null) {
            MainToolbar(media.hasVideo, onOpen = { panel = it })
        } else {
            ContextToolbar(
                ts, onBack = { select(null) },
                onAction = { a ->
                    when (a) {
                        ClipAction.Adjust -> panel = when (ts.track) {
                            Track.Camera -> EditorPanel.Camera; Track.Sounds -> { capStart = "Sounds"; EditorPanel.Captions }
                            Track.Captions -> EditorPanel.Captions; Track.Music -> EditorPanel.Music; else -> null
                        }
                        ClipAction.Speed -> panel = EditorPanel.Speed
                        ClipAction.Duplicate -> when (ts.track) {
                            Track.Camera -> vm.duplicateFx(ts.index)
                            Track.Sounds -> sounds.getOrNull(ts.index)?.let { s -> subs.addSoundCopy(s.copy(atMs = s.endMs + 100)) }
                            else -> Unit
                        }
                        ClipAction.Delete -> {
                            when (ts.track) {
                                Track.Camera -> vm.removeFx(ts.index)
                                Track.Sounds -> subs.removeSound(ts.index)
                                Track.Music -> vm.removeMusic()
                                else -> Unit
                            }
                            select(null)
                        }
                        ClipAction.Preview -> u.cuts.fx.getOrNull(ts.index)?.let(vm::playFx)
                    }
                },
            )
        }
    }
    val panelPart: @Composable (EditorPanel, Modifier) -> Unit = { p, mod ->
        // folha que sobe por cima das faixas: barrinha para puxar e fechar, fundo de vidro
        val drag = remember { androidx.compose.animation.core.Animatable(0f) }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val dens = androidx.compose.ui.platform.LocalDensity.current
        val closeOrBack: (Float) -> Unit = { v ->
            scope.launch {
                if (drag.value > with(dens) { 70.dp.toPx() } || v > 900f) {
                    // fecha a partir de onde o dedo largou (sem voltar ao topo antes de descer)
                    panel = null
                } else drag.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 500f))
            }
        }
        val headerDrag = Modifier.draggable(
            rememberDraggableState { dy -> scope.launch { drag.snapTo((drag.value + dy).coerceAtLeast(0f)) } },
            androidx.compose.foundation.gestures.Orientation.Vertical,
            onDragStopped = { v -> closeOrBack(v) },
        )
        Column(
            mod.offset { androidx.compose.ui.unit.IntOffset(0, drag.value.toInt()) }
                .shadow(24.dp, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .glass(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), tint = Color(0xFC17171A)),
        ) {
            // barrinha e título: puxar (ou dar um puxão) para baixo fecha
            if (!keyboard) Column(headerDrag) {
                Box(Modifier.fillMaxWidth().height(22.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(40.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x59FFFFFF)))
                }
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(p.icon, null, tint = Palette.Signal, modifier = Modifier.size(16.dp))
                    Text(p.title, style = Type.Title, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    IconBtn(Ph.Check, "Pronto", { panel = null }, size = 40.dp)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (p) {
                    EditorPanel.Audio -> AudioTools(vm, u, playing, Modifier.fillMaxSize())
                    EditorPanel.Cuts -> CutTools(vm, u, onSeek = { ms -> vm.seekTo(ms); if (!vm.player.isPlaying) vm.togglePlay() }, onNeedSubtitles = { panel = EditorPanel.Captions }, modifier = Modifier.fillMaxSize(), words = su.doc?.words, positionMs = position, only = setOf("Text", "Auto"))
                    EditorPanel.Camera -> CutTools(vm, u, onSeek = vm::seekTo, onNeedSubtitles = { panel = EditorPanel.Captions }, modifier = Modifier.fillMaxSize(), words = su.doc?.words, positionMs = position, only = setOf("Effects"))
                    EditorPanel.Format -> CutTools(vm, u, onSeek = vm::seekTo, onNeedSubtitles = {}, modifier = Modifier.fillMaxSize(), only = setOf("Frame"))
                    EditorPanel.Captions -> SubtitleTools(subs, media, subHost, position, Modifier.fillMaxSize(), compact = keyboard, peaks = u.peaks, start = capStart)
                    EditorPanel.Music -> MusicTools(vm, u, onPick = { pickMusic.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxSize())
                    EditorPanel.Speed -> trackSel?.takeIf { it.track == Track.Camera }?.let { ts ->
                        u.cuts.fx.getOrNull(ts.index)?.let { f -> SpeedPanel(f) { nx -> vm.changeFx(ts.index) { nx } } }
                    } ?: Text("Selecione um efeito na faixa Câmera.", style = Type.Small, modifier = Modifier.padding(18.dp))
                }
            }
        }
    }
    // voltar do celular, passo a passo: fecha o menu, tira a seleção, avisa, e só então sai
    var exitArmed by remember { mutableStateOf(false) }
    LaunchedEffect(exitArmed) { if (exitArmed) { kotlinx.coroutines.delay(2500); exitArmed = false } }
    BackHandler {
        when {
            panel != null -> panel = null
            su.selected != null && trackSel == null -> subs.select(null)
            trackSel != null -> select(null)
            !exitArmed -> exitArmed = true
            else -> onBack()
        }
    }

    // fora da limpeza, sempre ouve o resultado (Antes/Depois só existe no painel de Áudio)
    LaunchedEffect(tab) { if (tab != 0 && u.monitor != Monitor.Processed) vm.setMonitor(Monitor.Processed) }

    // Deitado (largura de sobra): vídeo de um lado, faixas e ferramentas do outro.
    val conf = LocalConfiguration.current
    val landscape = conf.screenWidthDp > conf.screenHeightDp && conf.screenWidthDp >= 560
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    if (!landscape) fullscreen = false
    Box(Modifier.fillMaxSize()) {
    AmbientBackdrop(media)
    Column(Modifier.fillMaxSize()) {
        EditorTopBar(media, u.canUndo, u.canRedo, onBack, vm::undo, vm::redo, onOpenQueue, onExport, showUndo = false)
        if (fullscreen && media.hasVideo) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(8.dp)) {
                stagePart((screenH - 72).dp)
                IconBtn(Ph.X, "Sair da tela cheia", { fullscreen = false }, Modifier.align(Alignment.TopEnd), size = 40.dp)
            }
        } else if (!landscape) {
            val open = panel
            // com um painel aberto a prévia encolhe um pouco (suave) para o painel ter espaço
            val stageH by androidx.compose.animation.core.animateFloatAsState(
                if (keyboard) 0.22f else if (open != null) 0.32f else 0.40f,
                androidx.compose.animation.core.spring(dampingRatio = 0.9f, stiffness = 380f), label = "stage",
            )
            Box {
                Column {
                    Column(Modifier.padding(horizontal = 12.dp)) { stagePart((screenH * stageH).dp) }
                    if (!keyboard) transport()
                }
                // menu aberto: tocar fora dele fecha
                if (open != null && open != EditorPanel.Captions) Box(
                    Modifier.matchParentSize().clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                    ) { panel = null },
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxSize()) {
                    tracks(Modifier.weight(1f).fillMaxWidth())
                    bottomBar()
                }
                PanelSheet(open) { p -> panelPart(p, Modifier.fillMaxSize()) }
            }
        } else {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.weight(0.45f).fillMaxHeight().padding(horizontal = 12.dp)) {
                    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        stagePart(maxHeight)
                        if (media.hasVideo) IconBtn(Ph.FrameCorners, "Tela cheia", { fullscreen = true }, Modifier.align(Alignment.TopEnd).padding(6.dp), size = 36.dp)
                    }
                    transport()
                }
                Column(Modifier.weight(0.55f).fillMaxHeight().padding(end = 8.dp)) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Column(Modifier.fillMaxSize()) { tracks(Modifier.weight(1f).fillMaxWidth()); bottomBar() }
                        PanelSheet(panel) { p -> panelPart(p, Modifier.fillMaxSize()) }
                    }
                }
            }
        }
    }
    androidx.compose.animation.AnimatedVisibility(
        exitArmed,
        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 2 },
        exit = androidx.compose.animation.fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp),
    ) {
        Text(
            "Volte de novo para sair do editor",
            style = Type.Label,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xF02A2A2E)).padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
    }
}

/**
 * Painel que sobe de baixo, por cima das faixas, com mola suave; ao fechar desce e some.
 * Mantém o último painel desenhado durante a saída.
 */
@Composable
private fun PanelSheet(open: EditorPanel?, content: @Composable (EditorPanel) -> Unit) {
    var last by remember { mutableStateOf(open) }
    if (open != null) last = open
    androidx.compose.animation.AnimatedVisibility(
        visible = open != null,
        enter = androidx.compose.animation.slideInVertically(androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 420f)) { it } +
            androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(160)),
        exit = androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(220, easing = androidx.compose.animation.core.FastOutLinearInEasing)) { it } +
            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)),
        modifier = Modifier.fillMaxSize(),
    ) { last?.let { content(it) } }
}

/** As categorias da barra de baixo (cada uma abre o seu painel). */
enum class EditorPanel(val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val tab: Int, val videoOnly: Boolean = false) {
    Audio("Áudio", Ph.Waveform, 0),
    Cuts("Cortes", Ph.Scissors, 1),
    Camera("Câmera", Ph.Sparkle, 1, videoOnly = true),
    Captions("Legendas", Ph.Subtitles, 2),
    Music("Música", Ph.MusicNotes, 3),
    Format("Formato", Ph.FrameCorners, 1, videoOnly = true),
    /** Velocidade de um efeito selecionado (não aparece na barra). */
    Speed("Velocidade", Ph.Gauge, 1),
}

/** Barra de categorias (como a do CapCut): ícone + nome, rolagem para o lado. */
@Composable
private fun MainToolbar(hasVideo: Boolean, onOpen: (EditorPanel) -> Unit) {
    val items = EditorPanel.entries.filter { it != EditorPanel.Speed && (hasVideo || !it.videoOnly) }
    Row(
        Modifier.fillMaxWidth().background(Color(0xF20E0E10)).horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 6.dp).navigationBarsPadding(),
    ) {
        items.forEach { p -> ToolbarItem(p.icon, p.title) { onOpen(p) } }
    }
}

enum class ClipAction { Adjust, Speed, Duplicate, Preview, Delete }

/** Com um bloco selecionado, a barra mostra as ações dele. */
@Composable
private fun ContextToolbar(ts: TrackSel, onBack: () -> Unit, onAction: (ClipAction) -> Unit) {
    val actions = when (ts.track) {
        Track.Camera -> listOf(ClipAction.Adjust, ClipAction.Speed, ClipAction.Preview, ClipAction.Duplicate, ClipAction.Delete)
        Track.Sounds -> listOf(ClipAction.Adjust, ClipAction.Duplicate, ClipAction.Delete)
        Track.Music -> listOf(ClipAction.Adjust, ClipAction.Delete)
        else -> listOf(ClipAction.Adjust)
    }
    Row(
        Modifier.fillMaxWidth().background(Color(0xF20E0E10)).padding(horizontal = 6.dp, vertical = 6.dp).navigationBarsPadding(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.padding(end = 4.dp).size(44.dp).clip(RoundedCornerShape(12.dp)).background(Palette.Raised).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
            Icon(Ph.CaretLeft, "Voltar", tint = Palette.Text, modifier = Modifier.size(18.dp))
        }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            actions.forEach { a ->
                val (icon, name) = when (a) {
                    ClipAction.Adjust -> Ph.SlidersHorizontal to (if (ts.track == Track.Captions) "Editar" else "Ajustar")
                    ClipAction.Speed -> Ph.Gauge to "Velocidade"
                    ClipAction.Preview -> Ph.Play to "Ver"
                    ClipAction.Duplicate -> Ph.Copy to "Duplicar"
                    ClipAction.Delete -> Ph.Trash to "Apagar"
                }
                ToolbarItem(icon, name) { onAction(a) }
            }
        }
    }
}

@Composable
private fun ToolbarItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.width(66.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = Palette.Text, modifier = Modifier.size(22.dp))
        Text(label, style = Type.Small.copy(fontSize = 11.sp, color = Palette.TextDim), maxLines = 1, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Velocidade de um efeito: mais rápido = mais curto (todas as etapas juntas). */
@Composable
private fun SpeedPanel(f: com.soundless.app.core.CamFx, onChange: (com.soundless.app.core.CamFx) -> Unit) {
    val base = remember(f.atMs) { f.durMs }
    val speed = base.toFloat() / f.durMs.coerceAtLeast(1)
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Text("${f.move.label} · ${fmtSec(f.durMs.toLong())}", style = Type.Label)
        com.soundless.app.ui.components.ParamFader(
            "Velocidade", speed, 0.25f..3f, 1f, { String.format(java.util.Locale.US, "%.2fx", it).replace('.', ',') },
            { v -> onChange(f.withTotal((base / v).toLong())) }, step = 0.05f,
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0.5f, 1f, 1.5f, 2f).forEach { v ->
                com.soundless.app.ui.components.Chip("${v.toString().removeSuffix(".0").replace('.', ',')}x", kotlin.math.abs(speed - v) < 0.03f, { onChange(f.withTotal((base / v).toLong())) })
            }
        }
        Text("Mais rápido deixa o efeito mais curto; as etapas acompanham.", style = Type.Small, modifier = Modifier.padding(top = 10.dp))
    }
}

/**
 * Fundo ambiente: um quadro do vídeo reduzido a poucos pixels e ampliado com filtro
 * bilinear. O resultado parece um desfoque forte, sem custo nenhum por quadro.
 */
@Composable
private fun AmbientBackdrop(media: MediaInfo) {
    if (!media.hasVideo) return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val bmp by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, media.uri) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(ctx, media.uri)
                    val at = (media.durationMs.coerceAtMost(6000) / 3) * 1000
                    // quadro grande → reduzido aqui (alguns decodificadores recusam miniaturas minúsculas)
                    r.getScaledFrameAtTime(at, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)
                        ?.let { f -> android.graphics.Bitmap.createScaledBitmap(f, 18, (18f * f.height / f.width).toInt().coerceAtLeast(8), true).also { if (it !== f) f.recycle() } }
                } finally { r.release() }
            }.getOrNull()
        }
    }
    val a by androidx.compose.animation.core.animateFloatAsState(if (bmp != null) 1f else 0f, androidx.compose.animation.core.tween(600), label = "amb")
    bmp?.let {
        androidx.compose.foundation.Image(
            it.asImageBitmap(), null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
            alpha = a * 0.85f,
            modifier = Modifier.fillMaxSize(),
        )
        // escurece e puxa para o fundo do app embaixo, para o texto sempre ler bem
        Box(
            Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.45f), 0.55f to Color.Black.copy(alpha = 0.55f), 1f to Palette.Bg,
                ),
            ),
        )
    }
}

/** Nome do arquivo escolhido (para mostrar na aba Música). */
@OptIn(UnstableApi::class)
private fun displayName(vm: EditorViewModel, uri: android.net.Uri): String = runCatching {
    vm.getApplication<android.app.Application>().contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()?.substringBeforeLast('.') ?: "Música"

@Composable
private fun TabBar(tab: Int, hasSubs: Boolean, hasCuts: Boolean, hasMusic: Boolean, onTab: (Int) -> Unit) {
    val labels = listOf("Áudio", "Cortes", "Legendas", "Música")
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(50))
            .background(Palette.PanelSolid)
            .padding(4.dp),
    ) {
        val w = maxWidth / labels.size
        val x by androidx.compose.animation.core.animateDpAsState(
            w * tab, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 480f), label = "tabx",
        )
        Box(Modifier.offset(x = x).width(w).height(40.dp).clip(RoundedCornerShape(50)).background(Palette.Lilac))
        Row(Modifier.fillMaxWidth().height(40.dp)) {
            labels.forEachIndexed { i, label ->
                val on = tab == i
                val c by animateColorAsState(if (on) Palette.OnLilac else Palette.TextDim, label = "tabc")
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(50)).clickable { onTab(i) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = Type.Label.copy(color = c, fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Medium), maxLines = 1)
                    if (i == 1 && hasCuts || i == 2 && hasSubs || i == 3 && hasMusic) {
                        Spacer(Modifier.width(5.dp))
                        Box(Modifier.size(5.dp).clip(CircleShape).background(if (on) Palette.OnLilac else Palette.Signal))
                    }
                }
            }
        }
    }
}

fun fmtTime(ms: Long, tenths: Boolean = false): String {
    val t = ms.coerceAtLeast(0)
    val s = t / 1000
    return if (tenths) String.format(Locale.US, "%02d:%02d.%d", s / 60, s % 60, (t % 1000) / 100)
    else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
}

@Composable
private fun EditorTopBar(
    media: MediaInfo,
    canUndo: Boolean,
    canRedo: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onQueue: () -> Unit,
    onExport: () -> Unit,
    showUndo: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(Ph.ArrowLeft, "Voltar", onBack, outlined = true, size = 40.dp)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f).padding(start = 2.dp, end = 6.dp)) {
            Text(media.name, style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(fmtTime(media.durationMs), style = Type.Value.copy(color = Palette.TextFaint, fontSize = Type.Small.fontSize), maxLines = 1)
        }
        if (showUndo) {
            IconBtn(Ph.ArrowUUpLeft, "Desfazer ajuste de áudio", onUndo, enabled = canUndo, size = 40.dp)
            IconBtn(Ph.ArrowUUpRight, "Refazer ajuste de áudio", onRedo, enabled = canRedo, size = 40.dp)
        }
        IconBtn(Ph.Stack, "Fila de exportação", onQueue, size = 40.dp)
        Spacer(Modifier.width(4.dp))
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(Palette.Hero)
                .clickable(onClick = onExport)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ph.Export, null, tint = Palette.OnSignal, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Exportar", style = Type.Label.copy(color = Palette.OnSignal, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
        }
    }
}

/** Indicador discreto do que está tocando: ícone Phosphor num círculo, sem texto. */
@Composable
fun ModeBadge(monitor: Monitor, color: Color) {
    val (icon, desc) = when (monitor) {
        Monitor.Processed -> Ph.SparkleFill to "Ouvindo o som limpo"
        Monitor.Original -> Ph.WaveformFill to "Ouvindo o original"
        Monitor.Removed -> Ph.WindFill to "Ouvindo só o ruído removido"
    }
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(Palette.Bg.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = color, modifier = Modifier.size(15.dp))
    }
}

/**
 * Vídeo num TextureView com tamanho calculado por nós (proporção do vídeo dentro do
 * espaço disponível). Diferente do PlayerView, não se redimensiona sozinho quando
 * uma janela (como a de exportação) abre por cima.
 */
@OptIn(UnstableApi::class)
@Composable
private fun VideoStage(vm: EditorViewModel, media: MediaInfo, monitor: Monitor, modeColor: Color, maxHeight: Dp, largestHeight: Dp, frameAspect: Float?, overlay: @Composable () -> Unit) {
    val initial = if (media.displayWidth > 0 && media.displayHeight > 0) media.displayWidth.toFloat() / media.displayHeight else 16f / 9f
    var aspect by remember(media.uri) { mutableFloatStateOf(initial) }
    val player by vm.playerFlow.collectAsState()
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(maxHeight), contentAlignment = Alignment.Center) {
        // com outro formato (9:16, 1:1…) a prévia já mostra o quadro final
        val a = (frameAspect ?: aspect).coerceIn(0.4f, 2.5f)
        // maior retângulo com a proporção do vídeo que cabe no espaço
        val w = min(maxWidth, maxHeight * a)
        val h = w / a
        // tamanho fixo da superfície do vídeo (ver abaixo)
        val fw = min(maxWidth, maxOf(largestHeight, maxHeight) * a)
        val fh = fw / a
        val k = (w / fw).coerceAtMost(1f)
        Box(
            Modifier.size(w, h).clip(RoundedCornerShape(20.dp)).background(Color.Black)
                .border(1.dp, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x0DFFFFFF))), RoundedCornerShape(20.dp)),
        ) {
            // A superfície do vídeo tem tamanho FIXO (o da prévia no maior tamanho) e só é
            // encolhida na tela. Redimensionar a superfície a cada passo da alça fazia o player
            // redesenhar quadros (o vídeo "andava" para frente e para trás e o efeito travava).
            // um TextureView por player: quando o player é trocado, a prévia religa sozinha
            androidx.compose.runtime.key(player) {
                AndroidView(
                    factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
                    onRelease = { runCatching { player.clearVideoTextureView(it) } },
                    modifier = Modifier.align(Alignment.Center).wrapContentSize(unbounded = true).requiredSize(fw, fh)
                        .graphicsLayer { scaleX = k; scaleY = k },
                )
            }
            overlay()
            Box(Modifier.padding(8.dp)) { ModeBadge(monitor, modeColor) }
        }
    }
}

@Composable
private fun Transport(
    playing: Boolean,
    pos: Long,
    u: EditorUi,
    duration: Long,
    onPlay: () -> Unit,
    onLoop: () -> Unit,
    onMonitor: (Monitor) -> Unit,
    middle: @Composable () -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(42.dp).clip(CircleShape).background(Palette.Text).clickable(onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) Ph.PauseFill else Ph.PlayFill, if (playing) "Pausar" else "Tocar", tint = Palette.Bg, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.width(68.dp)) {
            Text(fmtTime(pos, tenths = true), style = Type.Value)
            val end = u.trim.end(duration)
            val trimmed = u.trim.startMs > 0 || end < duration
            Text(
                if (trimmed) "corte ${fmtTime(end - u.trim.startMs)}" else fmtTime(duration),
                style = Type.Small.copy(color = if (trimmed) Palette.Signal else Palette.TextFaint),
            )
        }
        Box(Modifier.weight(1f).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) { middle() }
        IconBtn(Ph.Repeat, "Repetir", onLoop, active = u.loop, size = 38.dp)
    }
}

/** Linha compacta de medição sempre visível na aba Áudio. */
@OptIn(UnstableApi::class)
@Composable
internal fun MeterStrip(vm: EditorViewModel, monitor: Monitor, playing: Boolean) {
    val m = vm.live.meters
    var red by remember { mutableFloatStateOf(0f) }
    var out by remember { mutableFloatStateOf(-90f) }
    var lufs by remember { mutableFloatStateOf(-70f) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            red = m.reductionDb; out = m.outputDb; lufs = m.shortTermLufs; err = vm.live.engineError
        }
    }
    val e = err
    if (e != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Ph.WarningCircleFill, null, tint = Palette.Danger, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(e, style = Type.Small.copy(color = Palette.Text), maxLines = 2)
        }
        return
    }
    // compacto, ao lado do play: ruído tirado em cima, nível embaixo
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (monitor == Monitor.Processed && playing) String.format(Locale.US, "−%.1f dB ruído", red) else "ruído",
                style = Type.Value.copy(color = Palette.Signal, fontSize = Type.Small.fontSize), modifier = Modifier.weight(1f),
            )
            Text(
                if (lufs > -69f && playing) String.format(Locale.US, "%.0f LUFS", lufs) else "LUFS",
                style = Type.Value.copy(color = Palette.TextDim, fontSize = Type.Small.fontSize),
            )
        }
        SegmentMeter(((out + 60f) / 60f).coerceIn(0f, 1f), if (monitor == Monitor.Processed) Palette.Signal else Palette.Raw, Modifier.fillMaxWidth().padding(top = 4.dp), segments = 20)
    }
}


/** Ferramenta Medidores: valores completos e espectrograma. */
@OptIn(UnstableApi::class)
@Composable
fun MeterPanel(vm: EditorViewModel, monitor: Monitor, playing: Boolean, spectro: Boolean, onSpectro: () -> Unit) {
    val m = vm.live.meters
    var inDb by remember { mutableFloatStateOf(-90f) }
    var outDb by remember { mutableFloatStateOf(-90f) }
    var red by remember { mutableFloatStateOf(0f) }
    var gr by remember { mutableFloatStateOf(0f) }
    var lufs by remember { mutableFloatStateOf(-70f) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            inDb = m.inputDb; outDb = m.outputDb; red = m.reductionDb; gr = m.gainReductionDb; lufs = m.shortTermLufs
        }
    }
    fun lvl(db: Float) = ((db + 60f) / 60f).coerceIn(0f, 1f)
    Column(Modifier.padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Stat("Ruído removido", if (monitor != Monitor.Processed) "0" else String.format(Locale.US, "%.1f", red), "dB", Palette.Signal, Modifier.weight(1f))
            Stat("Volume (3 s)", if (lufs <= -69f || !playing) "sem som" else String.format(Locale.US, "%.1f", lufs), "LUFS", Palette.Text, Modifier.weight(1f))
            Stat("Nivelador", String.format(Locale.US, "−%.1f", gr.coerceAtLeast(0f)), "dB", Palette.TextDim, Modifier.weight(0.8f))
        }
        Spacer(Modifier.height(14.dp))
        MeterRow("IN", lvl(inDb), Palette.Raw, inDb)
        Spacer(Modifier.height(8.dp))
        MeterRow("OUT", lvl(outDb), if (monitor == Monitor.Processed) Palette.Signal else if (monitor == Monitor.Removed) Palette.Danger else Palette.Raw, outDb)
        Spacer(Modifier.height(10.dp))
        Toggle("Mapa do som ao vivo", spectro, { onSpectro() }, hint = "Compare a entrada e a saída enquanto toca.")
        if (spectro) LiveSpectrogram(vm.live.specIn, vm.live.specOut, Modifier.fillMaxWidth())
    }
}

@Composable
private fun Stat(label: String, value: String, unit: String, color: Color, modifier: Modifier) {
    Column(modifier) {
        Overline(label)
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = Type.Title.copy(fontFamily = Type.Value.fontFamily, color = color))
            Text(" $unit", style = Type.Small, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}

@Composable
private fun MeterRow(label: String, level: Float, color: Color, db: Float) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Type.Value.copy(fontSize = 10.5.sp, color = Palette.TextFaint), modifier = Modifier.width(34.dp))
        SegmentMeter(level, color, Modifier.weight(1f))
        Text(
            if (db <= -89f) "  −∞" else String.format(Locale.US, "%4.0f", db),
            style = Type.Value.copy(color = Palette.TextFaint),
            modifier = Modifier.width(44.dp).padding(start = 8.dp),
        )
    }
}

/** Alça entre a prévia e as ferramentas: arraste para cima/baixo; toque alterna. */
@Composable
private fun StageHandle(onDrag: (Float) -> Unit, onToggle: () -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    Box(
        Modifier.fillMaxWidth().height(16.dp)
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, dy ->
                    change.consume()
                    onDrag(with(density) { dy.toDp().value })
                }
            }
            .clickable(onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(40.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x47FFFFFF)))
    }
}

/**
 * Aviso de som estourando: só aparece quando o nível de saída fica perto do máximo enquanto
 * toca (e some 2 s depois). Tocar explica o que fazer.
 */
@Composable
private fun ClipWarning(vm: EditorViewModel, playing: Boolean) {
    val m = vm.live.meters
    var lastHot by remember { mutableStateOf(0L) }
    var now by remember { mutableStateOf(0L) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(playing) {
        while (playing) {
            withFrameNanos { }
            now = System.currentTimeMillis()
            if (m.outputDb > -3f) lastHot = now
        }
    }
    val show = playing && now - lastHot < 2000 && lastHot > 0
    if (show || open) {
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(Palette.Danger.copy(alpha = 0.16f))
                .clickable { open = !open }.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Palette.Danger))
            Spacer(Modifier.width(6.dp))
            Text(if (open) "Abaixe o volume ou ligue Evitar som estourado" else "Som estourando",
                style = Type.Small.copy(color = Palette.Text), maxLines = 2)
        }
    }
}

/**
 * Ajuste fino da alça de corte tocada na linha do tempo: o tempo dela, passos de 0,1 s,
 * marcar no cursor e voltar ao vídeo inteiro. Substitui a antiga ferramenta "Início e fim".
 */
@OptIn(UnstableApi::class)
@Composable
private fun TrimFineBar(vm: EditorViewModel, u: EditorUi, durationMs: Long, isStart: Boolean, onClose: () -> Unit) {
    val end = u.trim.end(durationMs)
    val at = if (isStart) u.trim.startMs else end
    fun move(d: Long) = if (isStart) vm.setTrim(u.trim.startMs + d, u.trim.endMs) else vm.setTrim(u.trim.startMs, end + d)
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp)).background(Palette.Raised)
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(if (isStart) "Início" else "Fim", style = Type.Small)
            Text(fmtTime(at, tenths = true), style = Type.Value.copy(fontSize = Type.Label.fontSize))
        }
        IconBtn(Ph.CaretLeft, "Voltar 0,1 s", { move(-100) }, size = 36.dp)
        IconBtn(Ph.CaretRight, "Avançar 0,1 s", { move(100) }, size = 36.dp)
        IconBtn(if (isStart) Ph.ArrowLineLeft else Ph.ArrowLineRight, "Marcar no cursor", { if (isStart) vm.markIn() else vm.markOut() }, size = 36.dp)
        IconBtn(Ph.ArrowCounterClockwise, "Vídeo inteiro", { vm.clearTrim(); onClose() }, size = 36.dp)
        IconBtn(Ph.X, "Fechar", onClose, size = 36.dp)
    }
}
