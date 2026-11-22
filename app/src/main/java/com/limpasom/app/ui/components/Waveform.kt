package com.limpasom.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.limpasom.app.ui.theme.Palette
import kotlin.math.max
import kotlin.math.sin

/**
 * Forma de onda com cabeça de leitura. Toque ou arraste para buscar.
 * A parte já tocada assume a cor do modo atual (âmbar = limpo, azul-aço = original).
 */
@Composable
fun Waveform(
    peaks: FloatArray?,
    progress: Float,
    playedColor: Color,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val seek by rememberUpdatedState(onSeek)
    val pulse = rememberInfiniteTransition(label = "loading")
    val phase by pulse.animateFloat(0f, 6.283f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "phase")

    Canvas(
        modifier
            .pointerInput(Unit) {
                detectTapGestures { seek((it.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    seek((change.position.x / size.width).coerceIn(0f, 1f))
                }
            },
    ) {
        val barW = 2.dp.toPx()
        val gap = 1.5.dp.toPx()
        val n = max(1, ((size.width + gap) / (barW + gap)).toInt())
        val mid = size.height / 2
        val playX = progress.coerceIn(0f, 1f) * size.width

        for (i in 0 until n) {
            val x = i * (barW + gap)
            val amp = if (peaks == null || peaks.isEmpty()) {
                0.08f + 0.06f * (1 + sin(phase + i * 0.35f)) / 2
            } else {
                // agrupa os picos que caem nesta barra
                val a = (i.toLong() * peaks.size / n).toInt()
                val b = max(a + 1, ((i + 1).toLong() * peaks.size / n).toInt()).coerceAtMost(peaks.size)
                var m = 0f
                for (k in a until b) if (peaks[k] > m) m = peaks[k]
                // curva levemente comprimida para trechos baixos aparecerem
                (0.04f + 0.96f * kotlin.math.sqrt(m))
            }
            val h = amp * size.height * 0.92f
            val color = when {
                peaks == null -> Palette.LineStrong
                x + barW <= playX -> playedColor
                else -> Palette.LineStrong
            }
            drawRoundRect(color, Offset(x, mid - h / 2), Size(barW, h), CornerRadius(barW / 2))
        }
        if (peaks != null) {
            drawLine(Palette.Text, Offset(playX, 0f), Offset(playX, size.height), 1.5.dp.toPx())
            drawCircle(Palette.Text, 3.5.dp.toPx(), Offset(playX, 0f))
        }
    }
}
