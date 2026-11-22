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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
 * Seletor de fonte: cada opção é desenhada na própria fonte. Inclui "Enviar fonte"
 * e, para estilo de palavra, a opção "Igual ao geral".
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
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
        item {
            Column(
                Modifier.width(96.dp).height(64.dp).clip(RoundedCornerShape(10.dp))
                    .border(1.dp, Palette.LineStrong, RoundedCornerShape(10.dp)).clickable(onClick = onUpload).padding(8.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Ph.Plus, null, tint = Palette.Signal, modifier = Modifier.size(16.dp))
                Text("Enviar fonte", style = Type.Small.copy(color = Palette.TextDim))
            }
        }
        if (allowInherit) {
            item {
                FontCard("Igual ao geral", null, selected == null, { onSelect(null) }, null)
            }
        }
        items(all, key = { it.id }) { f ->
            val family = remember(f.id) { FontFamily(fonts.typeface(f.id)) }
            FontCard(f.name, family, selected == f.id, { onSelect(f.id) }, if (f.user) ({ onDeleteUser(f) }) else null)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FontCard(name: String, family: FontFamily?, on: Boolean, onClick: () -> Unit, onLong: (() -> Unit)?) {
    Column(
        Modifier
            .width(104.dp)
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

/** Amostras de cor + barra de matiz para qualquer cor. */
@Composable
fun ColorRow(selected: Int?, onSelect: (Int?) -> Unit, allowNone: Boolean = false, noneLabel: String = "Padrão") {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, contentPadding = PaddingValues(vertical = 4.dp)) {
        if (allowNone) {
            item {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).border(1.5.dp, if (selected == null) Palette.Signal else Palette.LineStrong, CircleShape)
                        .clickable { onSelect(null) },
                    contentAlignment = Alignment.Center,
                ) { Text(noneLabel.take(1), style = Type.Label.copy(color = Palette.TextDim)) }
            }
        }
        items(SubColors) { c ->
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
        item {
            // cor livre: toque para girar pelo círculo cromático
            val hues = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(Brush.sweepGradient(hues))
                        .clickable {
                            val hsv = FloatArray(3)
                            android.graphics.Color.colorToHSV(selected ?: 0xFFFF0000.toInt(), hsv)
                            hsv[0] = (hsv[0] + 24f) % 360f
                            hsv[1] = hsv[1].coerceAtLeast(0.7f); hsv[2] = hsv[2].coerceAtLeast(0.85f)
                            onSelect(android.graphics.Color.HSVToColor(hsv))
                        },
                )
                Spacer(Modifier.width(6.dp))
                Text("Outra", style = Type.Small)
            }
        }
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
