package com.soundless.app.ui.editor

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soundless.app.core.CamFx
import com.soundless.app.core.CamMove
import com.soundless.app.core.Ease
import com.soundless.app.ui.components.AppDialog
import com.soundless.app.ui.components.TimelineView
import com.soundless.app.ui.components.timelinePinch
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlin.math.abs
import kotlin.math.max

/** Cor de cada tipo de efeito na faixa (o mesmo tipo, a mesma cor). */
fun fxColor(m: CamMove): Color = when (m) {
    CamMove.Zoom -> Color(0xFFE9E7B4)
    CamMove.SlowZoom -> Color(0xFFC9CBE8)
    CamMove.ZoomOut -> Color(0xFFA8D8E8)
    CamMove.Flash -> Color(0xFFF1F1F1)
    CamMove.Shake -> Color(0xFFF2B8A0)
    CamMove.Whip -> Color(0xFFA8D8E8)
    CamMove.Glitch -> Color(0xFFB8F0C8)
}

/** Nome curto para caber no bloco. */
fun fxShort(f: CamFx): String = when (f.move) {
    CamMove.Zoom -> "${((if (f.steps.isNotEmpty()) f.steps.maxOf { it.scale } else f.scale) * 100).toInt()}%"
    CamMove.SlowZoom -> "${(f.scale * 100).toInt()}%"
    CamMove.ZoomOut -> "↘ ${(f.scale * 100).toInt()}%"
    else -> f.move.label
}

/** Muda a duração do bloco (as rampas continuam cabendo). */
fun CamFx.withTotal(totalMs: Long): CamFx {
    val d = totalMs.coerceIn(120, 30_000).toInt()
    if (steps.isEmpty()) return copy(durMs = d)
    // com etapas: todas esticam ou encolhem juntas (o desenho do movimento continua o mesmo)
    val k = d.toFloat() / steps.sumOf { it.durMs }.coerceAtLeast(1)
    return withSteps(steps.map { it.copy(durMs = (it.durMs * k).toInt()) })
}

/**
 * Faixa de efeitos, logo abaixo da linha do tempo e alinhada com ela: cada efeito é um bloco
 * com nome. Tocar seleciona; no selecionado, as alças mudam o começo e o fim, e arrastar o
 * corpo muda o lugar.
 */
