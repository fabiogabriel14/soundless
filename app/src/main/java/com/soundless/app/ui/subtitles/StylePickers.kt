package com.soundless.app.ui.subtitles

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soundless.app.subtitles.FontEntry
import com.soundless.app.subtitles.FontRegistry
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type

/** Cores de legenda mais usadas. */
val SubColors = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFFFFD43B, 0xFFFF8A3D, 0xFFFF3B5C, 0xFFEF4444,
    0xFFA3E635, 0xFF22C55E, 0xFF5CE1E6, 0xFF3B82F6, 0xFFA78BFA, 0xFFF472B6,
).map { it.toInt() }

/**
 * Seletor de fonte: categorias em chips e uma grade onde cada opção é desenhada na
 * própria fonte. Inclui "Enviar fonte" e, para estilo de palavra, "Igual ao geral".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FontPicker(
    fonts: FontRegistry,
    user: List<FontEntry>,
    selected: String?,
    onSelect: (String?) -> Unit,
    onUpload: () -> Unit,
    onDeleteUser: (FontEntry) -> Unit,
    allowInherit: Boolean = false,
) {
    val all = remember(user) { fonts.builtIn + user }
    val cats = remember(user) { listOf("Todas") + fonts.builtIn.map { it.category }.distinct() + if (user.isNotEmpty()) listOf("Suas fontes") else emptyList() }
    var cat by rememberSaveable { mutableStateOf(all.firstOrNull { it.id == selected }?.category ?: "Todas") }
    if (cat !in cats) cat = "Todas"
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
        items(cats) { c ->
            val n = if (c == "Todas") all.size else all.count { it.category == c }
            com.soundless.app.ui.components.Chip("$c · $n", cat == c, { cat = c })
        }
    }
    val shown = all.filter { cat == "Todas" || it.category == cat }
    val cells: List<FontEntry?> = buildList {
        add(null) // "Enviar fonte"
        if (allowInherit) add(FontEntry("__inherit__", "Igual ao geral", ""))
        addAll(shown)
    }
    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cells.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { f ->
                    val m = Modifier.weight(1f)
                    when {
                        f == null -> Column(
                            m.height(64.dp).clip(RoundedCornerShape(10.dp))
                                .border(1.dp, Palette.LineStrong, RoundedCornerShape(10.dp)).clickable(onClick = onUpload).padding(8.dp),
                            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(Ph.Plus, null, tint = Palette.Signal, modifier = Modifier.size(16.dp))
                            Text("Enviar fonte", style = Type.Small.copy(color = Palette.TextDim))
                        }
                        f.id == "__inherit__" -> FontCard("Igual ao geral", null, selected == null, { onSelect(null) }, null, m)
                        else -> {
                            val family = remember(f.id) { FontFamily(fonts.typeface(f.id)) }
                            FontCard(f.name, family, selected == f.id, { onSelect(f.id) }, if (f.user) ({ onDeleteUser(f) }) else null, m)
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FontCard(name: String, family: FontFamily?, on: Boolean, onClick: () -> Unit, onLong: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(
        modifier
            .height(64.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (on) Palette.SignalDeep else Palette.Bg)
            .border(1.dp, if (on) Palette.Signal.copy(alpha = 0.6f) else Palette.Line, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            "Aa Bb",
            style = TextStyle(fontFamily = family ?: FontFamily.Default, fontSize = 20.sp, color = if (on) Palette.Signal else Palette.Text),
            maxLines = 1,
        )
        Text(name, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Amostras de cor, cores recentes e "Outra" (seletor livre com matiz, saturação e hexadecimal). */
@Composable
fun ColorRow(selected: Int?, onSelect: (Int?) -> Unit, allowNone: Boolean = false, noneLabel: String = "Padrão") {
    var picking by remember { mutableStateOf(false) }
    val recent = com.soundless.app.ui.components.RecentColors.list.filter { it !in SubColors }
    val custom = selected != null && (selected or 0xFF000000.toInt()) !in SubColors && (selected or 0xFF000000.toInt()) !in recent
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, contentPadding = PaddingValues(vertical = 4.dp)) {
        // "Outra" primeiro: fica sempre visível, sem precisar rolar
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val hues = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
                Box(
                    Modifier.size(34.dp).clip(CircleShape)
                        .border(if (custom) 2.5.dp else 0.dp, if (custom) Palette.Signal else Color.Transparent, CircleShape)
                        .padding(if (custom) 4.dp else 0.dp)
                        .clip(CircleShape)
                        .background(if (custom) SolidColor(Color(selected!!)) else Brush.sweepGradient(hues))
                        .clickable { picking = true },
                    contentAlignment = Alignment.Center,
                ) { if (!custom) Icon(Ph.Plus, "Outra cor", tint = Color.White, modifier = Modifier.size(14.dp)) }
            }
        }
        if (allowNone) {
            item {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).border(1.5.dp, if (selected == null) Palette.Signal else Palette.LineStrong, CircleShape)
                        .clickable { onSelect(null) },
                    contentAlignment = Alignment.Center,
                ) { Text(noneLabel.take(1), style = Type.Label.copy(color = Palette.TextDim)) }
            }
        }
        items(recent + SubColors) { c ->
            val on = selected != null && (selected or 0xFF000000.toInt()) == c
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .border(if (on) 2.5.dp else 1.dp, if (on) Palette.Signal else Palette.LineStrong, CircleShape)
                    .padding(if (on) 4.dp else 2.dp)
                    .clip(CircleShape)
                    .background(Color(c))
                    .clickable { onSelect(c) },
            )
        }
    }
    if (picking) {
        com.soundless.app.ui.components.ColorPickerDialog(
            initial = selected ?: 0xFFFF3B5C.toInt(),
            onPick = { onSelect(it); picking = false },
            onDismiss = { picking = false },
        )
    }
}

/** Escolha entre opções curtas, com rótulo em caixa-alta. */
@Composable
fun LabeledRow(label: String, content: @Composable () -> Unit) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(label, style = Type.Label)
        Spacer(Modifier.height(6.dp))
        content()
    }
}
