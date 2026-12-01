package com.soundless.app.ui.editor

import androidx.annotation.OptIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.CutStyles
import com.soundless.app.core.DisfluencyKind
import com.soundless.app.core.Frame
import com.soundless.app.core.Transition
import com.soundless.app.core.VideoEdit
import com.soundless.app.export.ExportRunner
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.ParamFader
import com.soundless.app.ui.components.PrimaryButton
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.components.ToolBar
import com.soundless.app.ui.components.ToolItem
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.card
import com.soundless.app.ui.theme.Type
import java.util.Locale

/** Painéis da aba Edição (abrem no lugar da linha do tempo, com "voltar"). */
private enum class EditPanel(val title: String) {
    Text("Cortar pelo texto"),
    Auto("Pausas e vícios"),
    Effects("Efeitos"),
    Frame("Formato"),
    Transition("Transição"),
}

/**
 * Aba Edição, no jeito dos editores de vídeo do celular: a linha do tempo com o cursor
 * parado no meio (clipes, áudio, legendas e música alinhados) e, embaixo, a barra de ações.
 * Sem nada selecionado, a barra tem as ferramentas do vídeo todo; com um clipe selecionado,
 * as ações daquele clipe (dividir, excluir, duplicar, ordem, transição).
 */
@OptIn(UnstableApi::class)
@Composable
fun CutTools(
    vm: EditorViewModel,
    u: EditorUi,
    onSeek: (Long) -> Unit,
    onNeedSubtitles: () -> Unit,
    modifier: Modifier = Modifier,
    words: List<com.soundless.app.core.SubWord>? = null,
    positionMs: Long = 0,
    onAddClips: () -> Unit = {},
    doc: com.soundless.app.core.SubtitleDoc? = null,
    onOpenTab: (Int) -> Unit = {},
) {
    val media = u.media ?: return
    val mt = androidx.compose.runtime.remember(u.montage, u.trim, media) { vm.clips() } ?: return
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    if (selected != null && mt.visible.none { it.clip.id == selected }) selected = null
    var panel by rememberSaveable { mutableStateOf<EditPanel?>(null) }
    var reorder by rememberSaveable { mutableStateOf(false) }
    val busy = u.montageWork != null
    val many = mt.visible.size > 1

    androidx.compose.animation.AnimatedContent(
        targetState = panel,
        transitionSpec = {
            (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) + androidx.compose.animation.slideInVertically { it / 8 })
                .togetherWith(androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)))
        },
        modifier = modifier,
        label = "panel",
    ) { p ->
        if (p == null) {
            Column(Modifier.fillMaxSize()) {
                u.montageWork?.let { w -> WorkBar(w) }
                Box(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)) {
                    if (reorder && many) {
                        ReorderStrip(mt, onDone = { ids -> reorder = false; vm.reorderClips(ids) }, onCancel = { reorder = false })
                    } else {
                        CapTimeline(
                            mt = mt, positionMs = positionMs, peaks = u.peaks, fileDurationMs = media.durationMs,
                            doc = doc?.without(u.cuts.gaps), musicName = u.music.takeIf { it.enabled }?.name?.ifBlank { "Música" },
                            cuts = u.cuts.marks, selected = selected, hasTransition = u.edit.transition != Transition.None,
                            onSeek = vm::seekTo, onScrubStart = { vm.player.pause() },
                            onSelect = { selected = it },
                            onTrim = { id, a, b -> vm.trimClip(id, a, b) },
                            onTrimPreview = { ms -> vm.player.pause(); vm.seekTo(ms) },
                            onToggleCut = vm::toggleCut,
                            onTransition = { panel = EditPanel.Transition },
                            onAddClip = if (media.hasVideo && !busy) onAddClips else null,
                            onReorder = { id -> selected = id; reorder = true },
                            onSubtitles = { onOpenTab(2) },
                            onMusic = { onOpenTab(3) },
                        )
                    }
                }
                val sel = mt.visible.firstOrNull { it.clip.id == selected }
                val inside = { r: LongRange -> positionMs > r.first + 150 && positionMs < r.last - 150 }
                val canSplit = media.hasVideo && !busy && mt.visible.any { inside(it.kept) } && (sel == null || inside(sel.kept))
                val e = u.edit
                val actions = if (sel == null) listOfNotNull(
                    Action(Ph.Scissors, "Dividir", enabled = canSplit) { vm.splitHere() }.takeIf { media.hasVideo },
                    Action(Ph.TextAa, "Texto", badge = e.textCuts.isNotEmpty()) { panel = EditPanel.Text },
                    Action(Ph.MagicWand, "Pausas", badge = e.pauses || e.fillers || e.repeats || e.sounds || e.retakes) { panel = EditPanel.Auto },
                    Action(Ph.Sparkle, "Efeitos", badge = e.slowZoom || e.emphasisZoom || e.followCam || e.transition != Transition.None) { panel = EditPanel.Effects }.takeIf { media.hasVideo },
                    Action(Ph.FrameCorners, "Formato", badge = e.frame != Frame.Original) { panel = EditPanel.Frame }.takeIf { media.hasVideo },
                    Action(Ph.Plus, "Adicionar", enabled = !busy, onClick = onAddClips).takeIf { media.hasVideo },
                ) else listOfNotNull(
                    Action(Ph.CaretLeft, "Voltar") { selected = null },
                    Action(Ph.Scissors, "Dividir", enabled = canSplit) { vm.splitHere() }.takeIf { media.hasVideo },
                    Action(Ph.Trash, "Excluir", enabled = many && !busy, danger = true) { vm.removeClip(sel.clip.id); selected = null },
                    Action(Ph.Copy, "Duplicar", enabled = !busy) { vm.duplicateClip(sel.clip.id) }.takeIf { media.hasVideo },
                    Action(Ph.ArrowsOutLineHorizontal, "Ordem", enabled = many && !busy) { reorder = true },
                    Action(Ph.Sparkle, "Transição", enabled = many, badge = e.transition != Transition.None) { panel = EditPanel.Transition },
                )
                ActionBar(actions)
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                PanelHeader(p.title) { panel = null }
                when (p) {
                    EditPanel.Text -> TextCutTool(vm, u, words, positionMs, onSeek, onNeedSubtitles, Modifier.weight(1f))
                    else -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp)) {
                        when (p) {
                            EditPanel.Auto -> {
                                Summary(u)
                                if (u.cuts.marks.isNotEmpty()) {
                                    Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Ph.Info, null, tint = Palette.TextFaint, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Na linha do tempo, toque num corte vermelho para manter o trecho.", style = Type.Small, modifier = Modifier.weight(1f))
                                    }
                                    val kept = u.cuts.marks.count { it.restored }
                                    if (kept > 0 || u.edit.keep.isNotEmpty()) {
                                        Chip("Voltar a cortar tudo ($kept mantido${if (kept == 1) "" else "s"})", false, { vm.restoreAllCuts() }, icon = Ph.ArrowCounterClockwise)
                                        Spacer(Modifier.height(10.dp))
                                    }
                                }
                                AutoTool(vm, u, media.hasVideo, onSeek, onNeedSubtitles)
                            }
                            EditPanel.Effects -> EffectsTool(vm, u)
                            EditPanel.Frame -> FrameTool(vm, u)
                            EditPanel.Transition -> TransitionTool(vm, u, many)
                            else -> Unit
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}

private class Action(
    val icon: ImageVector,
    val label: String,
    val enabled: Boolean = true,
    val badge: Boolean = false,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

/** Barra de ações embaixo da linha do tempo: ícone + nome, rola na horizontal se não couber. */
@Composable
private fun ActionBar(actions: List<Action>) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val itemW = maxOf(62.dp, (maxWidth - 12.dp) / actions.size.coerceAtLeast(1)).coerceAtMost(96.dp)
        androidx.compose.foundation.lazy.LazyRow(
            Modifier.fillMaxWidth().drawBehind { drawLine(Palette.Line, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(size.width, 0f), 1.dp.toPx()) },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 6.dp),
        ) {
            items(actions.size) { i ->
                val a = actions[i]
                val tint = when {
                    !a.enabled -> Palette.TextFaint.copy(alpha = 0.5f)
                    a.danger -> Palette.Danger
                    else -> Palette.Text
                }
                Column(
                    Modifier.width(itemW).clip(RoundedCornerShape(12.dp)).clickable(enabled = a.enabled, onClick = a.onClick).padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box {
                        Icon(a.icon, null, tint = tint, modifier = Modifier.size(22.dp))
                        if (a.badge) Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-2).dp).size(6.dp).clip(CircleShape).background(Palette.Signal))
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(a.label, style = Type.Small.copy(fontSize = 11.sp, color = if (a.enabled) Palette.TextDim else Palette.TextFaint.copy(alpha = 0.5f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun PanelHeader(title: String, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 12.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        com.soundless.app.ui.components.IconBtn(Ph.CaretLeft, "Voltar para a linha do tempo", onBack, size = 40.dp)
        Text(title, style = Type.Title, modifier = Modifier.weight(1f).padding(start = 2.dp))
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(Palette.Signal).clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) { Icon(Ph.Check, "Concluir", tint = Palette.Bg, modifier = Modifier.size(18.dp)) }
    }
}

@Composable
private fun WorkBar(w: MontageWork) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(w.label, style = Type.Small.copy(color = Palette.Text), modifier = Modifier.weight(1f))
            Text("${(w.progress * 100).toInt()}%", style = Type.Value.copy(color = Palette.Signal))
        }
        Spacer(Modifier.height(5.dp))
        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Line)) {
            Box(Modifier.fillMaxWidth(w.progress.coerceIn(0.02f, 1f)).fillMaxHeight().background(Palette.Signal))
        }
    }
}