@Composable
fun FxLane(
    fx: List<CamFx>,
    selected: Int,
    view: TimelineView,
    onSelect: (Int) -> Unit,
    onChange: (Int, CamFx) -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val list by rememberUpdatedState(fx)
    val sel by rememberUpdatedState(selected)
    val haptics = LocalHapticFeedback.current
    val label = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    }
    Canvas(
        modifier.fillMaxWidth().height(46.dp)
            .timelinePinch(view)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val w = size.width.toFloat()
                    val hgt = size.height.toFloat()
                    val edge = 20.dp.toPx()   // alcance das pontas
                    val knob = 24.dp.toPx()   // alcance das bolinhas de entrada e saída
                    val x0 = down.position.x
                    val y0 = down.position.y
                    val hit = list.indices.lastOrNull { k ->
                        val a = view.xOf(list[k].atMs, w); val b = view.xOf(list[k].endMs, w)
                        x0 >= a - 4f && x0 <= max(b, a + 24f) + 4f
                    }
                    // no selecionado: pontas, bolinhas e corpo; fora dele, arrastar rola a faixa
                    val s = sel
                    val mode = if (s in list.indices) {
                        val f = list[s]
                        val a = view.xOf(f.atMs, w); val b = view.xOf(f.endMs, w)
                        val ri = view.xOf(f.atMs + f.inEff, w); val ro = view.xOf(f.endMs - f.outEff, w)
                        val ky = knobY(hgt, density)
                        fun nearKnob(kx: Float) = abs(x0 - kx) <= knob && abs(y0 - ky) <= knob
                        when {
                            f.move == CamMove.Zoom && nearKnob(ri) && (abs(x0 - ri) < abs(x0 - ro) || !nearKnob(ro)) -> 4
                            !f.move.impact && nearKnob(ro) -> 5
                            abs(x0 - a) <= edge && x0 <= (a + b) / 2 -> 1
                            abs(x0 - b) <= edge -> 2
                            x0 in a..b -> 3
                            else -> 0
                        }
                    } else 0
                    val start = if (s in list.indices) list[s] else null
                    var moved = false
                    var multi = false
                    var lastX = x0
                    while (true) {
                        val ev = awaitPointerEvent()
                        if (ev.changes.count { it.pressed } >= 2) { multi = true; continue }
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        if (multi) continue
                        val dx = c.position.x - x0
                        if (!moved && abs(dx) > viewConfiguration.touchSlop) {
                            moved = true
                            if (mode != 0) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        if (!moved) continue
                        c.consume()
                        if (mode == 0 || start == null) {
                            view.panPx(c.position.x - lastX, w)
                            lastX = c.position.x
                            continue
                        }
                        val dms = (dx / w * view.visible()).toLong()
                        val next = when (mode) {
                            1 -> { // começo: o fim fica onde está
                                val newAt = (start.atMs + dms).coerceIn(0, start.endMs - 120)
                                start.copy(atMs = newAt).withTotal(start.endMs - newAt)
                            }
                            2 -> start.withTotal(start.endMs - start.atMs + dms)
                            4 -> start.copy(inMs = (start.inEff + dms).toInt().coerceIn(0, start.durMs - start.outEff).let { if (it < 25) 0 else it })
                            5 -> start.copy(outMs = (start.outEff - dms).toInt().coerceIn(0, start.durMs - start.inEff).let { if (it < 25) 0 else it })
                            else -> start.copy(atMs = (start.atMs + dms).coerceAtLeast(0))
                        }
                        onChange(s, next)
                        onSeek(when (mode) { 2 -> next.endMs; 4 -> next.atMs + next.inEff; 5 -> next.endMs - next.outEff; else -> next.atMs })
                    }
                    if (!moved && !multi) {
                        if (hit != null) { onSelect(hit); onSeek(list[hit].atMs) } else onSelect(-1)
                    }
                }
            },
    ) {
        val w = size.width; val h = size.height
        drawRoundRect(Palette.Panel, Offset(0f, 0f), Size(w, h), CornerRadius(8.dp.toPx()))
        if (fx.isEmpty()) {
            label.textSize = 11.dp.toPx(); label.color = Palette.TextFaint.toArgb()
            drawContext.canvas.nativeCanvas.drawText("Efeitos de câmera aparecem aqui", 10.dp.toPx(), h / 2 + 4.dp.toPx(), label)
            return@Canvas
        }
        val path = androidx.compose.ui.graphics.Path()
        val top = 5.dp.toPx(); val bot = h - 5.dp.toPx()
        val ky = knobY(h, density)
        fx.forEachIndexed { k, f ->
            val a = view.xOf(f.atMs, w); val b = max(view.xOf(f.endMs, w), a + 6.dp.toPx())
            if (b < 0f || a > w) return@forEachIndexed
            val on = k == selected
            val col = fxColor(f.move)
            // envelope: rampa de entrada, patamar e rampa de saída (o que o zoom faz no tempo)
            val ri = if (f.move == CamMove.SlowZoom) b else view.xOf(f.atMs + f.inEff, w).coerceIn(a, b)
            val ro = view.xOf(f.endMs - f.outEff, w).coerceIn(ri, b)
            path.reset()
            if (f.move.impact) {
                path.addRoundRect(androidx.compose.ui.geometry.RoundRect(a, top, b, bot, CornerRadius(5.dp.toPx())))
            } else {
                path.moveTo(a, bot); path.lineTo(ri, top); path.lineTo(ro, top); path.lineTo(b, bot); path.close()
            }
            drawRoundRect(col.copy(alpha = if (on) 0.14f else 0.07f), Offset(a, top), Size(b - a, bot - top), CornerRadius(5.dp.toPx()))
            drawPath(path, col.copy(alpha = if (on) 0.5f else 0.3f))
            drawPath(path, col.copy(alpha = if (on) 1f else 0.7f), style = Stroke(if (on) 2.dp.toPx() else 1.dp.toPx()))
            label.textSize = 11.dp.toPx(); label.color = Palette.Text.toArgb()
            val name = fxShort(f)
            val tw = label.measureText(name)
            if (b - a > tw + 12.dp.toPx()) drawContext.canvas.nativeCanvas.drawText(name, (a + b) / 2 - tw / 2, bot - 4.dp.toPx(), label)
            if (on) {
                // pontas: pegadores grossos, com riscos
                val hw = 9.dp.toPx()
                for ((hx, left) in listOf(a to true, b to false)) {
                    val gx = if (left) hx - hw / 2 else hx - hw / 2
                    drawRoundRect(col, Offset(gx, top - 2f), Size(hw, bot - top + 4f), CornerRadius(3.dp.toPx()))
                    drawLine(Palette.Bg, Offset(hx, h / 2 - 6.dp.toPx()), Offset(hx, h / 2 + 6.dp.toPx()), 1.5.dp.toPx())
                }
                // bolinhas grandes: fim da entrada e começo da saída
                if (!f.move.impact) {
                    val r = 8.dp.toPx()
                    val knobs = if (f.move == CamMove.Zoom) listOf(ri, ro) else listOf(ro)
                    for (kx in knobs) {
                        drawCircle(Palette.Bg, r + 2.dp.toPx(), Offset(kx, ky))
                        drawCircle(col, r, Offset(kx, ky))
                    }
                }
            }
        }
    }
}

