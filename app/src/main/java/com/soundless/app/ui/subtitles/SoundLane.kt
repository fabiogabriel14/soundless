package com.soundless.app.ui.subtitles

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.soundless.app.core.SubSfx
import com.soundless.app.core.SubSound
import com.soundless.app.ui.components.TimelineView
import com.soundless.app.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.max

/** Cor de cada família de som na faixa. */
fun soundColor(k: SubSfx): Color = when (k.group) {
    "Impacto" -> Color(0xFFF87171)
    "Toque" -> Color(0xFF5EEAD4)
    "Brilho" -> Color(0xFFC4B5FD)
    else -> Color(0xFF7DD3FC)
}

/**
 * Faixa de sons, alinhada com a linha do tempo: cada som é um bloco do começo até onde ele vai.
 * Tocar seleciona; no selecionado, arrastar o corpo muda o lugar, a alça da esquerda muda o
 * começo e a da direita até onde vai (nos sons que esticam).
 */
@Composable
fun SoundLane(
    sounds: List<SubSound>,
    selected: Int,
    view: TimelineView,
    onSelect: (Int) -> Unit,
    onChange: (Int, SubSound) -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 26.dp,
) {
    val list by rememberUpdatedState(sounds)
    val sel by rememberUpdatedState(selected)
    val haptics = LocalHapticFeedback.current
    val label = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) } }
    Canvas(
        modifier.fillMaxWidth().height(height).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val w = size.width.toFloat()
                val handle = 16.dp.toPx()
                val x0 = down.position.x
                val hit = list.indices.lastOrNull { k ->
                    val a = view.xOf(list[k].atMs, w); val b = view.xOf(list[k].endMs, w)
                    x0 >= a - 6f && x0 <= max(b, a + 24f) + 6f
                }
                val s = sel
                val mode = if (s in list.indices) {
                    val a = view.xOf(list[s].atMs, w); val b = view.xOf(list[s].endMs, w)
                    when {
                        abs(x0 - a) <= handle -> 1
                        list[s].kind.stretch && abs(x0 - b) <= handle -> 2
                        x0 in a..b -> 3
                        else -> 0
                    }
                } else 0
                val start = if (s in list.indices) list[s] else null
                var moved = false
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull() ?: break
                    if (!c.pressed) break
                    val dx = c.position.x - x0
                    if (!moved && abs(dx) > viewConfiguration.touchSlop && mode != 0) {
                        moved = true; haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    if (moved && start != null) {
                        val dms = (dx / w * view.visible()).toLong()
                        val next = when (mode) {
                            1 -> if (start.kind.stretch) {
                                // começo: o fim fica onde está
                                val newAt = (start.atMs + dms).coerceIn(0, start.endMs - 120)
                                start.copy(atMs = newAt, durMs = (start.endMs - newAt).toInt())
                            } else start.copy(atMs = (start.atMs + dms).coerceAtLeast(0))
                            2 -> start.copy(durMs = (start.lengthMs + dms).toInt().coerceIn(120, 8000))
                            else -> start.copy(atMs = (start.atMs + dms).coerceAtLeast(0))
                        }
                        onChange(s, next)
                        onSeek(if (mode == 2) next.endMs else next.atMs)
                        c.consume()
                    }
                }
                if (!moved) {
                    if (hit != null) { onSelect(hit); onSeek(list[hit].atMs) } else onSelect(-1)
                }
            }
        },
    ) {
        val w = size.width; val h = size.height
        drawRoundRect(Palette.Panel, Offset(0f, 0f), Size(w, h), CornerRadius(8.dp.toPx()))
        if (sounds.isEmpty()) {
            label.textSize = 10.5.dp.toPx(); label.color = Palette.TextFaint.toArgb()
            drawContext.canvas.nativeCanvas.drawText("Sons: nenhum colocado", 10.dp.toPx(), h / 2 + 4.dp.toPx(), label)
            return@Canvas
        }
        sounds.forEachIndexed { k, s ->
            val a = view.xOf(s.atMs, w); val b = max(view.xOf(s.endMs, w), a + 6.dp.toPx())
            if (b < 0f || a > w) return@forEachIndexed
            val on = k == selected
            val col = soundColor(s.kind)
            val top = 3.dp.toPx(); val bh = h - 6.dp.toPx()
            drawRoundRect(col.copy(alpha = if (on) 0.38f else 0.2f), Offset(a, top), Size(b - a, bh), CornerRadius(6.dp.toPx()))
            drawRoundRect(col.copy(alpha = if (on) 1f else 0.7f), Offset(a, top), Size(b - a, bh), CornerRadius(6.dp.toPx()), style = Stroke(if (on) 2.dp.toPx() else 1.dp.toPx()))
            label.textSize = 10.5.dp.toPx(); label.color = Palette.Text.toArgb()
            val tw = label.measureText(s.kind.label)
            if (b - a > tw + 12.dp.toPx()) drawContext.canvas.nativeCanvas.drawText(s.kind.label, a + 6.dp.toPx(), top + bh / 2 + 3.5.dp.toPx(), label)
            if (on) {
                val hw = 5.dp.toPx()
                drawRoundRect(col, Offset(a - hw / 2, top - 1f), Size(hw, bh + 2f), CornerRadius(2.dp.toPx()))
                if (s.kind.stretch) drawRoundRect(col, Offset(b - hw / 2, top - 1f), Size(hw, bh + 2f), CornerRadius(2.dp.toPx()))
            }
        }
    }
}
