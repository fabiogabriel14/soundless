package com.soundless.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.soundless.app.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Linha do tempo de edição:
 * - forma de onda (a parte tocada assume a cor do modo de escuta)
 * - alças de início/fim do corte (arraste), área fora do corte escurecida
 * - trechos que o corte de silêncios vai remover, hachurados
 * - toque/arraste no meio para buscar
 */
@Composable
fun Timeline(
    peaks: FloatArray?,
    durationMs: Long,
    positionMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    playedColor: Color,
    onSeek: (Long) -> Unit,
    onTrim: (Long, Long) -> Unit,
    modifier: Modifier = Modifier,
    removed: List<LongRange> = emptyList(),
) {
    val seek by rememberUpdatedState(onSeek)
    val trim by rememberUpdatedState(onTrim)
    val tStart by rememberUpdatedState(trimStartMs)
    val tEnd by rememberUpdatedState(trimEndMs)
    val dur by rememberUpdatedState(durationMs.coerceAtLeast(1))
    val haptics = LocalHapticFeedback.current
    val dragging = remember { mutableIntStateOf(0) } // 0 nada, 1 início, 2 fim, 3 busca
    val pulse = rememberInfiniteTransition(label = "loading")
    val phase by pulse.animateFloat(0f, 6.283f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "phase")

    Canvas(
        modifier
            .pointerInput(Unit) {
                detectTapGestures { seek((it.x / size.width * dur).toLong()) }
            }
            .pointerInput(Unit) {
                val grab = 28.dp.toPx()
                detectDragGestures(
                    onDragStart = { o ->
                        val xs = tStart.toFloat() / dur * size.width
                        val xe = tEnd.toFloat() / dur * size.width
                        dragging.intValue = when {
                            abs(o.x - xs) < grab && abs(o.x - xs) <= abs(o.x - xe) -> 1
                            abs(o.x - xe) < grab -> 2
                            else -> 3
                        }
                        if (dragging.intValue != 3) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragEnd = { dragging.intValue = 0 },
                    onDragCancel = { dragging.intValue = 0 },
                ) { change, _ ->
                    change.consume()
                    val ms = (change.position.x / size.width * dur).toLong().coerceIn(0, dur)
                    when (dragging.intValue) {
                        1 -> { trim(ms, tEnd); seek(ms) }
                        2 -> { trim(tStart, ms); seek(ms) }
                        else -> seek(ms)
                    }
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val barW = 2.dp.toPx()
        val gap = 1.5.dp.toPx()
        val n = max(1, ((w + gap) / (barW + gap)).toInt())
        val mid = h / 2
        fun x(ms: Long) = ms.toFloat() / dur * w
        val playX = x(positionMs)
        val xs = x(trimStartMs)
        val xe = x(trimEndMs)

        for (i in 0 until n) {
            val bx = i * (barW + gap)
            val amp = if (peaks == null || peaks.size < 2) {
                0.08f + 0.06f * (1 + sin(phase + i * 0.35f)) / 2
            } else {
                val a = (i.toLong() * peaks.size / n).toInt()
                val b = max(a + 1, ((i + 1).toLong() * peaks.size / n).toInt()).coerceAtMost(peaks.size)
                var m = 0f
                for (k in a until b) if (peaks[k] > m) m = peaks[k]
                0.04f + 0.96f * sqrt(m)
            }
            val bh = amp * h * 0.86f
            val inside = bx + barW >= xs && bx <= xe
            val color = when {
                peaks == null -> Palette.LineStrong
                !inside -> Palette.Line
                bx + barW <= playX -> playedColor
                else -> Palette.LineStrong
            }
            drawRoundRect(color, Offset(bx, mid - bh / 2), Size(barW, bh), CornerRadius(barW / 2))
        }

        // trechos que o corte de silêncios remove
        removed.forEach { r ->
            val a = x(r.first); val b = x(r.last)
            if (b - a > 1f) {
                drawRect(Palette.Danger.copy(alpha = 0.10f), Offset(a, 0f), Size(b - a, h))
                drawLine(Palette.Danger.copy(alpha = 0.5f), Offset(a, h - 2.dp.toPx()), Offset(b, h - 2.dp.toPx()), 2.dp.toPx())
            }
        }

        // fora do corte: véu
        if (xs > 0f) drawRect(Palette.Bg.copy(alpha = 0.55f), Offset.Zero, Size(xs, h))
        if (xe < w) drawRect(Palette.Bg.copy(alpha = 0.55f), Offset(xe, 0f), Size(w - xe, h))

        // moldura e alças do corte
        val trimmed = trimStartMs > 0 || trimEndMs < dur
        if (trimmed) {
            drawRoundRect(Palette.Signal.copy(alpha = 0.7f), Offset(xs, 0.5f), Size(xe - xs, h - 1f), CornerRadius(6.dp.toPx()), style = Stroke(1.5.dp.toPx()))
        }
        val handleW = 7.dp.toPx()
        listOf(xs to 1, xe to 2).forEach { (hx, id) ->
            val active = dragging.intValue == id
            val col = if (trimmed || active) Palette.Signal else Palette.TextFaint
            val left = if (id == 1) hx else hx - handleW
            drawRoundRect(col, Offset(left, 0f), Size(handleW, h), CornerRadius(3.dp.toPx()))
            drawLine(Palette.Bg, Offset(left + handleW / 2, h * 0.38f), Offset(left + handleW / 2, h * 0.62f), 1.5.dp.toPx())
        }

        if (peaks != null) {
            drawLine(Palette.Text, Offset(playX, 0f), Offset(playX, h), 1.5.dp.toPx())
            drawCircle(Palette.Text, 3.5.dp.toPx(), Offset(playX, 2.dp.toPx()))
        }
    }
}
