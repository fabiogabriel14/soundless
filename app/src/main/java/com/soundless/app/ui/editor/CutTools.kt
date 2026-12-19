package com.soundless.app.ui.editor

import androidx.annotation.OptIn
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.runtime.Composable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

private enum class CutTool(val label: String, val icon: ImageVector, val videoOnly: Boolean = false) {
    Text("Pelo texto", Ph.TextAa),
    Auto("Automático", Ph.MagicWand),
    Effects("Câmera", Ph.Sparkle, videoOnly = true),
    Frame("Formato", Ph.FrameCorners, videoOnly = true),
}

/**
 * Aba Cortes: tira pausas, vícios ("é…", "tipo", "né") e repetições, esconde cada corte
 * com um efeito (zoom alternado, impacto, flash, tremida, chicote) e reenquadra o vídeo
 * seguindo o rosto. Tudo aparece na prévia na hora.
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
    /** Só estas ferramentas (pelo nome: Text, Auto, Effects, Frame); com uma só, sem a barra. */
    only: Set<String>? = null,
) {
    val media = u.media ?: return
    val e = u.edit
    val tools = CutTool.entries.filter { (media.hasVideo || !it.videoOnly) && (only == null || it.name in only) }
    if (tools.isEmpty()) return
    var tool by rememberSaveable(only) { mutableStateOf(tools.first()) }
    if (tool !in tools) tool = tools.first()
    Column(modifier) {
        if (tools.size > 1) ToolBar(
            tools.map {
                ToolItem(
                    it.label, it.icon,
                    badge = when (it) {
                        CutTool.Text -> e.textCuts.isNotEmpty()
                        CutTool.Auto -> e.pauses || e.fillers || e.repeats || e.sounds || e.retakes
                        CutTool.Effects -> e.transition != Transition.None || e.slowZoom || e.emphasisZoom || e.followCam
                        CutTool.Frame -> e.frame != Frame.Original
                        else -> false
                    },
                )
            },
            tools.indexOf(tool), onSelect = { tool = tools[it] },
        )
        // tocou num losango de efeito na linha do tempo: abre a ferramenta Câmera nele
        val fxPick = vm.fxSel.intValue
        androidx.compose.runtime.LaunchedEffect(fxPick) { if (fxPick >= 0 && CutTool.Effects in tools) tool = CutTool.Effects }
        if (tool == CutTool.Text) {
            TextCutTool(vm, u, words, positionMs, onSeek, onNeedSubtitles, Modifier.weight(1f))
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(remember(tool) { androidx.compose.foundation.ScrollState(0) }).padding(horizontal = 16.dp, vertical = 10.dp)) {
            if (tool == CutTool.Auto) Summary(vm, u)
            if (tool == CutTool.Auto && u.cuts.marks.isNotEmpty()) {
                Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Ph.Info, null, tint = Palette.TextFaint, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Toque num corte vermelho na linha do tempo para manter o trecho.", style = Type.Small, modifier = Modifier.weight(1f))
                }
                val kept = u.cuts.marks.count { it.restored }
                if (kept > 0 || u.edit.keep.isNotEmpty()) {
                    Chip("Voltar a cortar tudo ($kept mantido${if (kept == 1) "" else "s"})", false, { vm.restoreAllCuts() }, icon = Ph.ArrowCounterClockwise)
                    Spacer(Modifier.height(10.dp))
                }
            }
            when (tool) {
                CutTool.Auto -> AutoTool(vm, u, media.hasVideo, onSeek, onNeedSubtitles)
                CutTool.Text -> Unit
                CutTool.Effects -> EffectsTool(vm, u, words != null, onNeedSubtitles)
                CutTool.Frame -> FrameTool(vm, u)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
@Suppress("UNUSED_PARAMETER")
private fun Summary(vm: EditorViewModel, u: EditorUi) {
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
            Text(if (n > 0) "$n" else "0", style = Type.Title.copy(fontFamily = Type.Value.fontFamily))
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
        Text("Com as legendas geradas, os cortes ficam mais precisos.",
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
private fun EffectsTool(vm: EditorViewModel, u: EditorUi, hasWords: Boolean, onNeedSubtitles: () -> Unit) {
    val e = u.edit
    val list = u.cuts.fx
    // a lista chega um instante depois da mudança: a seleção não é zerada aqui
    var sel by vm.fxSel

    // 1) efeito selecionado na onda: só o ajuste dele
    val cur = list.getOrNull(sel)
    if (cur != null) {
        FxEditor(vm, sel, cur) { sel = -1 }
        return
    }

    // 2) câmera automática: a IA lê a fala e monta os movimentos
    Section("Câmera automática") {
        Text(
            "A IA lê o que você fala: troca o enquadramento em cada corte, aproxima nas frases-chave (números, perguntas, exclamações) e abre o quadro no final.",
            style = Type.Small,
        )
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasWords) {
                com.soundless.app.ui.components.PrimaryButton(Ph.Sparkle, if (list.isEmpty()) "Criar câmera" else "Refazer", Modifier.weight(1f)) { sel = -1; vm.directCamera() }
            } else {
                com.soundless.app.ui.components.PrimaryButton(Ph.Subtitles, "Transcrever antes", Modifier.weight(1f), onClick = onNeedSubtitles)
            }
            if (list.isNotEmpty()) com.soundless.app.ui.components.SecondaryButton(Ph.Trash, "Apagar todos", Modifier.weight(1f)) { sel = -1; vm.clearFx() }
        }
    }

    // 3) à mão, no ponto da agulha
    Section("Adicionar na agulha") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FxAddCard(com.soundless.app.core.CamMove.Zoom, "Aproxima e volta", Modifier.weight(1f)) { vm.addFx(com.soundless.app.core.CamMove.Zoom) }
            FxAddCard(com.soundless.app.core.CamMove.SlowZoom, "Chega perto aos poucos", Modifier.weight(1f)) { vm.addFx(com.soundless.app.core.CamMove.SlowZoom) }
            FxAddCard(com.soundless.app.core.CamMove.ZoomOut, "Abre o quadro", Modifier.weight(1f)) { vm.addFx(com.soundless.app.core.CamMove.ZoomOut) }
        }
        Text("Toque no efeito na onda para ajustar.", style = Type.Small, modifier = Modifier.padding(top = 8.dp))
    }

    // 4) câmera que segue o rosto (IA de rosto, quadro a quadro)
    Section("Seguir o rosto") {
        val following = e.followCam
        val mode = if (!following) 0 else if (e.followSmooth < 0.05f) 1 else 2
        Text(
            when (mode) {
                1 -> "A cabeça fica parada no centro, sempre do mesmo tamanho, e o cenário se move. O efeito dos vídeos de dança e de andar."
                2 -> "A câmera acompanha você com suavidade, como um operador de câmera."
                else -> "A IA encontra o seu rosto em cada quadro e move a câmera junto."
            },
            style = Type.Small, modifier = Modifier.padding(bottom = 10.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("Desligado", mode == 0, { vm.updateEdit { it.copy(followCam = false) } }, Modifier.weight(1f))
            Pill("Travar a cabeça", mode == 1, { vm.updateEdit { it.copy(followCam = true, followFace = true, followSmooth = 0f, followZoom = maxOf(it.followZoom, 1.2f)) } }, Modifier.weight(1.3f))
            Pill("Seguir suave", mode == 2, { vm.updateEdit { it.copy(followCam = true, followFace = true, followSmooth = 0.5f) } }, Modifier.weight(1.2f))
        }
        val fs = u.cuts.face
        if (following && fs is FaceState.Running) {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(14.dp), color = Palette.Signal, strokeWidth = 2.dp)
                Text("Encontrando o rosto · ${(fs.progress * 100).toInt()}%", style = Type.Small, modifier = Modifier.padding(start = 8.dp))
            }
        } else if (following && fs is FaceState.Ready && !fs.found) {
            Text("Não encontrei um rosto neste vídeo.", style = Type.Small.copy(color = Palette.Danger), modifier = Modifier.padding(top = 10.dp))
        }
        if (following) {
            ParamFader("Aproximação", e.followZoom, 1f..2f, 1.2f, { if (it < 1.02f) "sem zoom" else "${(it * 100).toInt()}%" },
                { v -> vm.updateEdit { it.copy(followZoom = v) } }, step = 0.05f,
                hint = if (mode == 1) "Mais perto deixa mais espaço para o cenário se mover." else null)
        }
    }
}

