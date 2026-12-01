package com.soundless.app.ui.editor

import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.layout.aspectRatio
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
    Transition("Transições"),
}

/**
 * Aba Edição, no jeito do CapCut: a linha do tempo com o cursor parado no meio (vídeo,
 * áudio, legendas, título e música alinhados) e a barra de ações embaixo, que muda conforme
 * o que está selecionado: nada (ferramentas do vídeo todo), um clipe, uma legenda ou o título.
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
    subs: com.soundless.app.ui.subtitles.SubtitlesViewModel? = null,
    onPickMusic: () -> Unit = {},
) {
    val media = u.media ?: return
    val mt = androidx.compose.runtime.remember(u.montage, u.trim, media) { vm.clips() } ?: return
    val pieces = androidx.compose.runtime.remember(u.montage, u.trim, u.cuts.keep, media) {
        val byId = mt.placed.associateBy { it.clip.id }
        vm.pieces().mapNotNull { (id, r) -> byId[id]?.let { p -> Piece(id, p.clip.uri, p.atMs, p.clip.srcStart, p.endMs, r) } }
    }
    var selected by androidx.compose.runtime.remember { mutableStateOf<TimelineSel?>(null) }
    // a seleção some se o que ela apontava deixou de existir
    selected = when (val s = selected) {
        is TimelineSel.Clip -> s.takeIf { pieces.any { p -> p.clipId == s.clipId && s.at in p.range } }
            ?: pieces.firstOrNull { it.clipId == s.clipId }?.let { TimelineSel.Clip((it.range.first + it.range.last) / 2, it.clipId) }
        is TimelineSel.Cue -> s.takeIf { doc != null && s.last in doc.words.indices }
        TimelineSel.Hook -> s.takeIf { doc?.hook?.text?.isNotBlank() == true }
        null -> null
    }
    var panel by rememberSaveable { mutableStateOf<EditPanel?>(null) }
    /** Emenda escolhida para a transição (id do clipe que entra) ou null = todas/cortes. */
    var junction by rememberSaveable { mutableStateOf<String?>(null) }
    val busy = u.montageWork != null
    val many = mt.visible.size > 1
    val firstClip = mt.visible.firstOrNull()?.clip?.id
    val junctionKinds = mt.visible.associate { it.clip.id to (it.clip.transitionIn ?: Transition.None) }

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
                u.cuts.stabProgress?.let { pr -> WorkBar(MontageWork("Estabilizando o vídeo", pr)) }
                Box(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)) {
                    CapTimeline(
                        pieces = pieces, positionMs = positionMs, peaks = u.peaks, fileDurationMs = media.durationMs,
                        doc = doc, hook = doc?.hook, musicName = u.music.takeIf { it.enabled }?.name?.ifBlank { "Música" },
                        junctionKinds = junctionKinds, selected = selected, reorderable = many && !busy,
                        onSeek = vm::seekTo, onScrubStart = { vm.player.pause() },
                        onSelect = { selected = it },
                        onPieceAdjust = { a, b -> vm.adjustPiece(a, b) },
                        onPreview = { ms -> vm.player.pause(); vm.seekTo(ms) },
                        onCueRange = { a, b, s0, e0 -> subs?.setCueRange(a, b, s0, e0) },
                        onHookTiming = { st, d -> subs?.setHookTiming(st, d) },
                        onJunction = { id -> junction = id; panel = EditPanel.Transition },
                        onAddClip = if (media.hasVideo && !busy) onAddClips else null,
                        onMoveClip = { id, idx -> vm.moveClipTo(id, idx) },
                        onSubtitlesEmpty = onNeedSubtitles,
                        onMusic = { if (u.music.enabled) onOpenTab(3) else onPickMusic() },
                    )
                }
                val e = u.edit
                val inside = { r: LongRange -> positionMs > r.first + 150 && positionMs < r.last - 150 }
                val actions = when (val sel = selected) {
                    null -> listOfNotNull(
                        Action(Ph.Scissors, "Dividir", enabled = media.hasVideo && !busy && mt.visible.any { inside(it.kept) }) { vm.splitHere() }.takeIf { media.hasVideo },
                        Action(Ph.TextAa, "Texto", badge = e.textCuts.isNotEmpty()) { panel = EditPanel.Text },
                        Action(Ph.MagicWand, "Pausas", badge = e.pauses || e.fillers || e.repeats || e.sounds || e.retakes) { panel = EditPanel.Auto },
                        Action(Ph.Sparkle, "Transições", badge = e.transition != Transition.None || mt.visible.any { it.clip.transitionIn != null }) { junction = null; panel = EditPanel.Transition }.takeIf { media.hasVideo },
                        Action(Ph.Subtitles, "Legendas", badge = doc?.words?.isNotEmpty() == true) { if (doc?.words.isNullOrEmpty()) onNeedSubtitles() else onOpenTab(2) },
                        Action(Ph.TextT, "Título", badge = doc?.hook?.text?.isNotBlank() == true) {
                            if (doc?.hook?.text.isNullOrBlank()) subs?.setHook { h -> (h ?: com.soundless.app.core.HookTitle("Seu título aqui")).copy(text = h?.text?.ifBlank { null } ?: "Seu título aqui", startMs = vm.outputTime(positionMs).coerceAtLeast(0)) }
                            subs?.requestTool("Hook"); onOpenTab(2)
                        },
                        Action(Ph.MusicNotes, "Música", badge = u.music.enabled) { if (u.music.enabled) onOpenTab(3) else onPickMusic() },
                        Action(Ph.CrosshairSimple, if (u.cuts.stabProgress != null) "Estabilizando" else "Estabilizar", badge = e.stabilize) { vm.setStabilize(!e.stabilize) }.takeIf { media.hasVideo },
                        Action(Ph.UserFocus, "Efeitos", badge = e.slowZoom || e.emphasisZoom || e.followCam) { panel = EditPanel.Effects }.takeIf { media.hasVideo },
                        Action(Ph.FrameCorners, "Formato", badge = e.frame != Frame.Original) { panel = EditPanel.Frame }.takeIf { media.hasVideo },
                        Action(Ph.Plus, "Adicionar", enabled = !busy, onClick = onAddClips).takeIf { media.hasVideo },
                    )
                    is TimelineSel.Clip -> {
                        val piece = pieces.firstOrNull { it.clipId == sel.clipId && sel.at in it.range }
                        listOfNotNull(
                            Action(Ph.CaretLeft, "Voltar") { selected = null },
                            Action(Ph.Scissors, "Dividir", enabled = media.hasVideo && !busy && piece != null && inside(piece.range)) { vm.splitHere() }.takeIf { media.hasVideo },
                            Action(Ph.Trash, "Excluir", enabled = !busy && pieces.size > 1 && piece != null, danger = true) { piece?.let { vm.deletePiece(it.range) }; selected = null },
                            Action(Ph.Copy, "Duplicar", enabled = !busy) { vm.duplicateClip(sel.clipId) }.takeIf { media.hasVideo },
                            Action(Ph.Sparkle, "Transição", badge = mt.visible.firstOrNull { it.clip.id == sel.clipId }?.clip?.transitionIn != null) {
                                junction = sel.clipId.takeIf { it != firstClip && many }; panel = EditPanel.Transition
                            }.takeIf { media.hasVideo },
                        )
                    }
                    is TimelineSel.Cue -> listOf(
                        Action(Ph.CaretLeft, "Voltar") { selected = null },
                        Action(Ph.Scissors, "Dividir") { subs?.splitCueAt(positionMs) },
                        Action(Ph.Trash, "Excluir", danger = true) { subs?.deleteWords(sel.first, sel.last); selected = null },
                        Action(Ph.PencilSimple, "Editar texto") { subs?.select(sel.first); subs?.requestTool("Text"); onOpenTab(2) },
                        Action(Ph.Palette, "Estilo") { subs?.select(sel.first); subs?.requestTool("Style"); onOpenTab(2) },
                    )
                    TimelineSel.Hook -> listOf(
                        Action(Ph.CaretLeft, "Voltar") { selected = null },
                        Action(Ph.PencilSimple, "Editar título") { subs?.requestTool("Hook"); onOpenTab(2) },
                        Action(Ph.Trash, "Excluir", danger = true) { subs?.setHook { null }; selected = null },
                    )
                }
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
                                AutoTool(vm, u, media.hasVideo, onSeek, onNeedSubtitles)
                            }
                            EditPanel.Effects -> EffectsTool(vm, u)
                            EditPanel.Frame -> FrameTool(vm, u)
                            EditPanel.Transition -> TransitionCards(vm, u, mt, junction?.takeIf { it != firstClip && many }, many)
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

