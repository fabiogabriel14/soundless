package com.soundless.app.ui.editor

import androidx.annotation.OptIn
import androidx.compose.runtime.collectAsState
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
    Text("Texto", Ph.TextAa),
    Auto("Automático", Ph.MagicWand),
    Effects("Efeitos", Ph.Sparkle, videoOnly = true),
    Light("Luz", Ph.Lightning, videoOnly = true),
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
                        CutTool.Light -> e.light.on
                        else -> false
                    },
                )
            },
            tools.indexOf(tool), onSelect = { tool = tools[it] },
        )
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
                CutTool.Light -> LightTool(vm, u)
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
    Overline("Efeito no corte")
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


// ---------------------------------------------------------------- luz de estúdio

/**
 * Luz de estúdio: a IA acha você no vídeo e as luzes agem como luz de verdade (iluminam o
 * lado virado para elas, contornam a borda, pintam a parede e projetam a sua sombra nela).
 * Tudo muda na prévia na hora.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LightTool(vm: EditorViewModel, u: EditorUi) {
    val l = u.edit.light
    val mask by vm.maskState.collectAsState()
    Toggle("Luz de estúdio", l.on, { on -> vm.updateLight { it.copy(on = on) } },
        hint = "A IA encontra você no vídeo; as luzes iluminam, contornam e fazem sombra na parede.")
    when (val m = mask) {
        is com.soundless.app.media.MaskState.Running -> if (l.on) Status(Ph.UserFocus, "A IA está encontrando você no vídeo… ${(m.progress * 100).toInt()}%")
        is com.soundless.app.media.MaskState.Failed -> if (l.on) Status(Ph.WarningCircleFill, m.message)
        else -> Unit
    }
    if (!l.on) return
    Overline("Estilo de luz", Modifier.padding(top = 12.dp))
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.soundless.app.core.LightPresets.all.forEach { p ->
            Chip(p.name, l.presetId == p.id, { vm.updateLight { p.light } })
        }
    }
    com.soundless.app.core.LightPresets.byId(l.presetId)?.let { Text(it.note, style = Type.Small, modifier = Modifier.padding(top = 6.dp)) }

    fun dir(a: Float): String {
        val x = ((a % 360f) + 360f) % 360f
        return when {
            x < 22.5f || x >= 337.5f -> "direita"; x < 67.5f -> "cima, direita"; x < 112.5f -> "de cima"; x < 157.5f -> "cima, esquerda"
            x < 202.5f -> "esquerda"; x < 247.5f -> "baixo, esquerda"; x < 292.5f -> "de baixo"; else -> "baixo, direita"
        }
    }
    val pct = { v: Float -> "${(v * 100).toInt()}%" }

    Overline("Principal", Modifier.padding(top = 16.dp))
    ParamFader("Direção", l.keyAngle, 0f..360f, 135f, { dir(it) }, { v -> vm.updateLight { it.copy(keyAngle = v, presetId = "") } }, step = 1f)
    ParamFader("De lado ↔ de frente", l.keyFront, 0f..1f, 0.45f, pct, { v -> vm.updateLight { it.copy(keyFront = v, presetId = "") } }, step = 0.01f)
    ParamFader("Força", l.keyPower, 0f..1.5f, 0.75f, pct, { v -> vm.updateLight { it.copy(keyPower = v, presetId = "") } }, step = 0.01f)
    ParamFader("Dura ↔ suave", l.keySoft, 0f..1f, 0.5f, pct, { v -> vm.updateLight { it.copy(keySoft = v, presetId = "") } }, step = 0.01f,
        hint = "Dura: sombra recortada. Suave: luz que envolve, como uma softbox.")
    LabeledLight("Cor") { com.soundless.app.ui.subtitles.ColorRow(l.keyColor, { c -> c?.let { col -> vm.updateLight { it.copy(keyColor = col, presetId = "") } } }) }

    Overline("Sombra na parede", Modifier.padding(top = 16.dp))
    ParamFader("Força da sombra", l.shadow, 0f..1f, 0.55f, pct, { v -> vm.updateLight { it.copy(shadow = v, presetId = "") } }, step = 0.01f)
    ParamFader("Distância até a parede", l.wallDistance, 0f..1f, 0.35f, pct, { v -> vm.updateLight { it.copy(wallDistance = v, presetId = "") } }, step = 0.01f,
        hint = "Quanto mais longe da parede, mais a sombra se afasta de você.")

    Overline("Recorte (luz de trás)", Modifier.padding(top = 16.dp))
    ParamFader("Lado", l.rimAngle, 0f..360f, 30f, { dir(it) }, { v -> vm.updateLight { it.copy(rimAngle = v, presetId = "") } }, step = 1f)
    ParamFader("Força", l.rimPower, 0f..1.5f, 0.6f, pct, { v -> vm.updateLight { it.copy(rimPower = v, presetId = "") } }, step = 0.01f)
    LabeledLight("Cor") { com.soundless.app.ui.subtitles.ColorRow(l.rimColor, { c -> c?.let { col -> vm.updateLight { it.copy(rimColor = col, presetId = "") } } }) }

    Overline("Preenchimento", Modifier.padding(top = 16.dp))
    ParamFader("Força", l.fillPower, 0f..1f, 0.25f, pct, { v -> vm.updateLight { it.copy(fillPower = v, presetId = "") } }, step = 0.01f,
        hint = "Clareia o lado do rosto que fica na sombra.")
    LabeledLight("Cor") { com.soundless.app.ui.subtitles.ColorRow(l.fillColor, { c -> c?.let { col -> vm.updateLight { it.copy(fillColor = col, presetId = "") } } }) }

    Overline("Luz na parede", Modifier.padding(top = 16.dp))
    ParamFader("Força", l.backPower, 0f..1.5f, 0.45f, pct, { v -> vm.updateLight { it.copy(backPower = v, presetId = "") } }, step = 0.01f)
    ParamFader("Posição ←→", l.backX, 0f..1f, 0.7f, pct, { v -> vm.updateLight { it.copy(backX = v, presetId = "") } }, step = 0.01f)
    ParamFader("Posição ↑↓", l.backY, 0f..1f, 0.3f, pct, { v -> vm.updateLight { it.copy(backY = v, presetId = "") } }, step = 0.01f)
    ParamFader("Tamanho", l.backSize, 0.1f..1f, 0.45f, pct, { v -> vm.updateLight { it.copy(backSize = v, presetId = "") } }, step = 0.01f)
    LabeledLight("Cor") { com.soundless.app.ui.subtitles.ColorRow(l.backColor, { c -> c?.let { col -> vm.updateLight { it.copy(backColor = col, presetId = "") } } }) }

    Overline("Ambiente", Modifier.padding(top = 16.dp))
    ParamFader("Escurecer a cena", l.ambient, 0f..0.9f, 0.3f, pct, { v -> vm.updateLight { it.copy(ambient = v, presetId = "") } }, step = 0.01f,
        hint = "Como apagar a luz da sala: as luzes do estúdio passam a mandar.")
}

@Composable
private fun LabeledLight(label: String, content: @Composable () -> Unit) {
    Column(Modifier.padding(top = 8.dp)) {
        Text(label, style = Type.Small.copy(color = Palette.TextDim))
        Spacer(Modifier.height(6.dp))
        content()
    }
}