/** Bloco de seção com título, no padrão das telas do app. */
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).card(RoundedCornerShape(18.dp)).padding(14.dp)) {
        Text(title, style = Type.Title, modifier = Modifier.padding(bottom = 10.dp))
        content()
    }
}

/** Botão em pílula; selecionado fica com a cor de destaque. */
@Composable
private fun Pill(label: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(50)).background(if (on) Palette.Signal else Palette.Raised)
            .clickable(onClick = onClick).padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.Label.copy(color = if (on) Palette.OnSignal else Palette.Text), maxLines = 1)
    }
}

@Composable
private fun FxAddCard(m: com.soundless.app.core.CamMove, detail: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(fxColor(m)).clickable(onClick = onClick).padding(12.dp),
    ) {
        Icon(Ph.Plus, null, tint = Palette.OnSignal, modifier = Modifier.size(18.dp))
        Text(m.label, style = Type.Label.copy(color = Palette.OnSignal), modifier = Modifier.padding(top = 10.dp))
        Text(detail, style = Type.Small.copy(color = Palette.OnSignal.copy(alpha = 0.75f)))
    }
}

internal fun fmtSec(ms: Long) = String.format(Locale.US, "%.1f s", ms / 1000f).replace('.', ',')

/**
 * Ajuste do efeito selecionado. Cada mudança toca o trecho no próprio vídeo, para ver na hora
 * como fica. Começo e fim mudam arrastando o bloco na faixa.
 */