/** Transição entre os clipes (a mesma dos cortes de pausas e vícios). */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransitionTool(vm: EditorViewModel, u: EditorUi, many: Boolean) {
    Text(
        if (many) "Aparece em cada emenda entre clipes e nos cortes de pausas e vícios." else "Aparece nos cortes de pausas e vícios.",
        style = Type.Small, modifier = Modifier.padding(bottom = 12.dp),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Transition.None, Transition.Fade, Transition.Flash, Transition.Whip, Transition.Impact, Transition.Shake, Transition.PunchIn, Transition.Mix).forEach { t ->
            Chip(t.label, u.edit.transition == t, { vm.updateEdit { it.copy(transition = t) }; if (t != Transition.None) vm.previewEffect() })
        }
    }
    Text(u.edit.transition.detail, style = Type.Small, modifier = Modifier.padding(top = 10.dp))
    if (u.edit.transition != Transition.None) {
        ParamFader("Intensidade", u.edit.intensity, 0f..1f, 0.5f, { "${(it * 100).toInt()}%" }, { v -> vm.updateEdit { it.copy(intensity = v) } }, step = 0.01f)
    }
}

/**
 * Mudar a ordem: os clipes viram quadradinhos; arraste um para o lugar novo e toque em
 * Pronto. O vídeo é montado de novo uma vez só, no fim.
 */