/**
 * Transições em cards: cada card mostra o efeito acontecendo (dois quadros de exemplo, um
 * entrando depois do outro). Com uma emenda escolhida, vale só para ela; senão, para os
 * cortes de pausas e vícios. "Aplicar em todas" copia para todas as emendas.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransitionCards(vm: EditorViewModel, u: EditorUi, mt: com.soundless.app.core.Montage, junction: String?, many: Boolean) {
    val current = if (junction != null) mt.clips.firstOrNull { it.id == junction }?.transitionIn ?: Transition.None else u.edit.transition
    val idx = if (junction != null) mt.visible.indexOfFirst { it.clip.id == junction } else -1
    Text(
        when {
            junction != null -> "Entre o clipe $idx e o ${idx + 1}."
            many -> "Nos cortes de pausas e vícios. Toque no quadradinho entre dois clipes para escolher a de cada emenda."
            else -> "Nos cortes de pausas e vícios."
        },
        style = Type.Small, modifier = Modifier.padding(bottom = 12.dp),
    )
    val list = Transition.entries
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 4) {
        list.forEach { t ->
            TransitionCard(t, current == t, Modifier.weight(1f)) {
                vm.setJunctionTransition(junction, t, all = false)
                if (t != Transition.None) vm.previewEffect()
            }
        }
        repeat((4 - list.size % 4) % 4) { Spacer(Modifier.weight(1f)) }
    }
    if (many && junction != null) {
        Spacer(Modifier.height(12.dp))
        Chip("Aplicar em todas as emendas", false, { vm.setJunctionTransition(null, current, all = true) }, icon = Ph.Copy)
    }
    if (current != Transition.None) {
        Spacer(Modifier.height(6.dp))
        ParamFader("Intensidade", u.edit.intensity, 0f..1f, 0.5f, { "${(it * 100).toInt()}%" }, { v -> vm.updateEdit { it.copy(intensity = v) } }, step = 0.01f)
    }
}

/** Card com a demonstração animada da transição. */
@Composable
private fun TransitionCard(t: Transition, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val anim = androidx.compose.animation.core.rememberInfiniteTransition(label = "demo")
    val ph by anim.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1800, easing = androidx.compose.animation.core.LinearEasing)), label = "ph")
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        androidx.compose.foundation.Canvas(
            Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(12.dp))
                .border(if (selected) 2.dp else 1.dp, if (selected) Palette.Signal else Palette.LineStrong, RoundedCornerShape(12.dp)),
        ) { drawTransitionDemo(t, ph) }
        Spacer(Modifier.height(5.dp))
        Text(t.label, style = Type.Small.copy(fontSize = 11.sp, color = if (selected) Palette.Signal else Palette.TextDim), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Desenha um ciclo da demonstração: quadro A (frio) até a metade, quadro B (quente) depois,
 * com o mesmo efeito que a prévia aplica no vídeo (zoom, deslize, tremida, brilho, escuro).
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTransitionDemo(t: Transition, ph: Float) {
    val ms = (ph * 1800f) - 900f // corte em 0
    val inB = ms >= 0f
    val tIn = ms.coerceAtLeast(0f)
    val left = (-ms).coerceAtLeast(0f)
    var z = 1f; var jx = 0f; var jy = 0f; var flash = 0f; var dark = 0f; var flare = 0f
    fun inHalf(h: Float) = if (inB && tIn < h) 1f - tIn / h else 0f
    fun outHalf(h: Float) = if (!inB && left < h) 1f - left / h else 0f
    when (t) {
        Transition.Fade -> dark = maxOf(inHalf(320f), outHalf(320f))
        Transition.FadeIn -> dark = inHalf(460f)
        Transition.FadeOut -> dark = outHalf(460f)
        Transition.White -> flash = maxOf(inHalf(320f), outHalf(320f)) * 0.95f
        Transition.Flare -> { val v = maxOf(inHalf(380f), outHalf(380f)); flare = v * v; z = 1f + 0.05f * v }
        Transition.ZoomIn -> { val o = outHalf(320f); val e = (tIn / 260f).coerceIn(0f, 1f); z = 1f + 0.3f * o * o + if (inB) 0.3f * (1 - e) * (1 - e) else 0f }
        Transition.Flash -> { val d = (1f - tIn / 170f).coerceIn(0f, 1f); if (inB) flash = d * d * 0.75f }
        Transition.Impact -> { val e = (tIn / 280f).coerceIn(0f, 1f); if (inB) z = 1f + 0.25f * (1 - e) * (1 - e) }
        Transition.Whip -> { val e = (tIn / 230f).coerceIn(0f, 1f); val r = (1 - e) * (1 - e) * (1 - e); if (inB) { z = 1f + 0.55f * r; jx = r * 0.9f; flash = r * 0.18f } }
        Transition.Shake -> { val d = (1f - tIn / 280f).coerceIn(0f, 1f); if (inB && d > 0f) { val a = 0.06f * d; jx = a * kotlin.math.sin(tIn / 1000f * 6.283f * 23f); jy = a * kotlin.math.sin(tIn / 1000f * 6.283f * 17f + 1.3f) } }
        Transition.PunchIn -> if (inB) z = 1.18f
        Transition.Mix -> { val e = (tIn / 280f).coerceIn(0f, 1f); if (inB) { z = 1f + 0.2f * (1 - e) * (1 - e); flash = (1f - tIn / 150f).coerceIn(0f, 1f) * 0.5f } }
        Transition.None -> Unit
    }
    val w = size.width; val h = size.height
    val cx = w / 2 + jx * w / 2; val cy = h / 2 + jy * h / 2
    // quadro de exemplo: céu, chão e uma "pessoa" (círculo + ombros)
    val sky = if (inB) listOf(Color(0xFFF2B84B), Color(0xFFE5644E)) else listOf(Color(0xFF7D93A6), Color(0xFF2D3A48))
    drawContext.transform.scale(z, z, Offset(cx, cy))
    drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(sky, startY = 0f, endY = h), Offset(jx * w / 2 - w * 0.1f, jy * h / 2 - h * 0.1f), Size(w * 1.2f, h * 1.2f))
    val body = if (inB) Color(0xFF3B2A20) else Color(0xFF1C2430)
    drawCircle(body, w * 0.14f, Offset(cx, cy - h * 0.06f))
    drawRoundRect(body, Offset(cx - w * 0.26f, cy + h * 0.1f), Size(w * 0.52f, h * 0.5f), CornerRadius(w * 0.2f))
    drawContext.transform.scale(1f / z, 1f / z, Offset(cx, cy))
    if (flare > 0f) {
        drawRect(Color(0xFFFFB45A).copy(alpha = 0.55f * flare), size = size)
        drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color.White.copy(alpha = flare), Color.Transparent), center = Offset(w * 0.75f, h * 0.25f), radius = w * 0.7f), radius = w * 0.7f, center = Offset(w * 0.75f, h * 0.25f))
    }
    if (flash > 0f) drawRect(Color.White.copy(alpha = flash.coerceIn(0f, 1f)), size = size)
    if (dark > 0f) drawRect(Color.Black.copy(alpha = dark.coerceIn(0f, 1f)), size = size)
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
