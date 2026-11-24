package com.soundless.app.vedit.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import com.soundless.app.ui.components.ConfirmDialog
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.editor.fmtTime
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import com.soundless.app.vedit.Panel
import com.soundless.app.vedit.Sel
import com.soundless.app.vedit.VAudio
import com.soundless.app.vedit.VEditorViewModel
import com.soundless.app.vedit.VOverlay
import kotlin.math.abs

/** Item de uma barra de ferramentas inferior. */
data class Tool(val icon: ImageVector, val label: String, val active: Boolean = false, val enabled: Boolean = true, val onClick: () -> Unit)

/**
 * Editor de vídeo no estilo CapCut: prévia em cima, controles de reprodução, linha do
 * tempo com cursor fixo no meio e barra de ferramentas que muda conforme o que está
 * selecionado. As ferramentas abrem painéis no lugar da barra.
 */
@UnstableApi
@Composable
fun VEditorScreen(vm: VEditorViewModel, onBack: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val thumbs by vm.thumbs.cache.collectAsState()
    val p = ui.project
    var audioKind by remember { mutableStateOf(VAudio.Kind.Music) }
    var confirmExit by remember { mutableStateOf(false) }

    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris -> if (uris.isNotEmpty()) vm.addMedia(uris) }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.addAudio(it, audioKind) } }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.addImageOverlay(it) } }
    fun addMedia() = pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    fun addAudio(k: VAudio.Kind) { audioKind = k; pickAudio.launch(arrayOf("audio/*", "video/*")) }

    BackHandler {
        when {
            ui.panel != null -> vm.openPanel(null)
            ui.sel != Sel.None -> vm.select(Sel.None)
            else -> onBack()
        }
    }
    DisposableEffect(Unit) { onDispose { vm.player.pause() } }

    Column(Modifier.fillMaxSize().background(Palette.Bg)) {
        // topo: fechar · resolução · exportar
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ph.X, "Fechar", onBack)
            Text(p.name, style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
            Text(
                "${p.exportHeight}p", style = Type.Label,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Raised).clickable { vm.openPanel(Panel.Export) }.padding(horizontal = 10.dp, vertical = 6.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "Exportar", style = Type.Label.copy(color = Palette.Bg),
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Signal).clickable { vm.openPanel(Panel.Export) }.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }

        // prévia
        Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black), contentAlignment = Alignment.Center) {
            if (p.clips.isEmpty()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Adicione vídeos ou fotos", style = Type.Body)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Adicionar", style = Type.Label.copy(color = Palette.Bg),
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Signal).clickable { addMedia() }.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            } else {
                Preview(vm)
            }
        }

        // tempo · play · desfazer/refazer
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${fmtTime(ui.positionMs)} / ${fmtTime(p.durationMs)}", style = Type.Small.copy(color = Palette.Text), modifier = Modifier.weight(1f))
            Box(Modifier.size(42.dp).clip(CircleShape).clickable { vm.togglePlay() }, contentAlignment = Alignment.Center) {
                Icon(if (ui.playing) Ph.PauseFill else Ph.PlayFill, if (ui.playing) "Pausar" else "Reproduzir", tint = Palette.Text, modifier = Modifier.size(26.dp))
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                IconBtn(Ph.ArrowUUpLeft, "Desfazer", vm::undo, enabled = ui.canUndo, size = 40.dp)
                IconBtn(Ph.ArrowUUpRight, "Refazer", vm::redo, enabled = ui.canRedo, size = 40.dp)
            }
        }

        // linha do tempo
        Box(Modifier.fillMaxWidth().height(210.dp).verticalScroll(rememberScrollState())) {
            VTimeline(
                project = p, positionMs = ui.positionMs, sel = ui.sel, thumbs = thumbs, near = vm.thumbs::near,
                actions = remember(vm) {
                    TimelineActions(
                        seek = vm::seek, scrub = vm::setScrubbing, select = { s -> vm.select(s); if (s is Sel.Joint) vm.openPanel(Panel.Transition) },
                        trimClip = { id, s, d -> vm.trimClip(id, s, d) }, trimOverlay = { id, s, d -> vm.trimOverlay(id, s, d) },
                        moveOverlay = { id, d -> vm.moveOverlay(id, d) }, trimAudio = { id, s, d -> vm.trimAudio(id, s, d) },
                        moveAudio = { id, d -> vm.moveAudio(id, d) }, moveClip = vm::moveClip,
                        toggleMute = { vm.edit { it.copy(muteMain = !it.muteMain) } }, addMedia = { addMedia() },
                        gestureStart = { if (vm.player.isPlaying) vm.player.pause() },
                    )
                },
            )
        }

        // ferramentas / painel
        Box(Modifier.fillMaxWidth().background(Palette.Panel)) {
            AnimatedContent(targetState = ui.panel, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "panel") { panel ->
                if (panel != null) {
                    PanelHost(vm, panel, onClose = { vm.openPanel(null) })
                } else {
                    ToolRow(tools(vm, ui.sel, p, ::addMedia, ::addAudio) { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
                }
            }
        }
    }

    // trabalho em andamento (importar, legendas, exportar)
    ui.busy?.let { b ->
        Box(Modifier.fillMaxSize().background(Color(0xCC000000)).clickable(enabled = true) {}, contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(16.dp)).background(Palette.Panel).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(b.label, style = Type.Title, textAlign = TextAlign.Center)
                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(progress = { b.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = Palette.Signal, trackColor = Palette.Raised)
                Spacer(Modifier.height(8.dp))
                Text("${(b.progress * 100).toInt()}%", style = Type.Small)
                if (b.label.startsWith("Exportando")) {
                    Spacer(Modifier.height(12.dp))
                    Text("Cancelar", style = Type.Label.copy(color = Palette.Danger), modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.cancelExport() }.padding(10.dp))
                }
            }
        }
    }
    ui.exportDone?.let { msg ->
        ConfirmDialog("Pronto!", msg, "OK", onConfirm = { vm.clearExportDone() }, onDismiss = { vm.clearExportDone() })
    }
    ui.message?.let { msg ->
        LaunchedEffect(msg) { kotlinx.coroutines.delay(3500); vm.clearMessage() }
        Box(Modifier.fillMaxSize().padding(bottom = 90.dp), contentAlignment = Alignment.BottomCenter) {
            Text(msg, style = Type.Small.copy(color = Palette.Text), modifier = Modifier.padding(16.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Raised).padding(12.dp))
        }
    }
    if (confirmExit) ConfirmDialog("Sair?", "O projeto fica salvo.", "Sair", onConfirm = onBack, onDismiss = { confirmExit = false })
}