@Composable
private fun ReorderStrip(mt: com.soundless.app.core.Montage, onDone: (List<String>) -> Unit, onCancel: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val clips = mt.visible.map { it.clip }
    var order by androidx.compose.runtime.remember(mt) { mutableStateOf(clips.map { it.id }) }
    var dragId by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
    var dragDx by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val loader = androidx.compose.runtime.remember { ThumbLoader(ctx) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { loader.close() } }
    val itemW = 68.dp
    val stepPx = with(density) { (itemW + 8.dp).toPx() }
    androidx.activity.compose.BackHandler(onBack = onCancel)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Arraste para mudar a ordem", style = Type.Label, modifier = Modifier.weight(1f))
            Text("Cancelar", style = Type.Label.copy(color = Palette.TextDim), modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onCancel).padding(8.dp))
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Signal).clickable { onDone(order) }.padding(horizontal = 14.dp, vertical = 8.dp),
            ) { Text("Pronto", style = Type.Label.copy(color = Palette.Bg)) }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            order.forEachIndexed { i, id -> androidx.compose.runtime.key(id) {
                val c = clips.first { it.id == id }
                val img by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, c.uri, c.inMs) { value = loader.load(c.uri, ThumbLoader.bucket(c.inMs + 200)) }
                val lifted = dragId == id
                Box(
                    Modifier
                        .graphicsLayer {
                            translationX = if (lifted) dragDx else 0f
                            scaleX = if (lifted) 1.08f else 1f; scaleY = if (lifted) 1.08f else 1f
                        }
                        .zIndex(if (lifted) 1f else 0f)
                        .size(itemW).clip(RoundedCornerShape(10.dp)).background(Palette.RaisedSolid)
                        .border(if (lifted) 2.dp else 1.dp, if (lifted) Color.White else Palette.LineStrong, RoundedCornerShape(10.dp))
                        .pointerInput(id) {
                            detectDragGestures(
                                onDragStart = { dragId = id; dragDx = 0f },
                                onDrag = { ch, d ->
                                    ch.consume()
                                    dragDx += d.x
                                    val cur = order.indexOf(id)
                                    val target = (cur + (dragDx / stepPx).toInt()).coerceIn(0, order.lastIndex)
                                    if (target != cur) {
                                        order = order.toMutableList().apply { add(target, removeAt(cur)) }
                                        dragDx -= (target - cur) * stepPx
                                    }
                                },
                                onDragEnd = { dragId = null; dragDx = 0f },
                                onDragCancel = { dragId = null; dragDx = 0f },
                            )
                        },
                ) {
                    img?.let { androidx.compose.foundation.Image(it, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    Text(
                        "${i + 1}", style = Type.Value.copy(color = Color.White),
                        modifier = Modifier.padding(5.dp).clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 5.dp),
                    )
                    Text(secsLabel(c.keptMs), style = Type.Value.copy(color = Color.White, fontSize = Type.Small.fontSize), modifier = Modifier.align(Alignment.BottomStart).padding(5.dp))
                }
            } }
        }
    }
}

