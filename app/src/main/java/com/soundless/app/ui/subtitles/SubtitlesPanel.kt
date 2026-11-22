package com.soundless.app.ui.subtitles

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.SubAnimation
import com.soundless.app.core.SubBox
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.core.SubtitlePresets
import com.soundless.app.subtitles.Languages
import com.soundless.app.subtitles.WhisperModel
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.ConfirmDialog
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.ParamFader
import com.soundless.app.ui.components.PrimaryButton
import com.soundless.app.ui.components.SecondaryButton
import com.soundless.app.ui.components.Section
import com.soundless.app.ui.components.Segmented
import com.soundless.app.ui.components.TextInputDialog
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.editor.fmtTime
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import java.util.Locale

/** Ações que dependem da Activity (seletores de arquivo, player). */
class SubtitleHost(
    val pickFont: () -> Unit,
    val seek: (Long) -> Unit,
    val pause: () -> Unit,
    val generate: () -> Unit,
)

@kotlin.OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
fun SubtitlesPanel(vm: SubtitlesViewModel, media: MediaInfo, host: SubtitleHost, positionMs: Long) {
    val u by vm.ui.collectAsState()
    val user by vm.userFonts.collectAsState()
    val doc = u.doc

    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (val ph = u.phase) {
            is SubPhase.Working -> WorkingCard(ph, vm::cancel)
            is SubPhase.Error -> ErrorCard(ph.message) { host.generate() }
            SubPhase.Idle -> Unit
        }
        if (doc == null || doc.isEmpty) {
            if (u.phase !is SubPhase.Working) GenerateCard(vm, u.model, u.language, host.generate)
            return@Column
        }

        // seleção de palavra: inspetor no topo do painel
        u.selected?.let { i ->
            if (i in doc.words.indices) WordInspector(vm, doc, i, user, host)
        }

        HeaderRow(vm, doc, u.canUndo, u.canRedo, host)

        Overline("Estilos prontos", Modifier.padding(top = 4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(SubtitlePresets.all) { (name, style) ->
                Chip(name, doc.style == style, { vm.style { style } })
            }
        }

        Section("Fonte e tamanho", Ph.TextAa, "${vm.fonts.name(doc.style.fontId)} · ${String.format(Locale.US, "%.1f", doc.style.sizePct)}%", initiallyOpen = true) {
            Spacer(Modifier.height(8.dp))
            FontPicker(vm.fonts, user, doc.style.fontId, { id -> if (id != null) vm.style { it.copy(fontId = id) } }, host.pickFont, { vm.deleteFont(it.id) })
            Text("Segure uma fonte sua para removê-la.", style = Type.Small, modifier = Modifier.padding(top = 4.dp))
            ParamFader("Tamanho", doc.style.sizePct, 2.5f..11f, 5.2f, { String.format(Locale.US, "%.1f%%", it) }, { v -> vm.style { it.copy(sizePct = v) } }, step = 0.1f)
            ParamFader("Espaçamento entre letras", doc.style.letterSpacing, -0.05f..0.3f, 0f, { String.format(Locale.US, "%.2f", it) }, { v -> vm.style { it.copy(letterSpacing = v) } }, step = 0.01f, bipolar = true)
            Toggle("Tudo em maiúsculas", doc.style.uppercase, { on -> vm.style { it.copy(uppercase = on) } })
        }

        Section("Cores e contorno", Ph.Selection, "texto, palavra falada, contorno e caixa") {
            LabeledRow("Texto") { ColorRow(doc.style.color, { c -> c?.let { col -> vm.style { it.copy(color = col) } } }) }
            LabeledRow("Palavra sendo falada") { ColorRow(doc.style.activeColor, { c -> c?.let { col -> vm.style { it.copy(activeColor = col) } } }) }
            LabeledRow("Contorno") { ColorRow(doc.style.strokeColor, { c -> c?.let { col -> vm.style { it.copy(strokeColor = col) } } }) }
            ParamFader("Espessura do contorno", doc.style.strokePct, 0f..30f, 14f, { if (it < 0.5f) "sem" else "${it.toInt()}%" }, { v -> vm.style { it.copy(strokePct = v) } }, step = 1f)
            Toggle("Sombra", doc.style.shadow, { on -> vm.style { it.copy(shadow = on) } })
            LabeledRow("Caixa de fundo") {
                Segmented(SubBox.entries.toList(), doc.style.box, { it.label }, { b -> vm.style { it.copy(box = b) } }, Modifier.fillMaxWidth())
            }
            if (doc.style.box != SubBox.None) {
                LabeledRow("Cor da caixa") { ColorRow(doc.style.boxColor or 0xFF000000.toInt(), { c -> c?.let { col -> vm.style { it.copy(boxColor = (col and 0x00FFFFFF) or (it.boxColor and 0xFF000000.toInt())) } } }) }
                ParamFader(
                    "Opacidade da caixa", ((doc.style.boxColor ushr 24) and 0xFF) / 255f, 0.2f..1f, 0.8f, { "${(it * 100).toInt()}%" },
                    { v -> vm.style { it.copy(boxColor = (it.boxColor and 0x00FFFFFF) or ((v * 255).toInt() shl 24)) } }, step = 0.05f,
                )
            }
        }

        Section("Posição e ritmo", Ph.Faders, "${doc.style.animation.label} · ${doc.style.maxWordsPerLine} palavras/linha") {
            ParamFader("Altura na tela", doc.style.positionY, 0.1f..0.92f, 0.78f, { "${(it * 100).toInt()}%" }, { v -> vm.style { it.copy(positionY = v) } }, step = 0.01f,
                hint = "Deixe acima da área de botões do TikTok/Reels (~78%).")
            ParamFader("Palavras por linha", doc.style.maxWordsPerLine.toFloat(), 1f..8f, 4f, { "${it.toInt()}" }, { v -> vm.style { it.copy(maxWordsPerLine = v.toInt()) } }, step = 1f)
            ParamFader("Linhas por legenda", doc.style.maxLines.toFloat(), 1f..3f, 2f, { "${it.toInt()}" }, { v -> vm.style { it.copy(maxLines = v.toInt()) } }, step = 1f)
            LabeledRow("Animação") {
                Segmented(SubAnimation.entries.toList(), doc.style.animation, { it.label }, { a -> vm.style { it.copy(animation = a) } }, Modifier.fillMaxWidth())
            }
            SyncRow(vm)
        }

        TextList(vm, doc, u.selected, positionMs, host)
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun WorkingCard(ph: SubPhase.Working, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel)
            .border(1.dp, Palette.Line, RoundedCornerShape(14.dp)).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Overline(ph.label, Modifier.weight(1f), color = Palette.Signal)
            Text("${(ph.progress * 100).toInt()}%", style = Type.Value)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Line)) {
            Box(Modifier.fillMaxWidth(ph.progress.coerceIn(0.01f, 1f)).fillMaxHeight().background(Palette.Signal))
        }
        Text("Tudo roda no aparelho. Vídeos longos levam alguns minutos.", style = Type.Small, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(10.dp))
        SecondaryButton(Ph.X, "Cancelar", onClick = onCancel)
    }
}