@OptIn(UnstableApi::class)
@Composable
private fun FxEditor(vm: EditorViewModel, k: Int, f: com.soundless.app.core.CamFx, onClose: () -> Unit) {
    fun change(t: (com.soundless.app.core.CamFx) -> com.soundless.app.core.CamFx) {
        val n = t(f); vm.changeFx(k) { n }; vm.playFx(n)
    }
    Column(Modifier.fillMaxWidth().card(RoundedCornerShape(18.dp)).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(fxColor(f.move)))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(f.move.label, style = Type.Title)
                Text("${fmtTime(f.atMs, tenths = true)} até ${fmtTime(f.endMs, tenths = true)} · ${fmtSec(f.endMs - f.atMs)}", style = Type.Small)
            }
            com.soundless.app.ui.components.IconBtn(Ph.X, "Fechar", onClose, size = 38.dp)
        }
        Text("Tipo", style = Type.Small, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(com.soundless.app.core.CamMove.Zoom, com.soundless.app.core.CamMove.SlowZoom, com.soundless.app.core.CamMove.ZoomOut).forEach { m ->
                Pill(m.label, f.move == m, { change { it.copy(move = m) } }, Modifier.weight(1f))
            }
        }
        if (f.move.impact) {
            // efeito antigo (de projetos anteriores): só a força e apagar
            Text("Força", style = Type.Small, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (0..2).forEach { l -> Pill(com.soundless.app.core.CamFx.LEVELS[l], f.level == l, { change { it.copy(level = l) } }, Modifier.weight(1f)) }
            }
        }
        if (f.move == com.soundless.app.core.CamMove.Zoom) {
            ZoomSteps(f) { n -> vm.changeFx(k) { n } }
        } else if (!f.move.impact) {
            ParamFader(
                "Quanto aproxima", f.scale, 1.04f..1.6f, 1.15f, { "${(it * 100).toInt()}%" },
                { v -> vm.changeFx(k) { it.copy(amount = v) } }, step = 0.01f,
            )
        }
        if (!f.move.impact) {
            Text("Onde", style = Type.Small, modifier = Modifier.padding(top = 8.dp, bottom = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("No rosto", !f.center, { change { it.copy(center = false) } }, Modifier.weight(1f))
                Pill("No centro", f.center, { change { it.copy(center = true) } }, Modifier.weight(1f))
            }
            if (f.move != com.soundless.app.core.CamMove.Zoom) ParamFader(
                "Saída", f.outEff.toFloat(), 0f..1500f, 350f, { if (it < 20f) "seca (corte)" else fmtSec(it.toLong()) },
                { v -> vm.changeFx(k) { it.copy(outMs = if (v < 20f) 0 else v.toInt()) } }, step = 10f,
            )
        }
        Text("Na onda: arraste o efeito para mudar o lugar e a beirada para encurtar ou alongar (as etapas acompanham).", style = Type.Small, modifier = Modifier.padding(top = 12.dp))
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.soundless.app.ui.components.SecondaryButton(Ph.Play, "Ver", Modifier.weight(1f)) { vm.playFx(f) }
            com.soundless.app.ui.components.SecondaryButton(Ph.Trash, "Apagar", Modifier.weight(1f)) { onClose(); vm.removeFx(k) }
        }
    }
}

/**
 * Zoom em etapas, como os quadros-chave dos editores profissionais, só que em frases:
 * "aproxima até 120% em 0,2 s", "segura 1 s", "volta em 0,4 s", "aproxima de novo"...
 * Atalhos prontos em cima; cada etapa se abre com um toque.
 */