@Composable
private fun Summary(u: EditorUi) {
    val media = u.media ?: return
    val c = u.cuts
    val total = u.trim.lengthMs(media.durationMs)
    val n = (c.keep?.size ?: 1) - 1
    Row(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).card(RoundedCornerShape(12.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Overline("Vídeo final")
            Row(verticalAlignment = Alignment.Bottom) {
                Text(fmtTime(if (c.keep != null) c.finalMs else total), style = Type.Title.copy(fontFamily = Type.Value.fontFamily, color = Palette.Signal))
                if (c.removedMs > 0) Text("  −${ExportRunner.fmtSecs(c.removedMs)}", style = Type.Small, modifier = Modifier.padding(bottom = 2.dp))
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Overline("Cortes")
            Text(if (n > 0) "$n" else "—", style = Type.Title.copy(fontFamily = Type.Value.fontFamily))
        }
    }
    when {
        c.waitingAnalysis -> Status(Ph.Hourglass, (u.analysis as? AnalysisState.Running)?.let { "Ouvindo o áudio para achar as pausas… ${(it.progress * 100).toInt()}%" } ?: "Ouvindo o áudio para achar as pausas…")
        c.face is FaceState.Running -> Status(Ph.UserFocus, if (u.edit.followCam) "Seguindo o rosto pelo vídeo… ${(c.face.progress * 100).toInt()}%" else "Encontrando o rosto… ${(c.face.progress * 100).toInt()}%")
        c.face is FaceState.Ready && !c.face.found && u.edit.followFace && u.edit.movesVideo -> Status(Ph.Info, "Nenhum rosto encontrado: o enquadramento fica no centro.")
    }
}

@Composable
private fun Status(icon: ImageVector, text: String) {
    Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Palette.Signal, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = Type.Small.copy(color = Palette.Text))
    }
}

// ---------------------------------------------------------------- automático

/**
 * Cortes automáticos numa tela só: estilo pronto, o que cortar, o ritmo e a lista do que
 * foi encontrado. Os números técnicos ficam em "Ajuste fino".
 */
