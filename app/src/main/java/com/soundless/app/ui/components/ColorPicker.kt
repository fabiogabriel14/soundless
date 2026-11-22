package com.soundless.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import java.util.Locale

/** Cores escolhidas no seletor livre durante a sessão (as mais recentes primeiro). */
object RecentColors {
    val list = mutableStateListOf<Int>()
    fun add(c: Int) {
        list.remove(c)
        list.add(0, c)
        while (list.size > 8) list.removeAt(list.lastIndex)
    }
}

/**
 * Seletor de cor livre: quadro de saturação × brilho, barra de matiz,
 * campo hexadecimal e cores recentes.
 */
@Composable
fun ColorPickerDialog(initial: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val hsv0 = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial or 0xFF000000.toInt(), it) } }
    var hue by remember { mutableFloatStateOf(hsv0[0]) }
    var sat by remember { mutableFloatStateOf(hsv0[1]) }
    var value by remember { mutableFloatStateOf(hsv0[2]) }
    val color = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))
    var hex by remember { mutableStateOf(toHex(initial)) }
    var editingHex by remember { mutableStateOf(false) }
    if (!editingHex) hex = toHex(color)

    fun setFrom(c: Int) {
        val h = FloatArray(3)
        android.graphics.Color.colorToHSV(c, h)
        hue = h[0]; sat = h[1]; value = h[2]
    }

    AppDialog(onDismiss) {
        Text("Escolher cor", style = Type.Title)
        Spacer(Modifier.height(14.dp))

        // quadro saturação (x) × brilho (y)
        Box(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(12.dp))) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .pointerInput(Unit) {
                        fun pick(o: Offset) {
                            editingHex = false
                            sat = (o.x / size.width).coerceIn(0f, 1f)
                            value = 1f - (o.y / size.height).coerceIn(0f, 1f)
                        }
                        detectTapGestures { pick(it) }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            editingHex = false
                            sat = (change.position.x / size.width).coerceIn(0f, 1f)
                            value = 1f - (change.position.y / size.height).coerceIn(0f, 1f)
                        }
                    },
            ) {
                val pure = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)))
                drawRect(Brush.horizontalGradient(listOf(Color.White, pure)))
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                val p = Offset(sat * size.width, (1f - value) * size.height)
                drawCircle(Color.White, 11.dp.toPx(), p, style = Stroke(3.dp.toPx()))
                drawCircle(Color.Black.copy(alpha = 0.4f), 12.5.dp.toPx(), p, style = Stroke(1.dp.toPx()))
            }
        }
        Spacer(Modifier.height(14.dp))

        // barra de matiz
        val hues = remember { (0..6).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f))) } }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(Unit) {
                    detectTapGestures { editingHex = false; hue = (it.x / size.width).coerceIn(0f, 1f) * 360f }
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        editingHex = false
                        hue = (change.position.x / size.width).coerceIn(0f, 1f) * 360f
                    }
                },
        ) {
            drawRoundRect(Brush.horizontalGradient(hues), cornerRadius = CornerRadius(size.height / 2))
            val x = hue / 360f * size.width
            drawCircle(Color.White, size.height / 2 - 2.dp.toPx(), Offset(x.coerceIn(size.height / 2, size.width - size.height / 2), size.height / 2), style = Stroke(3.dp.toPx()))
        }
        Spacer(Modifier.height(14.dp))

        // prévia + hexadecimal
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(Color(color)).border(1.dp, Palette.LineStrong, RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(12.dp))
            BasicTextField(
                value = hex,
                onValueChange = { t ->
                    editingHex = true
                    hex = t.uppercase(Locale.US).filter { it == '#' || it.isDigit() || it in 'A'..'F' }.take(7)
                    parseHex(hex)?.let { setFrom(it) }
                },
                singleLine = true,
                textStyle = Type.Value.copy(color = Palette.Text, fontSize = Type.Title.fontSize),
                cursorBrush = SolidColor(Palette.Signal),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.Bg)
                    .border(1.dp, Palette.LineStrong, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            )
        }

        if (RecentColors.list.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Overline("Recentes")
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RecentColors.list.forEach { c ->
                    Box(Modifier.size(30.dp).clip(CircleShape).background(Color(c)).border(1.dp, Palette.LineStrong, CircleShape).clickable { editingHex = false; setFrom(c) })
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(null, "Cancelar", Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton(null, "Aplicar", Modifier.weight(1f)) {
                RecentColors.add(color)
                onPick(color)
            }
        }
    }
}

private fun toHex(c: Int) = String.format(Locale.US, "#%06X", c and 0xFFFFFF)

private fun parseHex(s: String): Int? {
    val h = s.removePrefix("#")
    if (h.length != 6) return null
    return h.toLongOrNull(16)?.let { (0xFF000000 or it).toInt() }
}
