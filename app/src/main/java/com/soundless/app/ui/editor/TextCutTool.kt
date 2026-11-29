package com.soundless.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.SubWord
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.PrimaryButton
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type

/** Estado de cada palavra no texto. */
private enum class WordState { Kept, Mine, Auto }

/**
 * Editar o vídeo editando o texto: a transcrição vira o editor. Marque um trecho
 * (toque na primeira e na última palavra) e corte; o vídeo acompanha. Trechos
 * cortados aparecem riscados e voltam com "Restaurar". Riscado claro = corte automático.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun TextCutTool(
    vm: EditorViewModel,
    u: EditorUi,
    words: List<SubWord>?,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    onNeedSubtitles: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (words.isNullOrEmpty()) {
        Column(modifier.padding(16.dp)) {
            Text("Edite o vídeo pelo texto", style = Type.Title)
            Text(
                "Apague frases da transcrição e elas somem do vídeo. Primeiro, o app precisa transcrever a fala.",
                style = Type.Small, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
            )
            PrimaryButton(Ph.TextAa, "Transcrever o vídeo", onClick = onNeedSubtitles)
        }
        return
    }
    val e = u.edit
    val gaps = u.cuts.gaps
    // estado de cada palavra (o centro da palavra dentro de um corte)
    val states = remember(words, e.textCuts, gaps) {
        words.map { w ->
            val mid = (w.startMs + w.endMs) / 2
            when {
                e.textCuts.any { mid in it } -> WordState.Mine
                gaps.any { mid in it } -> WordState.Auto
                else -> WordState.Kept
            }
        }
    }
    // parágrafos: quebra em pausas longas depois de fim de frase
    val paragraphs = remember(words) {
        val out = mutableListOf<IntRange>()
        var a = 0
        for (i in words.indices) {
            val end = words[i].text.trimEnd().lastOrNull()?.let { it in ".!?…" } == true
            val gap = (words.getOrNull(i + 1)?.startMs ?: Long.MAX_VALUE) - words[i].endMs
            if ((end && gap > 1100) || gap > 2500 || (end && i - a > 55) || i == words.lastIndex) { out += a..i; a = i + 1 }
        }
        out
    }
    var anchor by remember { mutableStateOf<Int?>(null) }
    var focus by remember { mutableStateOf<Int?>(null) }
    val sel: IntRange? = anchor?.let { a -> val f = focus ?: a; minOf(a, f)..maxOf(a, f) }
    val playing = words.indexOfFirst { positionMs in it.startMs until maxOf(it.endMs, it.startMs + 80) }

    val list = rememberLazyListState()
    // acompanha a fala enquanto toca (quando não há seleção)
    val curPara = paragraphs.indexOfFirst { playing in it }
    LaunchedEffect(curPara) {
        if (curPara >= 0 && sel == null && !list.isScrollInProgress) {
            val visible = list.layoutInfo.visibleItemsInfo.map { it.index }
            if (curPara + 1 !in visible) list.animateScrollToItem((curPara).coerceAtLeast(0))
        }
    }

    Column(modifier) {
        // barra de ações fixa
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (sel == null) {
                val mine = e.textCuts.size
                Text(
                    if (mine > 0) "$mine trecho${if (mine > 1) "s" else ""} cortado${if (mine > 1) "s" else ""} por você" else "Toque numa palavra para começar",
                    style = Type.Small, modifier = Modifier.weight(1f),
                )
                if (mine > 0) Chip("Restaurar tudo", false, { vm.updateEdit { it.copy(textCuts = emptyList()) } }, icon = Ph.ArrowCounterClockwise)
            } else {
                val n = sel.last - sel.first + 1
                val anyCut = sel.any { states[it] != WordState.Kept }
                val anyKept = sel.any { states[it] == WordState.Kept }
                Text("$n palavra${if (n > 1) "s" else ""}", style = Type.Label, modifier = Modifier.weight(1f))
                if (anyKept) Chip("Cortar", true, { vm.cutWords(sel.first, sel.last); anchor = null; focus = null }, icon = Ph.Scissors)
                if (anyCut) Chip("Restaurar", false, { vm.restoreWords(sel.first, sel.last); anchor = null; focus = null }, icon = Ph.ArrowCounterClockwise)
                com.soundless.app.ui.components.IconBtn(Ph.X, "Limpar seleção", { anchor = null; focus = null }, size = 34.dp)
            }
        }
        if (sel != null && anchor == focus) {
            Text(
                "Toque na última palavra para marcar o trecho",
                style = Type.Small.copy(color = Palette.Signal), modifier = Modifier.padding(start = 16.dp, bottom = 4.dp),
            )
        }
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(paragraphs, key = { _, p -> p.first }) { _, p ->
                Paragraph(
                    words, p, states, sel, playing,
                    onTap = { i ->
                        val a = anchor
                        when {
                            a == null -> { anchor = i; focus = i; onSeek(words[i].startMs) }
                            focus == a && i != a -> focus = i
                            else -> { anchor = i; focus = i; onSeek(words[i].startMs) }
                        }
                    },
                    onLong = { i ->
                        // segurar marca a frase inteira
                        val s = com.soundless.app.core.Disfluencies.sentences(words).firstOrNull { i in it } ?: (i..i)
                        anchor = s.first; focus = s.last
                    },
                )
            }
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Legend(Palette.Danger, "cortado por você")
            Spacer(Modifier.width(14.dp))
            Legend(Palette.TextFaint, "corte automático")
        }
    }
}

@Composable
private fun Legend(color: androidx.compose.ui.graphics.Color, text: String) {
    Box(Modifier.size(width = 14.dp, height = 2.dp).background(color))
    Spacer(Modifier.width(6.dp))
    Text(text, style = Type.Small)
}

@Composable
private fun Paragraph(
    words: List<SubWord>,
    p: IntRange,
    states: List<WordState>,
    sel: IntRange?,
    playing: Int,
    onTap: (Int) -> Unit,
    onLong: (Int) -> Unit,
) {
    // texto + início de cada palavra no texto (para saber em qual palavra o dedo tocou)
    val starts = remember(p, words) { IntArray(p.last - p.first + 1) }
    val text: AnnotatedString = buildAnnotatedString {
        for (i in p) {
            val k = i - p.first
            if (k > 0) append(" ")
            starts[k] = length
            val st = states[i]
            val inSel = sel != null && i in sel
            val style = SpanStyle(
                color = when {
                    st == WordState.Mine -> Palette.Danger.copy(alpha = 0.75f)
                    st == WordState.Auto -> Palette.TextFaint
                    i == playing -> Palette.Signal
                    else -> Palette.Text
                },
                textDecoration = if (st != WordState.Kept) TextDecoration.LineThrough else null,
                background = if (inSel) Palette.SignalDeep else androidx.compose.ui.graphics.Color.Unspecified,
            )
            withStyle(style) { append(words[i].text.trim()) }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    fun wordAt(off: Int): Int {
        var k = 0
        for (j in starts.indices) if (starts[j] <= off) k = j
        return p.first + k
    }
    Text(
        text,
        style = Type.Body.copy(fontSize = 17.sp, lineHeight = 28.sp),
        onTextLayout = { layout = it },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .pointerInput(p) {
                detectTapGestures(
                    onTap = { pos -> layout?.let { onTap(wordAt(it.getOffsetForPosition(pos))) } },
                    onLongPress = { pos -> layout?.let { onLong(wordAt(it.getOffsetForPosition(pos))) } },
                )
            },
    )
}