@OptIn(UnstableApi::class)
@Composable
private fun AutoTool(vm: EditorViewModel, u: EditorUi, video: Boolean, onSeek: (Long) -> Unit, onNeedSubtitles: () -> Unit) {
    val e = u.edit
    var fine by rememberSaveable { mutableStateOf(false) }
    StylesTool(vm, e, video)
    Overline("O que cortar", Modifier.padding(top = 18.dp))
    Toggle("Pausas", e.pauses, { on -> vm.updateEdit { it.copy(pauses = on) } }, hint = "Respeita o fim das frases.")
    Toggle("Tomadas repetidas", e.retakes, { on -> vm.updateEdit { it.copy(retakes = on) } }, hint = "Recomeçou a frase? Fica só a última.")
    Toggle("Vícios de linguagem", e.fillers, { on -> vm.updateEdit { it.copy(fillers = on) } }, hint = "“é…”, “hum”, “tipo”, “né?” soltos.")
    Toggle("Palavras repetidas", e.repeats, { on -> vm.updateEdit { it.copy(repeats = on) } }, hint = "“eu eu”, “que que”.")
    Toggle("Sons sem palavra", e.sounds, { on -> vm.updateEdit { it.copy(sounds = on) } }, hint = "Gaguejos e “ééé”.")
    if (e.pauses) {
        // ritmo: um controle só (pausa mínima e respiro andam juntos)
        val r = ((800f - e.minPauseMs) / (800f - 280f)).coerceIn(0f, 1f)
        ParamFader(
            "Ritmo", r, 0f..1f, 0.6f, { if (it < 0.34f) "natural" else if (it < 0.67f) "equilibrado" else "acelerado" },
            { v -> vm.updateEdit { it.copy(minPauseMs = (800 - v * 520).toInt(), breathMs = (170 - v * 100).toInt()) } }, step = 0.01f,
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(10.dp)).clickable { fine = !fine }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Ajuste fino", style = Type.Label, modifier = Modifier.weight(1f))
        Icon(if (fine) Ph.CaretUp else Ph.CaretDown, null, tint = Palette.TextDim, modifier = Modifier.size(16.dp))
    }
    if (fine) PausesTool(vm, u)
    FillersTool(vm, u, onSeek, onNeedSubtitles)
}

// ---------------------------------------------------------------- estilos prontos

@OptIn(UnstableApi::class)
@Composable
private fun StylesTool(vm: EditorViewModel, e: VideoEdit, video: Boolean) {
    Text(
        if (video) "Cortes e efeitos com um toque." else "Cortes com um toque.",
        style = Type.Small, modifier = Modifier.padding(bottom = 8.dp),
    )
    CutStyles.all.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { st ->
                val on = st.apply(e) == e
                Column(
                    Modifier.weight(1f).card(RoundedCornerShape(12.dp), selected = on)
                        .border(if (on) 2.dp else 1.dp, if (on) Palette.Signal else Palette.Line, RoundedCornerShape(12.dp))
                        .clickable { vm.applyCutStyle(st) }.padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(st.name, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text), modifier = Modifier.weight(1f))
                        if (on) Icon(Ph.Check, null, tint = Palette.Signal, modifier = Modifier.size(14.dp))
                    }
                    Text(st.note, style = Type.Small, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(6.dp))
    Chip("Sem cortes nem efeitos", false, { vm.updateEdit { VideoEdit(followFace = it.followFace, frame = it.frame) } }, icon = Ph.ArrowCounterClockwise)
}

// ---------------------------------------------------------------- pausas

@OptIn(UnstableApi::class)
@Composable
private fun PausesTool(vm: EditorViewModel, u: EditorUi) {
    val e = u.edit
    if (e.pauses && u.cuts.needsTranscript.not() && (u.media != null) && vm.hasWords().not()) {
        Text("Dica: gere as legendas para cortes ainda mais precisos (a IA sabe onde cada palavra começa e termina).",
            style = Type.Small.copy(color = Palette.Signal), modifier = Modifier.padding(bottom = 6.dp))
    }
    ParamFader("Pausa mínima para cortar", e.minPauseMs.toFloat(), 200f..2000f, 450f, { "${it.toInt()} ms" },
        { v -> vm.updateEdit { it.copy(minPauseMs = v.toInt()) } }, step = 10f, enabled = e.pauses,
        hint = "Menor = ritmo mais acelerado.")
    ParamFader("Respiro antes e depois", e.breathMs.toFloat(), 0f..400f, 110f, { "${it.toInt()} ms" },
        { v -> vm.updateEdit { it.copy(breathMs = v.toInt()) } }, step = 10f, enabled = e.pauses,
        hint = "Silêncio mantido em volta de cada fala.")
    ParamFader("Sensibilidade", e.sensitivity, -10f..10f, 0f, { if (kotlin.math.abs(it) < 0.5f) "automática" else String.format(Locale.US, "%+.0f dB", it) },
        { v -> vm.updateEdit { it.copy(sensitivity = v) } }, step = 1f, enabled = e.pauses,
        hint = "+ corta respirações · − só silêncio total.")
    val stale = (u.analysis as? AnalysisState.Ready)?.stale == true
    if (e.pauses && stale) {
        Spacer(Modifier.height(6.dp))
        Chip("Reanalisar com os ajustes de áudio atuais", false, { vm.analyze() }, icon = Ph.ArrowsClockwise)
    }
}

