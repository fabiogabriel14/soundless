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
) {
    val media = u.media ?: return
    val e = u.edit
    val tools = CutTool.entries.filter { media.hasVideo || !it.videoOnly }
    var tool by rememberSaveable { mutableStateOf(CutTool.Text) }
    if (tool !in tools) tool = CutTool.Text
    Column(modifier) {
        ToolBar(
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
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp)) {
            Summary(u)
            if (u.cuts.marks.isNotEmpty()) {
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
                CutTool.Effects -> EffectsTool(vm, u)
                CutTool.Frame -> FrameTool(vm, u)
            }
            Spacer(Modifier.height(24.dp))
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
private fun EffectsTool(vm: EditorViewModel, u: EditorUi) {
    val e = u.edit
    val list = u.cuts.fx
    // a lista chega um instante depois da mudança: a seleção não é zerada aqui
    var sel by vm.fxSel
    var library by remember { mutableStateOf(false) }
    if (library) FxLibraryDialog(vm, onPick = { tpl -> library = false; vm.addFx(tpl) }, onClose = { library = false })

    // 1) o efeito selecionado na faixa: ajuste dele, e mais nada
    val cur = list.getOrNull(sel)
    if (cur != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(fxColor(cur.move)))
            Spacer(Modifier.width(8.dp))
            Text(cur.move.label, style = Type.Title, modifier = Modifier.weight(1f))
            Text("${fmtTime(cur.atMs, tenths = true)} · ${fmtSec(cur.endMs - cur.atMs)}", style = Type.Small)
        }
        FxEditor(vm, sel, cur)
        Chip("Fechar ajuste", false, { sel = -1 }, Modifier.padding(top = 10.dp), icon = Ph.Check)
        return
    }

    // 2) nada selecionado: adicionar, sugerir, seguir o rosto
    Text(
        if (list.isEmpty()) "Os efeitos aparecem como blocos na faixa abaixo da linha do tempo. Leve o cursor até o ponto e toque em + Efeito."
        else "${list.size} efeito${if (list.size == 1) "" else "s"} na faixa. Toque num bloco para ajustar; arraste as pontas para mudar a duração.",
        style = Type.Small, modifier = Modifier.padding(bottom = 10.dp),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.soundless.app.ui.components.PrimaryButton(Ph.Plus, "Efeito", Modifier.weight(1f)) { library = true }
        if (list.isNotEmpty()) com.soundless.app.ui.components.SecondaryButton(Ph.X, "Apagar todos", Modifier.weight(1f)) { sel = -1; vm.clearFx() }
    }

    Overline("Sugerir efeitos", Modifier.padding(top = 18.dp))
    Text("O app marca os efeitos sozinho nos cortes; depois dá para ajustar cada bloco.", style = Type.Small, modifier = Modifier.padding(top = 4.dp))
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Transition.entries.forEach { t ->
            Chip(t.label, !e.fxManual && e.transition == t, {
                vm.updateEdit { it.copy(transition = t, fxManual = false, fx = emptyList()) }
                if (t != Transition.None) vm.previewEffect()
            })
        }
    }
    if (!e.fxManual) {
        Text(e.transition.detail, style = Type.Small, modifier = Modifier.padding(top = 6.dp))
        ParamFader("Intensidade", e.intensity, 0f..1f, 0.5f, { "${(it * 100).toInt()}%" },
            { v -> vm.updateEdit { it.copy(intensity = v) } }, step = 0.01f,
            enabled = e.transition != Transition.None || e.slowZoom || e.emphasisZoom)
        Toggle("Zoom nas palavras de ênfase", e.emphasisZoom, { on -> vm.updateEdit { it.copy(emphasisZoom = on) } },
            hint = "Aproxima rápido nas palavras mais fortes.")
        Toggle("Aproximação lenta", e.slowZoom, { on -> vm.updateEdit { it.copy(slowZoom = on) } },
            hint = "A câmera chega mais perto devagar durante a fala.")
    } else {
        Text("Você ajustou os efeitos à mão. Tocar numa sugestão refaz a faixa.", style = Type.Small, modifier = Modifier.padding(top = 6.dp))
    }

    Overline("Câmera que segue você", Modifier.padding(top = 16.dp))
    val following = e.followCam || e.followFace
    Toggle("Seguir o rosto", following, { on -> vm.updateEdit { it.copy(followCam = on, followFace = on) } },
        hint = "Mantém você no centro do quadro, dos cortes e dos zooms, mesmo andando.")
    if (following) {
        ParamFader("Zoom", e.followZoom, 1f..2f, 1.35f, { if (it < 1.02f) "sem zoom (só enquadra)" else String.format(Locale.US, "%.2f×", it).replace('.', ',') },
            { v -> vm.updateEdit { it.copy(followZoom = v) } }, step = 0.05f)
        ParamFader("Movimento", e.followSmooth, 0f..1f, 0.5f,
            { if (it < 0.25f) "colado" else if (it < 0.7f) "suave" else "firme (tripé)" },
            { v -> vm.updateEdit { it.copy(followSmooth = v) } }, step = 0.01f)
    }
}

private fun fmtSec(ms: Long) = String.format(Locale.US, "%.1f s", ms / 1000f).replace('.', ',')
private fun fmtMs(v: Float) = String.format(Locale.US, "%.2f s", v / 1000f).replace('.', ',')

