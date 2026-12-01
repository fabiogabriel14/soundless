package com.soundless.app.ui.subtitles

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.graphics.Color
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
import kotlin.math.min

/**
 * Linha do tempo das legendas.
 * - Arrastar para os lados: navega. Dois dedos: zoom. A barra de baixo mostra o vídeo inteiro.
 * - Toque num bloco: seleciona e vai até ele. O bloco SELECIONADO pode ser arrastado
 *   (muda o tempo) e as bordas dele encurtam/alongam.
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
    val dur = durationMs.coerceAtLeast(1000L)
    // escala em ms por pixel; largura da faixa em px (sabida depois do primeiro desenho)
    var msPerPx by remember { mutableFloatStateOf(0f) }
    var widthPx by remember { mutableFloatStateOf(1f) }
    var viewStart by remember { mutableLongStateOf(0L) }
    var userPanAt by remember { mutableLongStateOf(0L) }
    var lastPos by remember { mutableLongStateOf(-1L) }
    var activeCue by remember { mutableStateOf<Int?>(null) }
    val latestCues by rememberUpdatedState(cues)
    val latestDoc by rememberUpdatedState(doc)
    val selCue = selected?.let { s -> cues.indexOfFirst { s in it.wordIdx } }?.takeIf { it >= 0 }
    val latestSel by rememberUpdatedState(selCue)
    val haptics = LocalHapticFeedback.current

    fun fitAll() = dur.toFloat() / widthPx
    fun clampView() { viewStart = viewStart.coerceIn(0L, max(0L, dur - (widthPx * msPerPx).toLong())) }
    fun zoomAround(factor: Float, xPx: Float) {
        if (msPerPx <= 0f) return
        val at = viewStart + (xPx * msPerPx).toLong()
        msPerPx = (msPerPx / factor).coerceIn(1.5f, max(1.5f, fitAll()))
        viewStart = at - (xPx * msPerPx).toLong()
        clampView()
        userPanAt = System.currentTimeMillis()
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(fmtTime(positionMs, tenths = true), style = Type.Value.copy(color = Palette.Signal, fontSize = Type.Small.fontSize))
            Text(" / ${fmtTime(durationMs)}", style = Type.Small.copy(color = Palette.TextFaint), modifier = Modifier.weight(1f))
            Text(
                "Ver tudo", style = Type.Small.copy(color = Palette.Signal),
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { msPerPx = fitAll(); viewStart = 0; userPanAt = System.currentTimeMillis() }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
            IconBtn(Ph.MagnifyingGlassMinus, "Afastar", { zoomAround(1f / 1.6f, widthPx / 2) }, size = 34.dp)
            IconBtn(Ph.MagnifyingGlassPlus, "Aproximar", { zoomAround(1.6f, if (msPerPx > 0f) ((positionMs - viewStart) / msPerPx).coerceIn(0f, widthPx) else 0f) }, size = 34.dp)
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(104.dp)
                .clip(RoundedCornerShape(10.dp))
                .pointerInput(Unit) {
                    val edge = 18.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val mpp = msPerPx.coerceAtLeast(0.01f)
                        val ruler = 18.dp.toPx()
                        // bloco sob o dedo
                        var hit: Int? = null
                        var mode = 0 // 0 navegar, 1 mover, 2 borda esquerda, 3 borda direita
                        val d0 = latestDoc
                        if (down.position.y > ruler) for ((k, c) in latestCues.withIndex()) {
                            val x1 = (d0.words[c.wordIdx.first()].startMs - viewStart) / mpp
                            val x2 = (d0.words[c.wordIdx.last()].endMs - viewStart) / mpp
                            val sel = k == latestSel
                            val slack = if (sel) edge * 0.7f else 0f
                            if (down.position.x in x1 - slack..x2 + slack) {
                                hit = k
                                if (sel) mode = when {
                                    abs(down.position.x - x1) < edge && x2 - x1 > edge * 1.5f -> 2
                                    abs(down.position.x - x2) < edge && x2 - x1 > edge * 1.5f -> 3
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
                        var zoomed = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.count { it.pressed }
                            if (pressed == 0) break
                            if (pressed >= 2) {
                                // pinça: zoom em volta dos dedos
                                val z = ev.calculateZoom()
                                if (z != 1f) zoomAround(z, ev.calculateCentroid().x)
                                zoomed = true; started = true
                                ev.changes.forEach { it.consume() }
                                continue
                            }
                            if (zoomed) continue
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            moved += ch.positionChange().x
                            if (!started && abs(moved) > viewConfiguration.touchSlop) {
                                started = true
                                if (mode != 0) { activeCue = hit; haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                            }
                            if (!started) continue
                            ch.consume()
                            val dms = (moved * mpp).toLong()
                            when (mode) {
                                0 -> { viewStart = v0 - dms; clampView(); userPanAt = System.currentTimeMillis() }
                                1 -> onRetime(first!!, last!!, s0 + dms, e0 + dms)
                                2 -> onRetime(first!!, last!!, (s0 + dms).coerceAtMost(e0 - 80), e0)
                                3 -> onRetime(first!!, last!!, s0, (e0 + dms).coerceAtLeast(s0 + 80))
                            }
                        }
                        activeCue = null
                        if (!started) {
                            if (first != null) { onSelect(first); onSeek(s0 + 10) }
                            else onSeek((viewStart + (down.position.x * mpp).toLong()).coerceIn(0L, durationMs))
                        }
                    }
                },
        ) {
            widthPx = size.width
            if (msPerPx <= 0f) msPerPx = min(fitAll(), 6_000f / size.width) // começa mostrando ~6 s
            val mpp = msPerPx
            val widthMs = (size.width * mpp).toLong()
            // acompanha o vídeo só enquanto toca (e não logo depois de o usuário navegar)
            val moving = lastPos >= 0 && positionMs != lastPos
            lastPos = positionMs
            if (moving && activeCue == null && System.currentTimeMillis() - userPanAt > 2500 &&
                (positionMs < viewStart || positionMs > viewStart + widthMs * 0.85f)
            ) {
                viewStart = (positionMs - widthMs / 4).coerceIn(0L, max(0L, dur - widthMs))
            }
            drawRect(Palette.Bg)
            // régua
            val ruler = 18.dp.toPx()
            val label = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = Palette.TextFaint.toArgb(); textSize = 10.dp.toPx()
            }
            val step = listOf(500L, 1000L, 2000L, 5000L, 10_000L, 30_000L, 60_000L, 120_000L).firstOrNull { it / mpp > 64.dp.toPx() } ?: 300_000L
            val minor = step / 5
            var t = (viewStart / minor) * minor
            while (t <= viewStart + widthMs) {
                val x = (t - viewStart) / mpp
                val major = t % step == 0L
                drawLine(Palette.Line, Offset(x, if (major) 4.dp.toPx() else 12.dp.toPx()), Offset(x, ruler), 1.dp.toPx())
                if (major) drawIntoCanvas { it.nativeCanvas.drawText(fmtTime(t), x + 3.dp.toPx(), 12.dp.toPx(), label) }
                t += minor
            }
            val top = ruler + 4.dp.toPx()
            val h = size.height - top - 4.dp.toPx()
            // onda do áudio
            if (peaks != null && peaks.size > 1) {
                val bar = 2.dp.toPx()
                val mid = top + h / 2
                var x = 0f
                while (x < size.width) {
                    val a = viewStart + (x * mpp).toLong()
                    val b = viewStart + ((x + bar) * mpp).toLong()
                    if (a in 0 until durationMs) {
                        val i0 = (a * peaks.size / durationMs).toInt().coerceIn(0, peaks.size - 1)
                        val i1 = max(i0 + 1, (b * peaks.size / durationMs).toInt()).coerceAtMost(peaks.size)
                        var m = 0f
                        for (k in i0 until i1) if (peaks[k] > m) m = peaks[k]
                        val amp = (m.coerceIn(0f, 1f) * h * 0.48f).coerceAtLeast(0.6f)
                        drawLine(com.soundless.app.ui.components.WaveIdle, Offset(x + bar / 2, mid - amp), Offset(x + bar / 2, mid + amp), bar * 0.6f)
                    }
                    x += bar
                }
            }
            // blocos (translúcidos para a onda aparecer)
            val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 12.dp.toPx() }
            cues.forEachIndexed { k, c ->
                val s = doc.words[c.wordIdx.first()].startMs
                val e = doc.words[c.wordIdx.last()].endMs
                if (e < viewStart || s > viewStart + widthMs) return@forEachIndexed
                val x1 = (s - viewStart) / mpp
                val x2 = max(x1 + 4.dp.toPx(), (e - viewStart) / mpp)
                val on = k == selCue || k == activeCue
                val playing = positionMs in s until e
                val bx = Offset(x1 + 1, top + 6.dp.toPx())
                val bs = Size(x2 - x1 - 2, h - 12.dp.toPx())
                drawRoundRect(
                    // blocos sólidos: a palavra precisa ler bem por cima da onda
                    if (on) Color(0xEB3A2D14) else if (playing) Palette.RaisedSolid.copy(alpha = 0.94f) else Palette.PanelSolid.copy(alpha = 0.9f),
                    bx, bs, CornerRadius(7.dp.toPx()),
                )
                drawRoundRect(if (on) Palette.Signal else Palette.LineStrong, bx, bs, CornerRadius(7.dp.toPx()), style = Stroke(if (on) 2.dp.toPx() else 1.dp.toPx()))
                if (on && bs.width > 30.dp.toPx()) {
                    // alças nas bordas do bloco selecionado
                    val hy = top + h / 2
                    for (hx in listOf(x1 + 6.dp.toPx(), x2 - 6.dp.toPx())) {
                        drawLine(Palette.Signal, Offset(hx, hy - 12.dp.toPx()), Offset(hx, hy + 12.dp.toPx()), 4.dp.toPx())
                    }
                }
                val pad = if (on) 14.dp.toPx() else 6.dp.toPx()
                val avail = bs.width - pad * 2
                if (avail > 14.dp.toPx()) {
                    val words = c.wordIdx.joinToString(" ") { doc.words[it].text.trim() }
                    val n = text.breakText(words, true, avail, null)
                    val shown = if (n < words.length) words.take((n - 1).coerceAtLeast(1)) + "…" else words
                    text.color = (if (on) Palette.Text else Palette.TextDim).toArgb()
                    drawIntoCanvas { it.nativeCanvas.drawText(shown, x1 + pad, top + h / 2 + 4.dp.toPx(), text) }
                }
            }
            // cursor
            val px = (positionMs - viewStart) / mpp
            if (px in 0f..size.width) {
                drawLine(Palette.Signal, Offset(px, 0f), Offset(px, size.height), 2.dp.toPx())
                drawCircle(Palette.Signal, 4.dp.toPx(), Offset(px, 4.dp.toPx()))
            }
        }

        // visão geral: o vídeo inteiro, com a janela visível; arraste ou toque para ir a outro trecho
        Spacer(Modifier.height(6.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(24.dp)
                .clip(RoundedCornerShape(6.dp))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun go(x: Float) {
                            val center = (x / size.width * dur).toLong()
                            viewStart = center - (widthPx * msPerPx / 2).toLong()
                            clampView()
                            userPanAt = System.currentTimeMillis()
                        }
                        go(down.position.x)
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            ch.consume()
                            go(ch.position.x)
                        }
                    }
                },
        ) {
            drawRect(Palette.Bg)
            val sx = size.width / dur
            if (peaks != null && peaks.size > 1) {
                val bars = (size.width / 2.dp.toPx()).toInt().coerceAtLeast(1)
                for (i in 0 until bars) {
                    val i0 = i * peaks.size / bars
                    val i1 = max(i0 + 1, (i + 1) * peaks.size / bars)
                    var m = 0f
                    for (k in i0 until min(i1, peaks.size)) if (peaks[k] > m) m = peaks[k]
                    val x = i * size.width / bars
                    val a = m.coerceIn(0f, 1f) * size.height * 0.45f
                    drawLine(Palette.LineStrong, Offset(x, size.height / 2 - a), Offset(x, size.height / 2 + a), 1.dp.toPx())
                }
            }
            cues.forEach { c ->
                val s = doc.words[c.wordIdx.first()].startMs * sx
                val e = max(s + 1.5f, doc.words[c.wordIdx.last()].endMs * sx)
                drawRect(Palette.Signal.copy(alpha = 0.4f), Offset(s, size.height - 4.dp.toPx()), Size(e - s, 3.dp.toPx()))
            }
            if (msPerPx > 0f) {
                val wx = viewStart * sx
                val ww = max(6.dp.toPx(), widthPx * msPerPx * sx)
                drawRoundRect(Palette.Signal.copy(alpha = 0.18f), Offset(wx, 0f), Size(ww, size.height), CornerRadius(5.dp.toPx()))
                drawRoundRect(Palette.Signal, Offset(wx, 0f), Size(ww, size.height), CornerRadius(5.dp.toPx()), style = Stroke(1.5.dp.toPx()))
            }
            val px = positionMs * sx
            drawLine(Palette.Text, Offset(px, 0f), Offset(px, size.height), 1.5.dp.toPx())
        }
        Text(
            "Arraste para navegar · dois dedos para zoom · toque num bloco para ajustar o tempo dele",
            style = Type.Small.copy(color = Palette.TextFaint), modifier = Modifier.padding(top = 6.dp),
        )
    }
}