// ---------------------------------------------------------------- vícios

@kotlin.OptIn(ExperimentalLayoutApi::class)
@OptIn(UnstableApi::class)
@Composable
private fun FillersTool(vm: EditorViewModel, u: EditorUi, onSeek: (Long) -> Unit, onNeedSubtitles: () -> Unit) {
    val e = u.edit
    if (u.cuts.needsTranscript) {
        Column(
            Modifier.fillMaxWidth().padding(top = 8.dp).card(RoundedCornerShape(12.dp))
                .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)).padding(14.dp),
        ) {
            Text("Precisa das legendas", style = Type.Label)
            Text("Vícios e tomadas repetidas são achados na transcrição.", style = Type.Small, modifier = Modifier.padding(vertical = 6.dp))
            PrimaryButton(Ph.Subtitles, "Gerar legendas", onClick = onNeedSubtitles)
        }
        return
    }
    val found = u.cuts.found
    if (found.isEmpty()) return
    val counts = DisfluencyKind.entries.associateWith { k -> found.count { it.kind == k } }
    Overline("Encontrados", Modifier.padding(top = 10.dp))
    Text(
        DisfluencyKind.entries.filter { (counts[it] ?: 0) > 0 }.joinToString(" · ") { "${counts[it]} ${it.label.lowercase()}${if ((counts[it] ?: 0) > 1) "s" else ""}" } +
            ". Toque para ouvir.",
        style = Type.Small, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
    )
    found.take(200).forEach { d ->
        val active = d.id !in e.keep && when (d.kind) {
            DisfluencyKind.Filler -> e.fillers
            DisfluencyKind.Repeat -> e.repeats
            DisfluencyKind.Sound -> e.sounds
            DisfluencyKind.Retake -> e.retakes
        }
        val enabledKind = when (d.kind) { DisfluencyKind.Filler -> e.fillers; DisfluencyKind.Repeat -> e.repeats; DisfluencyKind.Sound -> e.sounds; DisfluencyKind.Retake -> e.retakes }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 3.dp).card(RoundedCornerShape(10.dp)).clickable { onSeek((d.cut.first - 900).coerceAtLeast(0)) }
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (active) Palette.Danger else Palette.TextFaint))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("“${d.text}”", style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${d.kind.label} · ${fmtTime(d.cut.first, tenths = true)}", style = Type.Small)
            }
            if (enabledKind) {
                Chip(if (active) "Cortando" else "Mantendo", active, { vm.toggleKeep(d.id) })
            }
        }
    }
    if (found.size > 200) Text("+${found.size - 200} itens", style = Type.Small, modifier = Modifier.padding(top = 6.dp))
}

// ---------------------------------------------------------------- efeitos de corte

