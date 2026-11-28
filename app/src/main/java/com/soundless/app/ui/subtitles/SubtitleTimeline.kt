package com.soundless.app.ui.subtitles

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.editor.fmtTime
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlin.math.abs
import kotlin.math.max

/**
 * Linha do tempo das legendas: cada bloco é um retângulo. Arraste o bloco para mudar
 * quando ele aparece, as bordas para encurtar/alongar, o fundo para navegar. Toque
 * num bloco para selecioná-lo; toque no fundo para ir até aquele instante.
 */
@Composable
fun SubtitleTimeline(
    doc: SubtitleDoc,
    positionMs: Long,
    durationMs: Long,
    selected: Int?,
    peaks: FloatArray? = null,
    onSeek: (Long) -> Unit,
    onSelect: (Int) -> Unit,
    onRetime: (first: Int, last: Int, start: Long, end: Long) -> Unit,
) {
    val cues = remember(doc) { doc.cues() }
    // escala: ms por dp (padrão ≈ 6 s na largura de um celular)
    var msPerDp by remember { mutableFloatStateOf(18f) }
    var viewStart by remember { mutableLongStateOf(0L) }
    var userPanAt by remember { mutableLongStateOf(0L) }
    var activeCue by remember { mutableStateOf<Int?>(null) }
    val latestCues by rememberUpdatedState(cues)
    val latestDoc by rememberUpdatedState(doc)
    val haptics = LocalHapticFeedback.current
    val selCue = selected?.let { s -> cues.indexOfFirst { s in it.wordIdx } }?.takeIf { it >= 0 }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(fmtTime(positionMs), style = Type.Value.copy(color = Palette.Signal, fontSize = Type.Small.fontSize), modifier = Modifier.weight(1f))
            IconBtn(Ph.MagnifyingGlassMinus, "Afastar", { msPerDp = (msPerDp * 1.5f).coerceAtMost(120f) }, size = 34.dp)
            IconBtn(Ph.MagnifyingGlassPlus, "Aproximar", { msPerDp = (msPerDp / 1.5f).coerceAtLeast(3f) }, size = 34.dp)
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(RoundedCornerShape(10.dp))
                .pointerInput(Unit) {
                    val edge = 16.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val msPerPx = msPerDp / density
                        val t0 = viewStart + (down.position.x * msPerPx).toLong()
                        // o que está sob o dedo
                        var mode = 0 // 0 navegar, 1 mover, 2 borda esquerda, 3 borda direita
                        var hit: Int? = null
                        val d0 = latestDoc
                        for ((k, c) in latestCues.withIndex()) {
                            val s = d0.words[c.wordIdx.first()].startMs
                            val e = d0.words[c.wordIdx.last()].endMs
                            val x1 = (s - viewStart) / msPerPx
                            val x2 = (e - viewStart) / msPerPx
                            if (down.position.x in x1 - edge * 0.6f..x2 + edge * 0.6f && down.position.y > 18.dp.toPx()) {
                                hit = k
                                mode = when {
                                    x2 - x1 > edge * 2.5f && abs(down.position.x - x1) < edge -> 2
                                    x2 - x1 > edge * 2.5f && abs(down.position.x - x2) < edge -> 3
                                    else -> 1
                                }
                                break
                            }
                        }
                        val c = hit?.let { latestCues[it] }
                        val first = c?.wordIdx?.first()
                        val last = c?.wordIdx?.last()
                        val s0 = first?.let { d0.words[it].startMs } ?: 0L
                        val e0 = last?.let { d0.words[it].endMs } ?: 0L
                        val v0 = viewStart
                        var moved = 0f
                        var started = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            moved += ch.positionChange().x
                            if (!started && abs(moved) > viewConfiguration.touchSlop) {
                                started = true
                                if (mode != 0) { activeCue = hit; haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                            }
                            if (!started) continue
                            ch.consume()
                            val dms = (moved * msPerPx).toLong()
                            when (mode) {
                                0 -> { viewStart = (v0 - dms).coerceIn(0L, max(0L, durationMs - 1000)); userPanAt = System.currentTimeMillis() }
                                1 -> onRetime(first!!, last!!, s0 + dms, e0 + dms)
                                2 -> onRetime(first!!, last!!, (s0 + dms).coerceAtMost(e0 - 80), e0)
                                3 -> onRetime(first!!, last!!, s0, (e0 + dms).coerceAtLeast(s0 + 80))
                            }
                        }
                        activeCue = null
                        if (!started) {
                            if (first != null) { onSelect(first); onSeek(s0 + 10) } else onSeek(t0.coerceIn(0L, durationMs))
                        }
                    }
                },
        ) {
            val msPerPx = msPerDp / density
            val widthMs = (size.width * msPerPx).toLong()
            // acompanha o play, a menos que o usuário tenha navegado há pouco
            if (System.currentTimeMillis() - userPanAt > 2500 && activeCue == null &&
                (positionMs < viewStart || positionMs > viewStart + widthMs * 0.85f)
            ) {
                viewStart = (positionMs - widthMs / 4).coerceAtLeast(0L)
            }
            drawRect(Palette.Bg)
            // régua: um traço por segundo, número a cada 1/2/5/10 s conforme o zoom
            val ruler = 18.dp.toPx()
            val step = when { widthMs < 8_000 -> 1000L; widthMs < 20_000 -> 2000L; widthMs < 60_000 -> 5000L; else -> 10_000L }
            val tick = Palette.Line
            val label = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = Palette.TextFaint.toArgb(); textSize = 10.dp.toPx()
            }
            var t = (viewStart / 1000) * 1000
            while (t <= viewStart + widthMs) {
                val x = (t - viewStart) / msPerPx
                val major = t % step == 0L
                drawLine(tick, Offset(x, if (major) 4.dp.toPx() else 10.dp.toPx()), Offset(x, ruler), 1.dp.toPx())
                if (major) drawIntoCanvas { it.nativeCanvas.drawText(fmtTime(t), x + 3.dp.toPx(), 12.dp.toPx(), label) }
                t += 1000
            }
            // blocos
            val top = ruler + 6.dp.toPx()
            val h = size.height - top - 6.dp.toPx()
            val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 12.dp.toPx() }
            // onda do áudio atrás dos blocos: mostra onde a fala começa e termina
            if (peaks != null && peaks.size > 1 && durationMs > 0) {
                val bar = 2.dp.toPx()
                val mid = top + h / 2
                var x = 0f
                while (x < size.width) {
                    val a = viewStart + (x * msPerPx).toLong()
                    val b = viewStart + ((x + bar) * msPerPx).toLong()
                    if (a in 0 until durationMs) {
                        val i0 = (a * peaks.size / durationMs).toInt().coerceIn(0, peaks.size - 1)
                        val i1 = maxOf(i0 + 1, (b * peaks.size / durationMs).toInt()).coerceAtMost(peaks.size)
                        var m = 0f
                        for (k in i0 until i1) if (peaks[k] > m) m = peaks[k]
                        val amp = (m.coerceIn(0f, 1f) * h * 0.48f).coerceAtLeast(0.6f)
                        drawLine(Palette.TextFaint.copy(alpha = 0.55f), Offset(x + bar / 2, mid - amp), Offset(x + bar / 2, mid + amp), bar * 0.6f)
                    }
                    x += bar
                }
            }
            cues.forEachIndexed { k, c ->
                val s = doc.words[c.wordIdx.first()].startMs
                val e = doc.words[c.wordIdx.last()].endMs
                if (e < viewStart || s > viewStart + widthMs) return@forEachIndexed
                val x1 = (s - viewStart) / msPerPx
                val x2 = max(x1 + 6.dp.toPx(), (e - viewStart) / msPerPx)
                val on = k == selCue || k == activeCue
                val playing = positionMs in s until e
                // blocos translúcidos: a onda continua visível por trás
                drawRoundRect(
                    (if (on) Palette.SignalDeep else if (playing) Palette.Raised else Palette.Panel).copy(alpha = if (on) 0.75f else 0.6f),
                    Offset(x1, top), Size(x2 - x1, h), CornerRadius(7.dp.toPx()),
                )
                drawRoundRect(
                    if (on) Palette.Signal else Palette.Line, Offset(x1, top), Size(x2 - x1, h), CornerRadius(7.dp.toPx()),
                    style = Stroke(if (on) 1.5.dp.toPx() else 1.dp.toPx()),
                )
                if (on && x2 - x1 > 40.dp.toPx()) {
                    // alças das bordas
                    val hy = top + h / 2
                    drawLine(Palette.Signal, Offset(x1 + 5.dp.toPx(), hy - 9.dp.toPx()), Offset(x1 + 5.dp.toPx(), hy + 9.dp.toPx()), 3.dp.toPx())
                    drawLine(Palette.Signal, Offset(x2 - 5.dp.toPx(), hy - 9.dp.toPx()), Offset(x2 - 5.dp.toPx(), hy + 9.dp.toPx()), 3.dp.toPx())
                }
                val pad = if (on) 12.dp.toPx() else 6.dp.toPx()
                val avail = x2 - x1 - pad * 2
                if (avail > 14.dp.toPx()) {
                    val words = c.wordIdx.joinToString(" ") { doc.words[it].text.trim() }
                    val n = text.breakText(words, true, avail, null)
                    val shown = if (n < words.length) words.take((n - 1).coerceAtLeast(1)) + "…" else words
                    text.color = (if (on) Palette.Text else Palette.TextDim).toArgb()
                    drawIntoCanvas { it.nativeCanvas.drawText(shown, x1 + pad, top + h / 2 + 4.dp.toPx(), text) }
                }
            }
            // cursor de reprodução
            val px = (positionMs - viewStart) / msPerPx
            if (px in 0f..size.width) {
                drawLine(Palette.Signal, Offset(px, 0f), Offset(px, size.height), 2.dp.toPx())
                drawCircle(Palette.Signal, 4.dp.toPx(), Offset(px, 4.dp.toPx()))
            }
        }
        Text(
            "Arraste o bloco para mudar o tempo · bordas para encurtar ou alongar",
            style = Type.Small.copy(color = Palette.TextFaint), modifier = Modifier.padding(top = 6.dp),
        )
    }
}