@kotlin.OptIn(ExperimentalLayoutApi::class)
@OptIn(UnstableApi::class)
@Composable
private fun FxEditor(vm: EditorViewModel, k: Int, f: com.soundless.app.core.CamFx) {
    Column(Modifier.padding(top = 8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            com.soundless.app.core.CamMove.entries.forEach { m ->
                Chip(m.label, f.move == m, { vm.changeFx(k) { it.copy(move = m) } })
            }
        }
        Text(f.move.detail, style = Type.Small, modifier = Modifier.padding(top = 6.dp))
        ParamFader("Força", f.amount, 0f..1f, 0.5f, { "${(it * 100).toInt()}%" }, { v -> vm.changeFx(k) { it.copy(amount = v) } }, step = 0.01f)
        if (f.move.hasHold && f.move.hasOut) {
            Overline("Tempo", Modifier.padding(top = 10.dp))
            Text("Arraste as divisões para mudar quanto tempo leva para chegar, fica perto e volta.", style = Type.Small, modifier = Modifier.padding(top = 2.dp))
            FxTimeBar(f) { inMs, holdMs, outMs -> vm.changeFx(k) { it.copy(inMs = inMs, holdMs = holdMs, outMs = outMs) } }
        } else {
            ParamFader(if (f.move == com.soundless.app.core.CamMove.PushStay) "Tempo para chegar" else "Duração", f.inMs.toFloat(), 40f..3000f, 350f, ::fmtMs,
                { v -> vm.changeFx(k) { it.copy(inMs = v.toInt()) } }, step = 10f)
        }
        Overline("Velocidade", Modifier.padding(top = 8.dp))
        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            com.soundless.app.core.Ease.entries.forEach { ez ->
                EaseChip(ez, f.ease == ez) { vm.changeFx(k) { it.copy(ease = ez) } }
            }
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Ver", false, { vm.playFx(f) }, icon = Ph.Play)
            Chip("Trazer para o cursor", false, { vm.changeFx(k) { it.copy(atMs = vm.player.currentPosition) } }, icon = Ph.ArrowCounterClockwise)
            Chip("Apagar", false, { vm.fxSel.intValue = -1; vm.removeFx(k) }, icon = Ph.X)
        }
    }
}

/** Opção de velocidade com o desenho da curva. */
@Composable
private fun EaseChip(e: com.soundless.app.core.Ease, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.card(RoundedCornerShape(12.dp), selected = on).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val col = if (on) Palette.Signal else Palette.TextDim
        androidx.compose.foundation.Canvas(Modifier.size(22.dp, 16.dp)) {
            val p = androidx.compose.ui.graphics.Path()
            for (i in 0..20) {
                val x = i / 20f
                val px = x * size.width; val py = size.height - e.of(x) * size.height
                if (i == 0) p.moveTo(px, py) else p.lineTo(px, py)
            }
            drawPath(p, col, style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()))
        }
        Spacer(Modifier.width(6.dp))
        Text(e.label, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text))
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

/**
 * As três partes de "Aproximar e voltar" (chegar, ficar, voltar) numa barra só, do tamanho
 * do efeito: arrastar uma divisão passa tempo de uma parte para a vizinha; o total não muda.
 */
@Composable
private fun FxTimeBar(f: com.soundless.app.core.CamFx, onChange: (Int, Int, Int) -> Unit) {
    val cur by androidx.compose.runtime.rememberUpdatedState(f)
    val change by androidx.compose.runtime.rememberUpdatedState(onChange)
    val col = fxColor(f.move)
    val label = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    androidx.compose.foundation.Canvas(
        Modifier.fillMaxWidth().padding(top = 8.dp).height(44.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures { ch, dx ->
                    val c = cur
                    val total = (c.inMs + c.holdMs + c.outMs).coerceAtLeast(1)
                    val w = size.width.toFloat()
                    val x = ch.position.x
                    val b1 = c.inMs / total.toFloat() * w
                    val b2 = (c.inMs + c.holdMs) / total.toFloat() * w
                    val d = (dx / w * total).toInt()
                    if (kotlin.math.abs(x - b1) <= kotlin.math.abs(x - b2)) {
                        val i = (c.inMs + d).coerceIn(40, c.inMs + c.holdMs)
                        change(i, c.inMs + c.holdMs - i, c.outMs)
                    } else {
                        val h = (c.holdMs + d).coerceIn(0, c.holdMs + c.outMs - 40)
                        change(c.inMs, h, c.holdMs + c.outMs - h)
                    }
                    ch.consume()
                }
            },
    ) {
        val total = (f.inMs + f.holdMs + f.outMs).coerceAtLeast(1).toFloat()
        val w = size.width; val h = size.height
        val parts = listOf("chegar" to f.inMs, "perto" to f.holdMs, "voltar" to f.outMs)
        var x = 0f
        parts.forEachIndexed { i, (name, ms) ->
            val pw = ms / total * w
            drawRoundRect(col.copy(alpha = if (i == 1) 0.35f else 0.18f), androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Size(pw, h), androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()))
            label.textSize = 11.dp.toPx(); label.color = Palette.Text.toArgb(); label.textAlign = android.graphics.Paint.Align.CENTER
            if (pw > 48.dp.toPx()) {
                drawContext.canvas.nativeCanvas.drawText(name, x + pw / 2, h / 2 - 2.dp.toPx(), label)
                label.color = Palette.TextDim.toArgb()
                drawContext.canvas.nativeCanvas.drawText(fmtMs(ms.toFloat()), x + pw / 2, h / 2 + 11.dp.toPx(), label)
            }
            x += pw
            if (i < 2) drawRoundRect(col, androidx.compose.ui.geometry.Offset(x - 2.dp.toPx(), 2.dp.toPx()), androidx.compose.ui.geometry.Size(4.dp.toPx(), h - 4.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
        }
    }
}