@kotlin.OptIn(ExperimentalLayoutApi::class)
@OptIn(UnstableApi::class)
@Composable
private fun EffectsTool(vm: EditorViewModel, u: EditorUi) {
    val e = u.edit
    Text(
        "Um efeito por vez, em cada corte e no começo das frases longas. Ao escolher, a prévia toca o próximo ponto para você ver.",
        style = Type.Small, modifier = Modifier.padding(bottom = 8.dp),
    )
    // câmera que segue você (auto reframe): zoom fixo centrado no rosto o tempo todo
    Overline("Câmera que segue você")
    Toggle("Seguir o rosto com zoom", e.followCam, { on -> vm.updateEdit { it.copy(followCam = on, followFace = true) } },
        hint = "Aproxima e mantém você no centro, mesmo andando.")
    if (e.followCam) {
        ParamFader("Zoom", e.followZoom, 1.1f..2f, 1.35f, { String.format(Locale.US, "%.2f×", it) },
            { v -> vm.updateEdit { it.copy(followZoom = v) } }, step = 0.05f)
        ParamFader("Movimento", e.followSmooth, 0f..1f, 0.5f,
            { if (it < 0.25f) "colado" else if (it < 0.7f) "suave" else "firme (tripé)" },
            { v -> vm.updateEdit { it.copy(followSmooth = v) } }, step = 0.01f)
    }
    Spacer(Modifier.height(10.dp))
    Overline(if (u.montage != null) "Efeito nos cortes e entre os clipes" else "Efeito no corte")
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Transition.entries.forEach { t ->
            Chip(t.label, e.transition == t, {
                vm.updateEdit { it.copy(transition = t) }
                if (t != Transition.None) vm.previewEffect()
            })
        }
    }
    Text(e.transition.detail, style = Type.Small, modifier = Modifier.padding(top = 6.dp))
    ParamFader("Intensidade", e.intensity, 0f..1f, 0.5f, { "${(it * 100).toInt()}%" },
        { v -> vm.updateEdit { it.copy(intensity = v) } }, step = 0.01f,
        enabled = e.transition != Transition.None || e.slowZoom || e.emphasisZoom)
    Overline("Extras (somam ao efeito acima)", Modifier.padding(top = 10.dp))
    Toggle("Zoom nas palavras de ênfase", e.emphasisZoom, { on -> vm.updateEdit { it.copy(emphasisZoom = on) } },
        hint = "Zoom nas palavras enfatizadas.")
    Toggle("Aproximação lenta", e.slowZoom, { on -> vm.updateEdit { it.copy(slowZoom = on) } },
        hint = "A câmera chega mais perto devagar durante a fala.")
    Toggle("Mirar no rosto", e.followFace, { on -> vm.updateEdit { it.copy(followFace = on) } },
        hint = "Zoom na direção do rosto.")
    if (e.transition != Transition.None || e.emphasisZoom || e.slowZoom) {
        Spacer(Modifier.height(6.dp))
        Chip("Tirar todos os efeitos", false, {
            vm.updateEdit { it.copy(transition = Transition.None, emphasisZoom = false, slowZoom = false) }
        }, icon = Ph.X)
    }
}

// ---------------------------------------------------------------- formato

@OptIn(UnstableApi::class)
@Composable
private fun FrameTool(vm: EditorViewModel, u: EditorUi) {
    val e = u.edit
    Text("Muda o formato do vídeo final. O corte acompanha o rosto.", style = Type.Small, modifier = Modifier.padding(bottom = 8.dp))
    Frame.entries.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { f ->
                val on = e.frame == f
                Column(
                    Modifier.weight(1f).card(RoundedCornerShape(12.dp), selected = on)
                        .border(if (on) 2.dp else 1.dp, if (on) Palette.Signal else Palette.Line, RoundedCornerShape(12.dp))
                        .clickable { vm.updateEdit { it.copy(frame = f) } }.padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val a = f.aspect ?: u.media?.let { m -> if (m.displayHeight > 0) m.displayWidth.toFloat() / m.displayHeight else 1f } ?: 1f
                    val h = 34f
                    val w = (h * a).coerceIn(14f, 60f)
                    Box(Modifier.size(w.dp, (w / a).coerceAtMost(40f).dp).clip(RoundedCornerShape(4.dp)).border(2.dp, if (on) Palette.Signal else Palette.TextDim, RoundedCornerShape(4.dp)))
                    Spacer(Modifier.height(8.dp))
                    Text(f.label, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text))
                    Text(f.detail, style = Type.Small, maxLines = 1)
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    Toggle("Seguir o rosto", e.followFace, { on -> vm.updateEdit { it.copy(followFace = on) } },
        hint = "Mantém a pessoa no quadro.")
}
