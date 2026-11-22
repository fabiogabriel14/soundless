package com.soundless.app.ui.subtitles

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.subtitles.FontEntry
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.ParamFader
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import java.util.Locale

/**
 * Edição de UMA palavra: texto, fonte, tamanho, cor, negrito/itálico, destaque,
 * tempo e quebra de linha. Aparece ao tocar numa palavra no vídeo ou no texto.
 */
@UnstableApi
@Composable
fun WordInspector(vm: SubtitlesViewModel, doc: SubtitleDoc, i: Int, user: List<FontEntry>, host: SubtitleHost) {
    val w = doc.words[i]
    val ws = w.style
    val focus = LocalFocusManager.current
    var text by remember(i, w.text) { mutableStateOf(w.text.trim()) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Signal.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Overline("Palavra ${i + 1} de ${doc.words.size}", Modifier.weight(1f), color = Palette.Signal)
            IconBtn(Ph.ArrowLineLeft, "Anterior", { vm.selectRelative(-1); doc.words.getOrNull(i - 1)?.let { host.seek(it.startMs + 10) } }, enabled = i > 0, size = 36.dp)
            IconBtn(Ph.ArrowLineRight, "Próxima", { vm.selectRelative(1); doc.words.getOrNull(i + 1)?.let { host.seek(it.startMs + 10) } }, enabled = i < doc.words.lastIndex, size = 36.dp)
            IconBtn(Ph.X, "Fechar", { vm.select(null) }, size = 36.dp)
        }
        Spacer(Modifier.height(8.dp))
        BasicTextField(
            value = text,
            onValueChange = { text = it.take(40) },
            singleLine = true,
            textStyle = Type.Title.copy(color = Palette.Text),
            cursorBrush = SolidColor(Palette.Signal),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { vm.wordText(i, text); focus.clearFocus() }),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Bg)
                .border(1.dp, Palette.LineStrong, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
        if (text != w.text.trim()) {
            Text(
                "Toque em concluir no teclado para salvar o texto", style = Type.Small.copy(color = Palette.Signal),
                modifier = Modifier.padding(top = 4.dp).clickable { vm.wordText(i, text); focus.clearFocus() },
            )
        }

        Spacer(Modifier.height(10.dp))
        Text("Fonte desta palavra", style = Type.Label)
        FontPicker(vm.fonts, user, ws.fontId, { id -> vm.wordStyle(i) { it.copy(fontId = id) } }, host.pickFont, { vm.deleteFont(it.id) }, allowInherit = true)

        ParamFader(
            "Tamanho desta palavra", ws.scale ?: 1f, 0.5f..3f, 1f, { String.format(Locale.US, "%.0f%%", it * 100) },
            { v -> vm.wordStyle(i) { it.copy(scale = if (kotlin.math.abs(v - 1f) < 0.01f) null else v) } }, step = 0.05f,
        )

        LabeledRow("Cor") { ColorRow(ws.color, { c -> vm.wordStyle(i) { it.copy(color = c) } }, allowNone = true) }
        LabeledRow("Destaque (caixa atrás)") { ColorRow(ws.highlight, { c -> vm.wordStyle(i) { it.copy(highlight = c) } }, allowNone = true, noneLabel = "Sem") }

        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Negrito", ws.bold == true, { vm.wordStyle(i) { it.copy(bold = if (it.bold == true) null else true) } })
            Chip("Itálico", ws.italic == true, { vm.wordStyle(i) { it.copy(italic = if (it.italic == true) null else true) } })
            Chip("Quebrar depois", w.breakAfter, { vm.toggleBreak(i) })
        }

        Spacer(Modifier.height(12.dp))
        Text("Tempo", style = Type.Label)
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(String.format(Locale.US, "%.2f s → %.2f s", w.startMs / 1000f, w.endMs / 1000f), style = Type.Value, modifier = Modifier.weight(1f))
            Chip("−50 ms", false, { vm.nudgeWord(i, -50, -50) })
            Spacer(Modifier.width(6.dp))
            Chip("+50 ms", false, { vm.nudgeWord(i, 50, 50) })
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action(Ph.Copy, "Igual em todas \"${w.text.trim().take(12)}\"") { vm.applyStyleToSame(i) }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action(Ph.ArrowCounterClockwise, "Restaurar estilo") { vm.resetWordStyle(i) }
            Action(Ph.Trash, "Excluir palavra", danger = true) { vm.deleteWord(i) }
        }
    }
}

@Composable
private fun Action(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, Palette.LineStrong, RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (danger) Palette.Danger else Palette.Text, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = Type.Label.copy(color = if (danger) Palette.Danger else Palette.Text))
    }
}