/** Prévia com a proporção do projeto. Textos e figurinhas podem ser arrastados, ampliados e girados com os dedos. */
@UnstableApi
@Composable
private fun Preview(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    val p = ui.project
    val latest by rememberUpdatedState(ui)
    var box by remember { mutableStateOf(IntSize(1, 1)) }
    Box(Modifier.aspectRatio(p.canvasAspect(), matchHeightConstraintsFirst = p.canvasAspect() < 1.2f).onSizeChanged { box = it }) {
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) { vm.player.setVideoSurfaceHolder(h) }
                        override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) = Unit
                        override fun surfaceDestroyed(h: SurfaceHolder) { vm.player.clearVideoSurfaceHolder(h) }
                    })
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        // seleção e gestos
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val u = latest
                    val pr = u.project
                    val w = size.width; val h = size.height
                    val active = pr.overlays.filter { u.positionMs >= it.startMs && u.positionMs < it.endMs }.sortedByDescending { it.lane }
                    val hit = active.firstOrNull { o -> vm.draw.bounds(o, w, h).let { r -> r.inset(-24f, -24f); r.contains(down.position.x, down.position.y) } }
                    val selClip = (u.sel as? Sel.Clip)?.id
                    if (hit != null && (u.sel as? Sel.Overlay)?.id != hit.id) vm.select(Sel.Overlay(hit.id))
                    var moved = 0f
                    while (true) {
                        val ev = awaitPointerEvent()
                        if (ev.changes.none { it.pressed }) break
                        val pan = ev.calculatePan()
                        val zoom = ev.calculateZoom()
                        val rot = ev.calculateRotation()
                        moved += abs(pan.x) + abs(pan.y) + abs(zoom - 1f) * 100 + abs(rot)
                        if (moved < viewConfiguration.touchSlop) continue
                        if (hit != null) {
                            vm.updateOverlay(hit.id) { o ->
                                o.copy(
                                    x = (o.x + pan.x / w).coerceIn(-0.2f, 1.2f), y = (o.y + pan.y / h).coerceIn(-0.2f, 1.2f),
                                    scale = (o.scale * zoom).coerceIn(0.1f, 8f), rotation = snapAngle(o.rotation + rot),
                                )
                            }
                            ev.changes.forEach { it.consume() }
                        } else if (selClip != null) {
                            vm.updateClip(selClip) { c ->
                                c.copy(offX = (c.offX + pan.x / w).coerceIn(-1.5f, 1.5f), offY = (c.offY + pan.y / h).coerceIn(-1.5f, 1.5f), zoom = (c.zoom * zoom).coerceIn(0.2f, 6f))
                            }
                            ev.changes.forEach { it.consume() }
                        }
                    }
                    if (moved < viewConfiguration.touchSlop && hit == null) {
                        if (u.sel is Sel.Overlay) vm.select(Sel.None) else vm.togglePlay()
                    }
                }
            },
        ) {
            val sid = (ui.sel as? Sel.Overlay)?.id ?: return@Canvas
            val o = p.overlays.firstOrNull { it.id == sid } ?: return@Canvas
            if (ui.positionMs < o.startMs || ui.positionMs >= o.endMs) return@Canvas
            val r = vm.draw.bounds(o, size.width.toInt(), size.height.toInt())
            rotate(o.rotation, Offset(r.centerX(), r.centerY())) {
                drawRect(Color.White, Offset(r.left - 8, r.top - 8), Size(r.width() + 16, r.height() + 16), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))))
            }
        }
        // guias de centro ao arrastar
        if ((ui.sel as? Sel.Overlay)?.let { id -> p.overlays.firstOrNull { it.id == id.id }?.let { abs(it.x - 0.5f) < 0.004f } } == true) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Box(Modifier.width(1.dp).fillMaxSize().background(Palette.Signal.copy(alpha = 0.6f))) }
        }
    }
}