/** Altura das bolinhas de entrada e saída: no alto do bloco, dentro da faixa (fáceis de pegar). */
private fun knobY(h: Float, density: Float) = 5f * density + 9f * density

/** Nome e duração do efeito que está passando, por cima do vídeo. */
@Composable
fun FxNowPill(fx: List<CamFx>, positionMs: Long) {
    val f = fx.lastOrNull { positionMs >= it.atMs && positionMs < it.endMs } ?: return
    Box(Modifier.fillMaxSize().padding(bottom = 10.dp), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.6f))
                .border(1.dp, fxColor(f.move).copy(alpha = 0.8f), RoundedCornerShape(50))
                .padding(horizontal = 9.dp, vertical = 3.dp),
        ) {
            Text("${f.move.label}${if (f.move.impact) "" else " " + fxShort(f)} · ${String.format(java.util.Locale.US, "%.1f s", (f.endMs - f.atMs) / 1000f).replace('.', ',')}",
                style = Type.Small.copy(color = Color.White, fontSize = 11.sp), maxLines = 1, softWrap = false)
        }
    }
}


/** Efeito depois de arrastar [part] (ClipPart) por [dms] a partir de [start]. */
fun fxDragged(start: CamFx, part0: Int, dms: Long): CamFx = when (if (start.move == CamMove.SlowZoom && part0 == 4) 5 else part0) {
    1 -> { // começo: o fim fica onde está
        val newAt = (start.atMs + dms).coerceIn(0, start.endMs - 120)
        start.copy(atMs = newAt).withTotal(start.endMs - newAt)
    }
    2 -> start.withTotal(start.endMs - start.atMs + dms)
    4 -> start.copy(inMs = (start.inEff + dms).toInt().coerceIn(0, start.durMs - start.outEff).let { if (it < 25) 0 else it })
    5 -> start.copy(outMs = (start.outEff - dms).toInt().coerceIn(0, start.durMs - start.inEff).let { if (it < 25) 0 else it })
    else -> start.copy(atMs = (start.atMs + dms).coerceAtLeast(0))
}
