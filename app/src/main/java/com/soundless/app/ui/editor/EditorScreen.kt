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
import androidx.compose.foundation.layout.Box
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
    onAddClips: () -> Unit = {},
) {
    val u by vm.ui.collectAsState()
    val su by subs.ui.collectAsState()
    val media = u.media ?: return
    var tab by rememberSaveable { mutableStateOf(0) }
    BackHandler { if (su.selected != null) subs.select(null) else onBack() }
    LaunchedEffect(media.uri) { subs.attach(media) }
    // as legendas alimentam os cortes de vícios, o zoom nas ênfases e o volume da música
    LaunchedEffect(su.doc) { vm.onSubtitles(su.doc) }
    // clipes novos na montagem: só eles ganham legenda (o resto foi aproveitado)
    LaunchedEffect(u.pendingTranscribe) {
        if (u.pendingTranscribe.isNotEmpty()) {
            subs.transcribeRanges(media, u.settings, u.pendingTranscribe, u.montage?.junctions().orEmpty())
            vm.clearPendingTranscribe()
        }
    }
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
                outputMs = if (editingSubs && su.editingHook) (su.doc?.hook?.startMs ?: 0L) + minOf((su.doc?.hook?.durationMs ?: 3000L) - 1, 1000L)
                else vm.outputTime(position).let { if (!playing && it < 900) 900L else it },
                editing = if (editingSubs) OverlayEditing(
                    onTapWord = { i -> subs.select(i); if (i != null) vm.player.pause() },
                    onMove = { first, x, y -> subs.moveTo(first, x, y) },
                    onMoveEnd = {},
                    onDoubleTapWord = { i -> subs.select(i); subs.toggleAccent(i); vm.player.pause() },
                    onPinch = { first, f -> subs.pinch(first, f) },
                    onMoveWord = { i, dx, dy -> subs.moveWord(i, dx, dy) },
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
    var stageFrac by rememberSaveable { mutableStateOf(if (screenH < 720) 0.24f else 0.28f) }
    val maxStage = (screenH * if (keyboard) 0.22f else stageFrac).dp

    Box(Modifier.fillMaxSize()) {
    // fundo ambiente: um quadro do próprio vídeo, minúsculo e ampliado (desfoque de graça)
    AmbientBackdrop(media)
    Column(Modifier.fillMaxSize()) {
        // desfazer/refazer de toda a edição (a aba Legendas tem o seu próprio)
        EditorTopBar(media, u.canUndo, u.canRedo, onBack, vm::undo, vm::redo, onOpenQueue, onExport, showUndo = tab != 2)

        // ---------- área fixa ----------
        Column(Modifier.padding(horizontal = 12.dp)) {
            // Edição: a linha do tempo de clipes fica embaixo; a onda e o medidor dão lugar a uma prévia maior
            val editing = tab == 0 && media.hasVideo && !keyboard
            if (media.hasVideo) {
                VideoStage(vm, media, u.monitor, modeColor, if (editing) maxStage + 82.dp else maxStage, u.edit.frame.aspect, overlay, u.montageWork)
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
            if (editing) {
                EditTransport(playing, position, vm.timelineTrim(), u, media.durationMs, vm::togglePlay, vm::toggleLoop)
            } else if (!keyboard) {
                Spacer(Modifier.height(8.dp))
                val cutting = tab == 0
                val (ts, te) = remember(u.montage, u.trim, media) { vm.timelineTrim() }
                val veils = remember(u.montage, ts, te) { u.montage?.clipCuts().orEmpty().filter { it.first > ts + 5 && it.last < te - 5 } }
                val junctions = remember(u.montage) { u.montage?.junctions().orEmpty() }
                Timeline(
                    u.peaks, media.durationMs, position, ts, te,
                    // tocado em branco; no "Antes" da limpeza, no azul do original
                    if (tab == 1 && u.monitor == Monitor.Original) modeColor else Palette.Text,
                    vm::seekTo, vm::setTimelineTrim,
                    // mesma altura em todas as abas: a prévia e a alça não pulam ao trocar de aba
                    Modifier.fillMaxWidth().height(if (media.hasVideo) 52.dp else 96.dp),
                    cuts = u.cuts.marks,
                    onToggleCut = if (cutting) vm::toggleCut else null,
                    playing = playing,
                    showZoomButtons = cutting,
                    veils = veils,
                    junctions = junctions,
                )
                Transport(playing, position, u, media.durationMs, vm::togglePlay, vm::toggleLoop, vm::setMonitor)
                // medidor só no Áudio, mas o espaço dele fica reservado nas outras abas
                Box(Modifier.fillMaxWidth().height(24.dp)) { if (tab == 1) MeterStrip(vm, u.monitor, playing) }
            }
        }
        // fora da limpeza, sempre ouve o resultado (Antes/Depois só existe no menu de ruído)
        LaunchedEffect(tab) { if (tab != 1 && u.monitor != Monitor.Processed) vm.setMonitor(Monitor.Processed) }

        // ---------- folha de vidro com as ferramentas ----------
        Column(
            Modifier
                .weight(1f)
                .padding(top = if (keyboard) 4.dp else 6.dp)
                .glass(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)),
        ) {
            if (!keyboard) StageHandle(
                onDrag = { dy -> stageFrac = (stageFrac + dy / screenH).coerceIn(0.16f, 0.55f) },
                onToggle = { stageFrac = if (stageFrac < 0.36f) 0.46f else 0.24f },
            )
            if (!keyboard) TabBar(tab, su.doc?.isEmpty == false, u.cuts.keep != null || u.edit.movesVideo || u.montage != null, u.music.enabled) { tab = it }

            // troca de aba: o painel novo entra deslizando do lado da aba tocada, o antigo sai do outro
            androidx.compose.animation.AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    val spec = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(340, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f))
                    (androidx.compose.animation.slideInHorizontally(spec) { w -> dir * w / 6 } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240, delayMillis = 60)))
                        .togetherWith(androidx.compose.animation.slideOutHorizontally(spec) { w -> -dir * w / 6 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)))
                        .using(androidx.compose.animation.SizeTransform(clip = true))
                },
                modifier = Modifier.weight(1f),
                label = "tools",
            ) { t ->
                Box(Modifier.fillMaxSize()) {
                    when (t) {
                        0 -> CutTools(
                            vm, u, onSeek = { ms -> vm.seekTo(ms); if (!vm.player.isPlaying) vm.togglePlay() }, onNeedSubtitles = { tab = 2; subHost.generate() },
                            modifier = Modifier.fillMaxSize(), words = su.doc?.words, positionMs = position, onAddClips = onAddClips,
                            doc = su.doc, onOpenTab = { tab = it }, subs = subs,
                            onPickMusic = { pickMusic.launch(arrayOf("audio/*")) },
                        )
                        1 -> AudioTools(vm, u, playing, Modifier.fillMaxSize())
                        2 -> SubtitleTools(subs, media, subHost, position, Modifier.fillMaxSize(), compact = keyboard, peaks = u.peaks)
                        else -> MusicTools(vm, u, onPick = { pickMusic.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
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
    val labels = listOf("Edição", "Áudio", "Legendas", "Música")
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x47000000))
            .border(1.dp, Color(0x14FFFFFF), RoundedCornerShape(16.dp))
            .padding(3.dp),
    ) {
        val w = maxWidth / labels.size
        val x by androidx.compose.animation.core.animateDpAsState(
            w * tab, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 480f), label = "tabx",
        )
        Box(Modifier.offset(x = x).width(w).height(40.dp).card(RoundedCornerShape(13.dp)).background(Palette.Raised))
        Row(Modifier.fillMaxWidth().height(40.dp)) {
            labels.forEachIndexed { i, label ->
                val on = tab == i
                val c by animateColorAsState(if (on) Palette.Text else Palette.TextDim, label = "tabc")
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(13.dp)).clickable { onTab(i) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = Type.Label.copy(color = c, fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Medium), maxLines = 1)
                    if (i == 0 && hasCuts || i == 2 && hasSubs || i == 3 && hasMusic) {
                        Spacer(Modifier.width(5.dp))
                        Box(Modifier.size(5.dp).clip(CircleShape).background(Palette.Signal))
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
            IconBtn(Ph.ArrowUUpLeft, "Desfazer", onUndo, enabled = canUndo, size = 40.dp)
            IconBtn(Ph.ArrowUUpRight, "Refazer", onRedo, enabled = canRedo, size = 40.dp)
        }
        IconBtn(Ph.Stack, "Fila de exportação", onQueue, size = 40.dp)
        Spacer(Modifier.width(4.dp))
        Row(
            Modifier
                .clip(RoundedCornerShape(13.dp))
                .background(Palette.Signal)
                .border(1.dp, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color.Transparent)), RoundedCornerShape(13.dp))
                .clickable(onClick = onExport)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ph.Export, null, tint = Palette.Bg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Exportar", style = Type.Label.copy(color = Palette.Bg, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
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
private fun VideoStage(vm: EditorViewModel, media: MediaInfo, monitor: Monitor, modeColor: Color, maxHeight: Dp, frameAspect: Float?, overlay: @Composable () -> Unit, work: MontageWork? = null) {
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
        Box(
            Modifier.size(w, h).clip(RoundedCornerShape(20.dp)).background(Color.Black)
                .border(1.dp, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x0DFFFFFF))), RoundedCornerShape(20.dp)),
        ) {
            // um TextureView por player: quando o player é trocado, a prévia religa sozinha
            androidx.compose.runtime.key(player) {
                AndroidView(
                    factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
                    onRelease = { runCatching { player.clearVideoTextureView(it) } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            overlay()
            Box(Modifier.padding(8.dp)) { ModeBadge(monitor, modeColor) }
            // juntando os clipes: a prévia espera, com o andamento por cima
            androidx.compose.animation.AnimatedVisibility(work != null, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut(), modifier = Modifier.fillMaxSize()) {
                val wk = work ?: MontageWork("", 0f)
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(12.dp)) {
                        Text("${(wk.progress * 100).toInt()}%", style = Type.Title.copy(fontFamily = Type.Value.fontFamily, color = Palette.Signal))
                        Text(wk.label, style = Type.Small.copy(color = Palette.Text), modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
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
) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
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
        Spacer(Modifier.weight(1f))
        IconBtn(Ph.Repeat, "Repetir", onLoop, active = u.loop, size = 38.dp)
    }
}

/**
 * Transporte da Edição: tempo atual / duração final à esquerda, tocar no centro e repetir à
 * direita (como nos editores de vídeo). Mesma altura somada da onda + transporte + medidor
 * das outras abas menos o que a prévia ganhou, para a folha de ferramentas não pular.
 */
@Composable
private fun EditTransport(playing: Boolean, pos: Long, bounds: Pair<Long, Long>, u: EditorUi, duration: Long, onPlay: () -> Unit, onLoop: () -> Unit) {
    val finalMs = if (u.cuts.keep != null) u.cuts.finalMs else (bounds.second - bounds.first)
    Box(Modifier.fillMaxWidth().height(48.dp + 8.dp + 52.dp + 24.dp - 82.dp).padding(top = 2.dp)) {
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
            Text(fmtTime(vm_outputTime(u, pos, bounds)), style = Type.Value)
            Text(" / ${fmtTime(finalMs)}", style = Type.Value.copy(color = Palette.TextFaint))
        }
        Box(
            Modifier.align(Alignment.Center).size(44.dp).clip(CircleShape).clickable(onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) { Icon(if (playing) Ph.PauseFill else Ph.PlayFill, if (playing) "Pausar" else "Tocar", tint = Palette.Text, modifier = Modifier.size(26.dp)) }
        IconBtn(Ph.Repeat, "Repetir", onLoop, active = u.loop, size = 36.dp, modifier = Modifier.align(Alignment.CenterEnd))
    }
}

/** Tempo do vídeo final no ponto atual (pula o que foi cortado). */
private fun vm_outputTime(u: EditorUi, pos: Long, bounds: Pair<Long, Long>): Long {
    val k = u.cuts.keep ?: return (pos - bounds.first).coerceAtLeast(0)
    var acc = 0L
    for (s in k) { if (pos < s.first) return acc; if (pos < s.last) return acc + (pos - s.first); acc += s.last - s.first }
    return acc
}

/** Linha compacta de medição sempre visível na aba Áudio. */
@OptIn(UnstableApi::class)
@Composable
private fun MeterStrip(vm: EditorViewModel, monitor: Monitor, playing: Boolean) {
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
    err?.let {
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Ph.WarningCircleFill, null, tint = Palette.Danger, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(it, style = Type.Small.copy(color = Palette.Text))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (monitor == Monitor.Processed && playing) String.format(Locale.US, "−%.1f dB ruído", red) else "— ruído",
            style = Type.Value.copy(color = Palette.Signal, fontSize = Type.Small.fontSize), modifier = Modifier.width(98.dp),
        )
        SegmentMeter(((out + 60f) / 60f).coerceIn(0f, 1f), if (monitor == Monitor.Processed) Palette.Signal else Palette.Raw, Modifier.weight(1f), segments = 24)
        Text(
            if (lufs > -69f && playing) String.format(Locale.US, "%.0f LUFS", lufs) else "— LUFS",
            style = Type.Value.copy(color = Palette.TextDim, fontSize = Type.Small.fontSize), modifier = Modifier.width(72.dp).padding(start = 8.dp),
        )
    }
}

/** Ferramenta Corte: marcar início/fim no ponto atual, pular, limpar. */
@OptIn(UnstableApi::class)
@Composable
fun TrimTool(vm: EditorViewModel, u: EditorUi) {
    val media = u.media ?: return
    val end = u.trim.end(media.durationMs)
    Text(
        "Arraste as alças nas pontas da linha do tempo, ou use os botões no ponto em que o vídeo está.",
        style = Type.Small, modifier = Modifier.padding(vertical = 6.dp),
    )
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Overline("Início")
            Text(fmtTime(u.trim.startMs, tenths = true), style = Type.Value)
        }
        Column(Modifier.weight(1f)) {
            Overline("Fim")
            Text(fmtTime(end, tenths = true), style = Type.Value)
        }
        Column(Modifier.weight(1f)) {
            Overline("Duração")
            Text(fmtTime(end - u.trim.startMs, tenths = true), style = Type.Value.copy(color = Palette.Signal))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton(Ph.ArrowLineLeft, "Início aqui", Modifier.weight(1f), onClick = vm::markIn)
        SecondaryButton(Ph.ArrowLineRight, "Fim aqui", Modifier.weight(1f), onClick = vm::markOut)
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton(null, "−5 s", Modifier.weight(1f)) { vm.nudge(-5000) }
        SecondaryButton(null, "+5 s", Modifier.weight(1f)) { vm.nudge(5000) }
        SecondaryButton(Ph.X, "Sem corte", Modifier.weight(1f), enabled = !u.trim.isFull(media.durationMs), onClick = vm::clearTrim)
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
            Stat("Ruído removido", if (monitor != Monitor.Processed) "—" else String.format(Locale.US, "%.1f", red), "dB", Palette.Signal, Modifier.weight(1f))
            Stat("Loudness (3 s)", if (lufs <= -69f || !playing) "—" else String.format(Locale.US, "%.1f", lufs), "LUFS", Palette.Text, Modifier.weight(1f))
            Stat("Nivelador", String.format(Locale.US, "−%.1f", gr.coerceAtLeast(0f)), "dB", Palette.TextDim, Modifier.weight(0.8f))
        }
        Spacer(Modifier.height(14.dp))
        MeterRow("IN", lvl(inDb), Palette.Raw, inDb)
        Spacer(Modifier.height(8.dp))
        MeterRow("OUT", lvl(outDb), if (monitor == Monitor.Processed) Palette.Signal else if (monitor == Monitor.Removed) Palette.Danger else Palette.Raw, outDb)
        Spacer(Modifier.height(10.dp))
        Toggle("Espectrograma ao vivo", spectro, { onSpectro() }, hint = "Compare a entrada e a saída enquanto toca.")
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