private fun snapAngle(a: Float): Float {
    val n = ((a % 360) + 360) % 360
    listOf(0f, 90f, 180f, 270f, 360f).forEach { s -> if (abs(n - s) < 4f) return s % 360 }
    return n
}

@Composable
fun ToolRow(tools: List<Tool>) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp)) {
        tools.forEach { t ->
            Column(
                Modifier.width(66.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = t.enabled, onClick = t.onClick).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val c = when { !t.enabled -> Palette.TextFaint; t.active -> Palette.Signal; else -> Palette.Text }
                Icon(t.icon, null, tint = c, modifier = Modifier.size(22.dp))
                Spacer(Modifier.height(5.dp))
                Text(t.label, style = Type.Small.copy(color = c), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
}

@UnstableApi
private fun tools(
    vm: VEditorViewModel,
    sel: Sel,
    p: com.soundless.app.vedit.VProject,
    addMedia: () -> Unit,
    addAudio: (VAudio.Kind) -> Unit,
    addImage: () -> Unit,
): List<Tool> = when (sel) {
    is Sel.Clip -> {
        val c = p.clips.firstOrNull { it.id == sel.id }
        listOfNotNull(
            Tool(Ph.Scissors, "Dividir") { vm.split() },
            Tool(Ph.Gauge, "Velocidade", enabled = c?.isImage == false) { vm.openPanel(Panel.Speed) },
            Tool(Ph.SpeakerSimpleHigh, "Volume", enabled = c?.hasAudio == true) { vm.openPanel(Panel.Volume) },
            Tool(Ph.Sparkle, "Animação") { vm.openPanel(Panel.Animation) },
            Tool(Ph.Palette, "Filtros", active = c?.filter != null) { vm.openPanel(Panel.Filters) },
            Tool(Ph.SlidersHorizontal, "Ajustar", active = c?.adjust?.isNeutral == false) { vm.openPanel(Panel.Adjust) },
            Tool(Ph.Vibrate, "Estabilizar", active = (c?.stabilize ?: 0) > 0, enabled = c?.isImage == false) { vm.openPanel(Panel.Stabilize) },
            Tool(Ph.Crop, "Transformar") { vm.openPanel(Panel.Transform) },
            Tool(Ph.Snowflake, "Congelar", enabled = c?.isImage == false) { vm.freezeFrame() },
            Tool(Ph.Waveform, "Extrair áudio", enabled = c?.isImage == false && c.hasAudio) { vm.extractAudio() },
            Tool(Ph.MagicWand, "Reduzir ruído", active = c?.denoise == true, enabled = c?.hasAudio == true) { c?.let { cl -> vm.updateClip(cl.id, false) { it.copy(denoise = !it.denoise) } } },
            Tool(Ph.Copy, "Duplicar") { vm.duplicateSelected() },
            Tool(Ph.Trash, "Excluir") { vm.deleteSelected() },
        )
    }
    is Sel.Overlay -> {
        val o = p.overlays.firstOrNull { it.id == sel.id }
        if (o?.kind == VOverlay.Kind.Text) listOf(
            Tool(Ph.PencilSimple, "Editar") { vm.openPanel(Panel.TextEdit) },
            Tool(Ph.TextAa, "Estilo") { vm.openPanel(Panel.TextStyle) },
            Tool(Ph.Sparkle, "Animação") { vm.openPanel(Panel.Animation) },
            Tool(Ph.Scissors, "Dividir") { vm.split() },
            Tool(Ph.DropHalf, "Opacidade") { vm.openPanel(Panel.Opacity) },
            Tool(Ph.Copy, "Duplicar") { vm.duplicateSelected() },
            Tool(Ph.Trash, "Excluir") { vm.deleteSelected() },
        ) + if (o.caption) listOf(Tool(Ph.Subtitles, "Todas legendas") { vm.openPanel(Panel.Captions) }) else emptyList()
        else listOf(
            Tool(Ph.Sparkle, "Animação") { vm.openPanel(Panel.Animation) },
            Tool(Ph.DropHalf, "Opacidade") { vm.openPanel(Panel.Opacity) },
            Tool(Ph.Scissors, "Dividir") { vm.split() },
            Tool(Ph.Copy, "Duplicar") { vm.duplicateSelected() },
            Tool(Ph.Trash, "Excluir") { vm.deleteSelected() },
        )
    }
    is Sel.Audio -> {
        val a = p.audios.firstOrNull { it.id == sel.id }
        listOf(
            Tool(Ph.SpeakerSimpleHigh, "Volume") { vm.openPanel(Panel.Volume) },
            Tool(Ph.Scissors, "Dividir") { vm.split() },
            Tool(Ph.MagicWand, "Reduzir ruído", active = a?.denoise == true) { a?.let { x -> vm.updateAudio(x.id, false) { it.copy(denoise = !it.denoise) } } },
            Tool(Ph.Copy, "Duplicar") { vm.duplicateSelected() },
            Tool(Ph.Trash, "Excluir") { vm.deleteSelected() },
        )
    }
    is Sel.Joint -> listOf(Tool(Ph.FilmSlate, "Transição") { vm.openPanel(Panel.Transition) })
    Sel.None -> listOf(
        Tool(Ph.Scissors, "Editar", enabled = p.clips.isNotEmpty()) { vm.targetClip()?.let { vm.select(Sel.Clip(it.id)) } },
        Tool(Ph.MusicNotesPlus, "Música") { addAudio(VAudio.Kind.Music) },
        Tool(Ph.Microphone, "Narração") { addAudio(VAudio.Kind.Voice) },
        Tool(Ph.TextT, "Texto") { vm.addText() },
        Tool(Ph.Subtitles, "Legendas") { vm.openPanel(Panel.Captions) },
        Tool(Ph.Smiley, "Figurinhas") { vm.openPanel(Panel.Stickers) },
        Tool(Ph.Image, "Sobrepor") { addImage() },
        Tool(Ph.Palette, "Filtros", enabled = p.clips.isNotEmpty()) { vm.targetClip()?.let { vm.select(Sel.Clip(it.id)); vm.openPanel(Panel.Filters) } },
        Tool(Ph.SlidersHorizontal, "Ajustar", enabled = p.clips.isNotEmpty()) { vm.targetClip()?.let { vm.select(Sel.Clip(it.id)); vm.openPanel(Panel.Adjust) } },
        Tool(Ph.FrameCorners, "Formato") { vm.openPanel(Panel.Canvas) },
        Tool(Ph.SelectionBackground, "Fundo") { vm.openPanel(Panel.Background) },
        Tool(Ph.Plus, "Mídia") { addMedia() },
    )
}