@Composable
private fun ZoomSteps(f: com.soundless.app.core.CamFx, onChange: (com.soundless.app.core.CamFx) -> Unit) {
    val steps = f.stepsEff
    val peak = steps.maxOf { it.scale }.coerceAtLeast(1.1f)
    var open by remember(f.atMs) { mutableStateOf(-1) }
    fun set(list: List<com.soundless.app.core.ZoomStep>) = onChange(f.withSteps(list))
    val C = com.soundless.app.core.StepCurve.Smooth
    val F = com.soundless.app.core.StepCurve.Fast
    val L = com.soundless.app.core.StepCurve.Linear
    fun st(d: Int, s: Float, c: com.soundless.app.core.StepCurve = C) = com.soundless.app.core.ZoomStep(d, s, c)

    Text("Movimento", style = Type.Small, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Vai e volta", false, { set(listOf(st(150, peak, F), st(900, peak), st(400, 1f))) })
        Chip("Entra e fica", false, { set(listOf(st(150, peak, F), st(1600, peak))) })
        Chip("Devagar, volta rápido", false, { set(listOf(st(1500, peak, L), st(160, 1f, F))) })
        Chip("Duas vezes", false, { set(listOf(st(130, peak, F), st(450, peak), st(160, 1f, F), st(300, 1f), st(130, (peak + 0.08f).coerceAtMost(1.6f), F), st(600, (peak + 0.08f).coerceAtMost(1.6f)), st(350, 1f))) })
        Chip("Seco (corte)", false, { set(listOf(st(0, peak), st(1300, peak), st(0, 1f))) })
    }

    Column(Modifier.padding(top = 8.dp)) {
        var prev = 1f
        steps.forEachIndexed { i, s ->
            val from = prev
            prev = s.scale
            val what = when {
                kotlin.math.abs(s.scale - from) < 0.005f -> "Segura"
                s.scale <= 1.005f -> "Volta ao normal"
                s.scale > from -> "Aproxima até ${(s.scale * 100).toInt()}%"
                else -> "Abre até ${(s.scale * 100).toInt()}%"
            }
            val time = if (s.durMs < 20) "seco" else fmtSec(s.durMs.toLong())
            val isOpen = open == i
            Column(
                Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (isOpen) Palette.Raised else Palette.Panel)
                    .border(1.dp, if (isOpen) Palette.Signal else Palette.Line, RoundedCornerShape(12.dp)),
            ) {
                Row(
                    Modifier.fillMaxWidth().clickable { open = if (isOpen) -1 else i }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(22.dp).clip(CircleShape).background(fxColor(f.move)), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", style = Type.Small.copy(color = Palette.OnSignal))
                    }
                    Text(what, style = Type.Label, modifier = Modifier.weight(1f).padding(start = 10.dp))
                    Text(if (kotlin.math.abs(s.scale - from) < 0.005f) time else "$time · ${s.curve.label.lowercase()}", style = Type.Small)
                    Icon(if (isOpen) Ph.CaretUp else Ph.CaretDown, null, tint = Palette.TextDim, modifier = Modifier.padding(start = 6.dp).size(14.dp))
                }
                if (isOpen) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                    fun upd(n: com.soundless.app.core.ZoomStep) = set(steps.mapIndexed { j, x -> if (j == i) n else x })
                    ParamFader("Até", s.scale, 1f..1.6f, from, { if (it <= 1.005f) "normal" else "${(it * 100).toInt()}%" }, { v -> upd(s.copy(scale = v)) }, step = 0.01f)
                    ParamFader("Tempo", s.durMs.toFloat(), 0f..3000f, 300f, { if (it < 20f) "seco (corte)" else fmtSec(it.toLong()) }, { v -> upd(s.copy(durMs = if (v < 20f) 0 else v.toInt())) }, step = 10f)
                    if (kotlin.math.abs(s.scale - from) >= 0.005f) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.soundless.app.core.StepCurve.entries.forEach { c -> Pill(c.label, s.curve == c, { upd(s.copy(curve = c)) }, Modifier.weight(1f)) }
                    }
                    if (steps.size > 1) Chip("Tirar esta etapa", false, { open = -1; set(steps.filterIndexed { j, _ -> j != i }) }, icon = Ph.Trash, modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
    }
    val last = steps.last().scale
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Pill("+ Aproximar", false, { open = steps.size; set(steps + st(250, (last + 0.1f).coerceAtMost(1.6f), F)) }, Modifier.weight(1f))
        Pill("+ Segurar", false, { open = steps.size; set(steps + st(800, last)) }, Modifier.weight(1f))
        Pill("+ Voltar", false, { open = steps.size; set(steps + st(350, 1f)) }, Modifier.weight(1f))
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
    Text("Para manter o rosto no centro do corte, ligue Seguir o rosto em Câmera.", style = Type.Small, modifier = Modifier.padding(top = 10.dp))
}
