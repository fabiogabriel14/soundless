package com.soundless.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fader horizontal de precisão.
 * - arraste relativo (não pula para onde o dedo tocou): ajuste fino em tela pequena
 * - toque duplo volta ao padrão
 * - [bipolar]: preenche a partir do centro (EQ, ganho)
 */
@Composable
fun ParamFader(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    default: Float,
    format: (Float) -> String,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    bipolar: Boolean = false,
    step: Float = 0f,
    hint: String? = null,
    enabled: Boolean = true,
    accent: Color = Palette.Signal,
) {
    val haptics = LocalHapticFeedback.current
    val latest by rememberUpdatedState(value)
    val span = range.endInclusive - range.start
    fun norm(v: Float) = ((v - range.start) / span).coerceIn(0f, 1f)
    val shown by animateFloatAsState(norm(value), spring(stiffness = 2200f), label = "fader")
    val dragging = remember { mutableStateOf(false) }
    val alpha = if (enabled) 1f else 0.38f
    val modified = abs(value - default) > span * 0.002f

    Column(modifier.padding(vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Type.Label.copy(color = Type.Label.color.copy(alpha = alpha)), modifier = Modifier.weight(1f))
            if (modified && enabled) {
                Box(Modifier.padding(end = 8.dp).size(4.dp).clip(RoundedCornerShape(2.dp)).background(accent.copy(alpha = 0.8f)))
            }
            Text(
                format(value),
                style = Type.Value.copy(color = (if (dragging.value) accent else Palette.Text).copy(alpha = alpha)),
                textAlign = TextAlign.End,
            )
        }
        Spacer(Modifier.height(10.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(26.dp)
                .pointerInput(enabled, range, default) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(onDoubleTap = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onChange(default)
                    })
                }
                .pointerInput(enabled, range, step) {
                    if (!enabled) return@pointerInput
                    var acc = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { acc = latest; dragging.value = true },
                        onDragEnd = { dragging.value = false },
                        onDragCancel = { dragging.value = false },
                    ) { change, dx ->
                        change.consume()
                        val before = acc
                        acc = (acc + dx / size.width * span).coerceIn(range.start, range.endInclusive)
                        var out = acc
                        if (step > 0f) out = (out / step).roundToInt() * step
                        // "trava" suave no padrão, com toque háptico
                        if (abs(out - default) < span * 0.015f) {
                            if (abs(before - default) >= span * 0.015f) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            out = default
                        }
                        onChange(out.coerceIn(range.start, range.endInclusive))
                    }
                },
        ) {
            val cy = size.height / 2
            val trackH = 3.dp.toPx()
            val r = CornerRadius(trackH / 2)
            // escala
            val ticks = 24
            for (i in 0..ticks) {
                val x = size.width * i / ticks
                val major = i % 6 == 0
                drawLine(
                    color = Palette.LineStrong.copy(alpha = alpha * if (major) 1f else 0.55f),
                    start = Offset(x, cy + 7.dp.toPx()),
                    end = Offset(x, cy + (if (major) 11 else 9).dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            drawRoundRect(Palette.Line.copy(alpha = alpha), Offset(0f, cy - trackH / 2), Size(size.width, trackH), r)
            val origin = if (bipolar) norm(default) else 0f
            val a = minOf(origin, shown) * size.width
            val b = maxOf(origin, shown) * size.width
            drawRoundRect(accent.copy(alpha = alpha), Offset(a, cy - trackH / 2), Size(b - a, trackH), r)
            if (bipolar) {
                drawLine(Palette.TextFaint, Offset(origin * size.width, cy - 6.dp.toPx()), Offset(origin * size.width, cy + 6.dp.toPx()), 1.dp.toPx())
            }
            // cursor: barra vertical, mais larga durante o arraste
            val x = shown * size.width
            val w = (if (dragging.value) 6 else 4).dp.toPx()
            val h = 20.dp.toPx()
            drawRoundRect(Palette.Bg, Offset(x - w / 2 - 2.dp.toPx(), cy - h / 2 - 1.dp.toPx()), Size(w + 4.dp.toPx(), h + 2.dp.toPx()), CornerRadius(3.dp.toPx()))
            drawRoundRect(Palette.Text.copy(alpha = alpha), Offset(x - w / 2, cy - h / 2), Size(w, h), CornerRadius(2.dp.toPx()))
        }
        if (hint != null) {
            Text(hint, style = Type.Small, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
fun <T> Segmented(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.Bg)
            .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { opt ->
            val on = opt == selected
            val bg by animateColorAsState(if (on) Palette.Raised else Color.Transparent, label = "seg")
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(bg)
                    .then(if (on) Modifier.border(1.dp, Palette.LineStrong, RoundedCornerShape(7.dp)) else Modifier)
                    .clickable { onSelect(opt) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label(opt), style = Type.Label.copy(color = if (on) Palette.Text else Palette.TextDim), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Clip)
            }
        }
    }
}

/** Painel recolhível com rótulo de seção estilo equipamento. */
@Composable
fun Section(
    title: String,
    icon: ImageVector,
    summary: String,
    modifier: Modifier = Modifier,
    initiallyOpen: Boolean = false,
    content: @Composable () -> Unit,
) {
    var open by rememberSaveable(title) { mutableStateOf(initiallyOpen) }
    val rot by animateFloatAsState(if (open) 180f else 0f, label = "caret")
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, RoundedCornerShape(14.dp)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(remember { MutableInteractionSource() }, indication = null) { open = !open }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = Palette.TextDim, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title.uppercase(), style = Type.Overline.copy(color = Palette.TextDim))
                Text(summary, style = Type.Small, maxLines = 1)
            }
            Icon(Ph.CaretDown, null, tint = Palette.TextFaint, modifier = Modifier.size(16.dp).rotate(rot))
        }
        AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
                Spacer(Modifier.height(6.dp))
                content()
            }
        }
    }
}

@Composable
fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit, hint: String? = null) {
    val knob by animateFloatAsState(if (checked) 1f else 0f, label = "toggle")
    val track by animateColorAsState(if (checked) Palette.SignalDeep else Palette.Bg, label = "track")
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(remember { MutableInteractionSource() }, indication = null) { onChange(!checked) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.Label)
            if (hint != null) Text(hint, style = Type.Small)
        }
        Box(
            Modifier
                .size(width = 40.dp, height = 22.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(track)
                .border(1.dp, if (checked) Palette.Signal.copy(alpha = 0.5f) else Palette.LineStrong, RoundedCornerShape(11.dp)),
        ) {
            Box(
                Modifier
                    .padding(3.dp)
                    .padding(start = (18 * knob).dp)
                    .size(16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (checked) Palette.Signal else Palette.TextFaint),
            )
        }
    }
}

/** Medidor horizontal segmentado (estilo LED), 0..1. */
@Composable
fun SegmentMeter(level: Float, color: Color, modifier: Modifier = Modifier, segments: Int = 28) {
    Canvas(modifier.height(6.dp)) {
        val gap = 2.dp.toPx()
        val w = (size.width - gap * (segments - 1)) / segments
        val lit = (level.coerceIn(0f, 1f) * segments).roundToInt()
        for (i in 0 until segments) {
            drawRoundRect(
                color = if (i < lit) color else Palette.Line,
                topLeft = Offset(i * (w + gap), 0f),
                size = Size(w, size.height),
                cornerRadius = CornerRadius(1.dp.toPx()),
            )
        }
    }
}