@Composable
private fun ErrorCard(msg: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel).border(1.dp, Palette.Danger.copy(alpha = 0.4f), RoundedCornerShape(14.dp)).padding(16.dp)) {
        Text(msg, style = Type.Body.copy(color = Palette.Text))
        Spacer(Modifier.height(10.dp))
        SecondaryButton(Ph.ArrowsClockwise, "Tentar de novo", onClick = onRetry)
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
private fun GenerateCard(vm: SubtitlesViewModel, model: WhisperModel, language: String, onGenerate: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel)
            .border(1.dp, Palette.Line, RoundedCornerShape(14.dp)).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Ph.Subtitles, null, tint = Palette.Signal, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("Legendas automáticas", style = Type.Title)
        }
        Text(
            "Transcreve a fala com tempo de cada palavra usando o Whisper no próprio celular. Depois você edita texto, fonte, cor e tamanho, inclusive de uma palavra só.",
            style = Type.Small, modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(Modifier.height(14.dp))
        Overline("Modelo")
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WhisperModel.entries.forEach { m ->
                val ready = vm.models.isReady(m)
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .background(if (m == model) Palette.SignalDeep else Palette.Bg)
                        .border(1.dp, if (m == model) Palette.Signal.copy(alpha = 0.6f) else Palette.Line, RoundedCornerShape(10.dp))
                        .clickable { vm.setModel(m) }.padding(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(m.label, style = Type.Label.copy(color = if (m == model) Palette.Signal else Palette.Text), modifier = Modifier.weight(1f))
                        if (ready) Icon(Ph.Check, null, tint = Palette.Ok, modifier = Modifier.size(14.dp))
                    }
                    Text(if (ready) "Baixado · pronto" else m.detail, style = Type.Small)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Overline("Idioma da fala")
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Languages.forEach { (code, name) -> Chip(name, language == code, { vm.setLanguage(code) }) }
        }
        Spacer(Modifier.height(16.dp))
        PrimaryButton(Ph.Subtitles, if (vm.models.isReady(model)) "Gerar legendas" else "Baixar modelo e gerar", onClick = onGenerate)
        Text("O modelo é baixado uma vez (precisa de internet só nessa hora).", style = Type.Small, modifier = Modifier.padding(top = 8.dp))
    }
}

