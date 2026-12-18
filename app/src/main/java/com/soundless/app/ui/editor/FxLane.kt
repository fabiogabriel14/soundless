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
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlin.math.abs
import kotlin.math.max

/** Cor de cada tipo de efeito na faixa (o mesmo tipo, a mesma cor). */
fun fxColor(m: CamMove): Color = when (m) {
    CamMove.Zoom -> Color(0xFFE9E7B4)
    CamMove.SlowZoom -> Color(0xFFC9CBE8)
    CamMove.Flash -> Color(0xFFF1F1F1)
    CamMove.Shake -> Color(0xFFF2B8A0)
    CamMove.Whip -> Color(0xFFA8D8E8)
    CamMove.Glitch -> Color(0xFFB8F0C8)
}

/** Nome curto para caber no bloco. */
fun fxShort(f: CamFx): String = when (f.move) {
    CamMove.Zoom, CamMove.SlowZoom -> "${(f.scale * 100).toInt()}%"
    else -> f.move.label
}

/** Muda a duração do bloco (as rampas continuam cabendo). */
fun CamFx.withTotal(totalMs: Long): CamFx = copy(durMs = totalMs.coerceIn(120, 30_000).toInt())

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
        modifier.fillMaxWidth().height(34.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val w = size.width.toFloat()
                    val hgt = size.height.toFloat()
                    val handle = 14.dp.toPx()
                    val x0 = down.position.x
                    val y0 = down.position.y
                    // o que está debaixo do dedo
                    val hit = list.indices.lastOrNull { k ->
                        val a = view.xOf(list[k].atMs, w); val b = view.xOf(list[k].endMs, w)
                        x0 >= a - 6f && x0 <= max(b, a + 24f) + 6f
                    }
                    // arrasta o selecionado; se tocar direto noutro bloco, ele vira o alvo
                    val s = if (sel in list.indices && hit == sel || hit == null) sel else hit
                    val mode = if (s in list.indices) {
                        val f = list[s]
                        val a = view.xOf(f.atMs, w); val b = view.xOf(f.endMs, w)
                        val ri = view.xOf(f.atMs + f.inEff, w); val ro = view.xOf(f.endMs - f.outEff, w)
                        val upper = y0 < hgt * 0.55f
                        when {
                            // rampas (só no zoom): o ponto de cima de cada rampa
                            !f.move.impact && upper && f.move == CamMove.Zoom && abs(x0 - ri) <= handle && x0 > a + handle * 0.5f -> 4
                            !f.move.impact && upper && abs(x0 - ro) <= handle && x0 < b - handle * 0.5f -> 5
                            abs(x0 - a) <= handle -> 1
                            abs(x0 - b) <= handle -> 2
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
                            if (s != sel) onSelect(s)
                        }
                        if (moved && start != null) {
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
        if (fx.isEmpty()) {
            label.textSize = 10.5.dp.toPx(); label.color = Palette.TextFaint.toArgb()
            drawContext.canvas.nativeCanvas.drawText("Efeitos: nenhum. Adicione um Zoom abaixo", 10.dp.toPx(), h / 2 + 4.dp.toPx(), label)
            return@Canvas
        }
        val path = androidx.compose.ui.graphics.Path()
        fx.forEachIndexed { k, f ->
            val a = view.xOf(f.atMs, w); val b = max(view.xOf(f.endMs, w), a + 6.dp.toPx())
            if (b < 0f || a > w) return@forEachIndexed
            val on = k == selected
            val col = fxColor(f.move)
            val top = 4.dp.toPx(); val bot = h - 4.dp.toPx()
            // envelope: rampa de entrada, patamar e rampa de saída (o que o zoom faz no tempo)
            val ri = if (f.move == CamMove.SlowZoom) b else view.xOf(f.atMs + f.inEff, w).coerceIn(a, b)
            val ro = view.xOf(f.endMs - f.outEff, w).coerceIn(ri, b)
            path.reset()
            if (f.move.impact) {
                path.addRoundRect(androidx.compose.ui.geometry.RoundRect(a, top, b, bot, CornerRadius(5.dp.toPx())))
            } else {
                path.moveTo(a, bot)
                path.lineTo(ri, top)
                path.lineTo(ro, top)
                path.lineTo(b, bot)
                path.close()
            }
            drawRect(col.copy(alpha = if (on) 0.12f else 0.06f), Offset(a, top), Size(b - a, bot - top))
            drawPath(path, col.copy(alpha = if (on) 0.55f else 0.32f))
            drawPath(path, col.copy(alpha = if (on) 1f else 0.75f), style = Stroke(if (on) 2.dp.toPx() else 1.dp.toPx()))
            // nome, se couber
            label.textSize = 10.5.dp.toPx(); label.color = Palette.Text.toArgb()
            val name = fxShort(f)
            val tw = label.measureText(name)
            if (b - a > tw + 12.dp.toPx()) drawContext.canvas.nativeCanvas.drawText(name, (a + b) / 2 - tw / 2, bot - 3.dp.toPx(), label)
            if (on) {
                // pontas (começo e fim) e os pontos das rampas
                val hw = 5.dp.toPx()
                drawRoundRect(col, Offset(a - hw / 2, top - 1f), Size(hw, bot - top + 2f), CornerRadius(2.dp.toPx()))
                drawRoundRect(col, Offset(b - hw / 2, top - 1f), Size(hw, bot - top + 2f), CornerRadius(2.dp.toPx()))
                if (!f.move.impact) {
                    val r = 5.dp.toPx()
                    if (f.move == CamMove.Zoom) {
                        drawCircle(Palette.Bg, r + 1.5.dp.toPx(), Offset(ri, top))
                        drawCircle(col, r, Offset(ri, top))
                    }
                    drawCircle(Palette.Bg, r + 1.5.dp.toPx(), Offset(ro, top))
                    drawCircle(col, r, Offset(ro, top))
                }
            }
        }
    }
}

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