@UnstableApi
@Composable
private fun HeaderRow(vm: SubtitlesViewModel, doc: SubtitleDoc, canUndo: Boolean, canRedo: Boolean, host: SubtitleHost) {
    var confirmClear by remember { mutableStateOf(false) }
    var confirmRedo by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf(false) }
    var replaceFrom by remember { mutableStateOf<String?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Legendas", style = Type.Title)
            Text("${doc.words.size} palavras · ${doc.cues().size} blocos · ${Languages.firstOrNull { it.first == doc.language }?.second ?: doc.language}", style = Type.Small)
        }
        IconBtn(Ph.ArrowUUpLeft, "Desfazer", vm::undo, enabled = canUndo, size = 38.dp)
        IconBtn(Ph.ArrowUUpRight, "Refazer", vm::redo, enabled = canRedo, size = 38.dp)
        IconBtn(Ph.MagnifyingGlass, "Substituir", { replacing = true }, size = 38.dp)
        IconBtn(Ph.ArrowsClockwise, "Gerar de novo", { confirmRedo = true }, size = 38.dp)
        IconBtn(Ph.Trash, "Apagar legendas", { confirmClear = true }, size = 38.dp, tint = Palette.TextDim)
    }
    if (confirmClear) ConfirmDialog("Apagar as legendas?", "Texto e estilos deste arquivo serão removidos.", "Apagar", danger = true,
        onConfirm = { vm.clearAll(); confirmClear = false }, onDismiss = { confirmClear = false })
    if (confirmRedo) ConfirmDialog("Gerar de novo?", "As edições de texto e de palavras serão substituídas. O estilo geral é mantido.", "Gerar",
        onConfirm = { confirmRedo = false; host.generate() }, onDismiss = { confirmRedo = false })
    if (replacing) TextInputDialog("Substituir palavra", "", "Próximo", { replaceFrom = it; replacing = false }, { replacing = false },
        hint = "Qual palavra corrigir em todo o texto? Ex.: um nome que o reconhecimento errou.")
    replaceFrom?.let { from ->
        TextInputDialog("Trocar \"$from\" por", from, "Substituir", { vm.replaceAll(from, it); replaceFrom = null }, { replaceFrom = null })
    }
}

@UnstableApi
@Composable
private fun SyncRow(vm: SubtitlesViewModel) {
    Column(Modifier.padding(top = 8.dp)) {
        Text("Sincronia", style = Type.Label)
        Text("Adiante ou atrase todas as legendas.", style = Type.Small)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-500L, -100L, 100L, 500L).forEach { d ->
                Chip(if (d > 0) "+${d} ms" else "$d ms", false, { vm.shiftAll(d) })
            }
        }
    }
}

/** Texto completo, agrupado como aparece na tela. Toque numa palavra para editá-la. */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
private fun TextList(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int?, positionMs: Long, host: SubtitleHost) {
    val cues = remember(doc) { doc.cues() }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel)
            .border(1.dp, Palette.Line, RoundedCornerShape(14.dp)).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Overline("Texto", Modifier.weight(1f))
            Text("sublinhado = conferir", style = Type.Small.copy(color = Palette.Signal))
        }
        Spacer(Modifier.height(8.dp))
        cues.forEach { cue ->
            val playing = positionMs >= cue.startMs && positionMs < cue.endMs
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text(
                    fmtTime(cue.startMs), style = Type.Value.copy(color = if (playing) Palette.Signal else Palette.TextFaint, fontSize = Type.Small.fontSize),
                    modifier = Modifier.width(48.dp).padding(top = 6.dp).clickable { host.seek(cue.startMs) },
                )
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    cue.wordIdx.forEach { i ->
                        val w = doc.words[i]
                        val on = i == selected
                        val styled = !w.style.isEmpty
                        Text(
                            w.text.trim(),
                            style = Type.Body.copy(
                                color = when { on -> Palette.Bg; styled -> Palette.Signal; else -> Palette.Text },
                                textDecoration = if (w.confidence < 0.55f) TextDecoration.Underline else null,
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (on) Palette.Signal else Palette.Bg)
                                .clickable {
                                    vm.select(i)
                                    host.pause()
                                    host.seek(w.startMs + 10)
                                }
                                .padding(horizontal = 7.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
