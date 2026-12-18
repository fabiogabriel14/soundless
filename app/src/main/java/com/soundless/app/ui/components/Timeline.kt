package com.soundless.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.soundless.app.core.CutMark
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Linha do tempo de edição:
 * - forma de onda (a parte tocada assume a cor do modo de escuta)
 * - alças de início/fim do corte (arraste), área fora do corte escurecida
 * - cortes automáticos em vermelho; toque num corte para MANTER aquele trecho
 *   (fica tracejado) e toque de novo para voltar a cortar
 * - zoom com dois dedos ou pelos botões; com zoom, arrastar rola a linha do tempo
 */
/** Cor da onda ainda não tocada (igual em todas as linhas do tempo). */
val WaveIdle = Color(0x70F0EEE8)

private val YellowFx = Color(0xFFFFD43B)
private val MusicGreen = Color(0xFF34D399)

/** Zoom e início da janela visível da linha do tempo (compartilhado com a faixa de efeitos). */
class TimelineView {
    var zoom by mutableFloatStateOf(1f)
    var viewStart by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(1L)
    fun visible() = (durationMs / zoom).toLong().coerceAtLeast(1)
    fun xOf(ms: Long, width: Float) = (ms - viewStart).toFloat() / visible() * width
    fun msAt(x: Float, width: Float) = viewStart + (x / width * visible()).toLong()
    /** Zoom máximo: cerca de 1 s na tela inteira (dá para acertar o quadro). */
    val maxZoom get() = (durationMs / 1000f).coerceIn(1f, 200f)
    fun clamp() { viewStart = viewStart.coerceIn(0, (durationMs - visible()).coerceAtLeast(0)) }
    /** Zoom em volta de um ponto da tela ([frac] = 0 na esquerda, 1 na direita). */
    fun zoomAt(factor: Float, frac: Float) {
        val at = viewStart + (visible() * frac).toLong()
        zoom = (zoom * factor).coerceIn(1f, maxZoom)
        viewStart = at - (visible() * frac).toLong()
        clamp()
    }
    fun panPx(dx: Float, width: Float) { viewStart -= (dx / width * visible()).toLong(); clamp() }
    /** Mostra cerca de [ms] na tela, centrado em [centerMs]. */
    fun show(ms: Long, centerMs: Long) {
        zoom = (durationMs.toFloat() / ms.coerceAtLeast(1)).coerceIn(1f, maxZoom)
        viewStart = centerMs - visible() / 2
        clamp()
    }
}

/** Pinça (dois dedos) em qualquer faixa: zoom da linha do tempo inteira, em volta dos dedos. */
fun Modifier.timelinePinch(view: TimelineView): Modifier = pointerInput(view) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } >= 2) {
                val z = event.calculateZoom()
                val c = event.calculateCentroid(useCurrent = true)
                if (z != 1f && c != Offset.Unspecified) view.zoomAt(z, (c.x / size.width).coerceIn(0f, 1f))
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

/** Música na linha do tempo: entra em [start], fica cheia de [fullFrom] a [fullTo], sai em [end]. */
data class MusicSpan(val start: Long, val fullFrom: Long, val fullTo: Long, val end: Long)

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
    cuts: List<CutMark> = emptyList(),
    onToggleCut: ((CutMark) -> Unit)? = null,
    playing: Boolean = false,
    /** Mostra os botões de zoom (embaixo, fora das alças de corte). A pinça funciona sempre. */
    showZoomButtons: Boolean = false,
    /** Efeitos de câmera (início..fim); o selecionado fica destacado. */
    fxMarks: List<LongRange> = emptyList(),
    fxSelected: Int = -1,
    /** Toque perto do losango de um efeito: abre o ajuste dele. */
    onFxTap: ((Int) -> Unit)? = null,
    /** Faixa da música (tempo do arquivo), com o fim da entrada suave e o começo da saída suave. */
    music: MusicSpan? = null,
    /** Toque numa alça de corte (true = início): abre o ajuste fino. */
    onHandleTap: ((Boolean) -> Unit)? = null,
    /** Janela visível compartilhada (zoom e início), para faixas desenhadas fora daqui ficarem alinhadas. */
    view: TimelineView? = null,
    /** Palavras faladas (início, fim, texto): no lugar da onda, um cartão por palavra. */
    words: List<Triple<Long, Long, String>>? = null,
) {
    val wordLabel = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD) } }
    val handleTap by rememberUpdatedState(onHandleTap)
    val trimNow by rememberUpdatedState(trimStartMs to trimEndMs)
    val fxNow by rememberUpdatedState(fxMarks)
    val fxTap by rememberUpdatedState(onFxTap)
    val seek by rememberUpdatedState(onSeek)
    val trim by rememberUpdatedState(onTrim)
    val tStart by rememberUpdatedState(trimStartMs)
    val tEnd by rememberUpdatedState(trimEndMs)
    val dur by rememberUpdatedState(durationMs.coerceAtLeast(1))
    val marks by rememberUpdatedState(cuts)
    val toggle by rememberUpdatedState(onToggleCut)
    val haptics = LocalHapticFeedback.current
    val dragging = remember { mutableIntStateOf(0) } // 0 nada, 1 início, 2 fim, 3 busca, 4 rolar
    val pulse = rememberInfiniteTransition(label = "loading")
    val phase by pulse.animateFloat(0f, 6.283f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "phase")

    // janela visível: [viewStart, viewStart + dur/zoom]
    val tv = view ?: remember(durationMs) { TimelineView() }
    var zoom by tv::zoom
    var viewStart by tv::viewStart
    tv.durationMs = durationMs.coerceAtLeast(1)
    fun visible() = (dur / zoom).toLong().coerceAtLeast(1)
    fun clampView(v: Long) = v.coerceIn(0, (dur - visible()).coerceAtLeast(0))
    fun setZoom(z: Float, anchorMs: Long, anchorFrac: Float) {
        zoom = z.coerceIn(1f, tv.maxZoom)
        viewStart = clampView(anchorMs - (visible() * anchorFrac).toLong())
    }

    // a linha do tempo acompanha o cursor enquanto toca
    LaunchedEffect(positionMs, zoom, playing) {
        if (zoom > 1.01f && dragging.intValue == 0) {
            val vis = visible()
            if (positionMs < viewStart || positionMs > viewStart + vis) {
                viewStart = clampView(if (playing) positionMs - vis / 10 else positionMs - vis / 2)
            }
        }
    }

    // zoom fica POR CIMA da onda (canto superior direito): a altura da área não muda entre as abas
    Box(Modifier.fillMaxWidth()) {
        Canvas(
            modifier
                // pinça (dois dedos): zoom em volta do ponto entre os dedos
                .timelinePinch(tv)
                .pointerInput(Unit) {
                    detectTapGestures { o ->
                        val vis = visible()
                        fun msAt(x: Float) = viewStart + (x / size.width * vis).toLong()
                        // toque numa alça de corte: ajuste fino
                        handleTap?.let { ht ->
                            val tolH = 18.dp.toPx() / size.width * vis
                            val (ts, te) = trimNow
                            val at = msAt(o.x)
                            if (kotlin.math.abs(at - ts) <= tolH) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); ht(true); return@detectTapGestures }
                            if (kotlin.math.abs(at - te) <= tolH) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); ht(false); return@detectTapGestures }
                        }
                        // toque no losango de um efeito: abre o ajuste dele
                        val ft = fxTap
                        if (ft != null) {
                            val tol = 14.dp.toPx() / size.width * vis
                            val k = fxNow.indices.minByOrNull { kotlin.math.abs(fxNow[it].first - msAt(o.x)) }
                            if (k != null && o.y < 22.dp.toPx() && kotlin.math.abs(fxNow[k].first - msAt(o.x)) <= tol) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                ft(k)
                                seek(fxNow[k].first)
                                return@detectTapGestures
                            }
                        }
                        // toque num corte: manter / voltar a cortar
                        val t = toggle
                        if (t != null) {
                            val tol = 8.dp.toPx() / size.width * vis
                            val hit = marks.firstOrNull { msAt(o.x) in (it.range.first - tol.toLong())..(it.range.last + tol.toLong()) }
                            if (hit != null) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                t(hit)
                                return@detectTapGestures
                            }
                        }
                        seek(msAt(o.x).coerceIn(0, dur))
                    }
                }
                .pointerInput(Unit) {
                    val grab = 28.dp.toPx()
                    detectDragGestures(
                        onDragStart = { o ->
                            val vis = visible()
                            val xs = (tStart - viewStart).toFloat() / vis * size.width
                            val xe = (tEnd - viewStart).toFloat() / vis * size.width
                            dragging.intValue = when {
                                abs(o.x - xs) < grab && abs(o.x - xs) <= abs(o.x - xe) -> 1
                                abs(o.x - xe) < grab -> 2
                                zoom > 1.01f -> 4
                                else -> 3
                            }
                            if (dragging.intValue == 1 || dragging.intValue == 2) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        onDragEnd = { dragging.intValue = 0 },
                        onDragCancel = { dragging.intValue = 0 },
                    ) { change, d ->
                        change.consume()
                        val vis = visible()
                        val ms = (viewStart + change.position.x / size.width * vis).toLong().coerceIn(0, dur)
                        when (dragging.intValue) {
                            1 -> { trim(ms, tEnd); seek(ms) }
                            2 -> { trim(tStart, ms); seek(ms) }
                            4 -> viewStart = clampView(viewStart - (d.x / size.width * vis).toLong())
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
            val vis = visible()
            fun x(ms: Long) = (ms - viewStart).toFloat() / vis * w
            val playX = x(positionMs)
            val xs = x(trimStartMs)
            val xe = x(trimEndMs)

            // régua de tempo (com as palavras, na faixa de edição): ajuda a acertar o ponto
            val ruler = if (words != null) 13.dp.toPx() else 0f
            if (ruler > 0f) {
                wordLabel.textSize = 9.dp.toPx(); wordLabel.color = Palette.TextFaint.toArgb()
                val step = listOf(250L, 500L, 1000L, 2000L, 5000L, 10_000L, 30_000L, 60_000L, 120_000L).firstOrNull { it.toFloat() / vis * w > 58.dp.toPx() } ?: 300_000L
                val minor = step / 5
                var t = (viewStart / minor) * minor
                while (t <= viewStart + vis) {
                    val tx = x(t)
                    val major = t % step == 0L
                    drawLine(Palette.LineStrong, Offset(tx, if (major) 2.dp.toPx() else 8.dp.toPx()), Offset(tx, ruler - 1.dp.toPx()), 1.dp.toPx())
                    if (major) drawContext.canvas.nativeCanvas.drawText(rulerLabel(t, step), tx + 3.dp.toPx(), 9.dp.toPx(), wordLabel)
                    t += minor
                }
            }
            for (i in 0 until n) {
                val bx = i * (barW + gap)
                val amp = if (peaks == null || peaks.size < 2) {
                    0.08f + 0.06f * (1 + sin(phase + i * 0.35f)) / 2
                } else {
                    // trecho do arquivo que esta barra cobre
                    val msA = viewStart + i.toLong() * vis / n
                    val msB = viewStart + (i + 1).toLong() * vis / n
                    val a = (msA * peaks.size / dur).toInt().coerceIn(0, peaks.size - 1)
                    val b = max(a + 1, (msB * peaks.size / dur).toInt()).coerceAtMost(peaks.size)
                    var m = 0f
                    for (k in a until b) if (peaks[k] > m) m = peaks[k]
                    // escala em dB (como o ouvido): fala baixa aparece, silêncio fica rente
                    if (m <= 1e-4f) 0.03f else (((20f * kotlin.math.log10(m)) + 40f) / 40f).coerceIn(0.03f, 1f)
                }
                val bh = amp * (h - ruler) * 0.86f
                val inside = bx + barW >= xs && bx <= xe
                val color = when {
                    peaks == null -> Palette.LineStrong
                    !inside -> Palette.Line
                    bx + barW <= playX -> playedColor
                    // onda clara (a mesma da linha do tempo das legendas): bem visível sobre o vidro
                    else -> WaveIdle
                }
                drawRoundRect(color, Offset(bx, mid + ruler / 2 - bh / 2), Size(barW, bh), CornerRadius(barW / 2))
            }

            if (!words.isNullOrEmpty()) {
                // um cartão por palavra POR CIMA da onda (vidro): a onda continua aparecendo inteira
                val top = ruler + 3.dp.toPx(); val bh = h - top - 3.dp.toPx()
                val r = CornerRadius(5.dp.toPx())
                wordLabel.textSize = min(12.dp.toPx(), bh * 0.42f)
                for ((a0, b0, t) in words) {
                    val a = x(a0) + 1f; val b = x(b0) - 1f
                    if (b < 0f || a > w || b - a < 1f) continue
                    val now = positionMs in a0 until b0
                    drawRoundRect(if (now) Palette.Signal.copy(alpha = 0.16f) else Color(0x33000000), Offset(a, top), Size(b - a, bh), r)
                    drawRoundRect(if (now) Palette.Signal else Palette.LineStrong, Offset(a, top), Size(b - a, bh), r, style = Stroke(1.dp.toPx()))
                    val avail = b - a - 8.dp.toPx()
                    if (avail > 10.dp.toPx()) {
                        val k = wordLabel.breakText(t, true, avail, null)
                        // só mostra se couber a palavra ou pelo menos 3 letras (sem "l…" solto)
                        val shown = if (k >= t.length) t else if (k >= 4) t.take(k - 1) + "…" else ""
                        wordLabel.color = (if (now) Palette.Text else Palette.TextDim).toArgb()
                        drawContext.canvas.nativeCanvas.drawText(shown, a + 4.dp.toPx(), top + bh / 2 + wordLabel.textSize * 0.36f, wordLabel)
                    }
                }
            }

            // cortes: vermelho = sai do vídeo; tracejado verde = você escolheu manter
            val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
            cuts.forEach { c ->
                val a = x(c.range.first)
                val b = x(c.range.last)
                if (b < 0f || a > w) return@forEach
                val bw = max(b - a, 2.dp.toPx())
                if (c.restored) {
                    drawRect(Palette.Signal.copy(alpha = 0.10f), Offset(a, 0f), Size(bw, h))
                    drawRect(Palette.Signal.copy(alpha = 0.8f), Offset(a, 1f), Size(bw, h - 2f), style = Stroke(1.dp.toPx(), pathEffect = dash))
                } else {
                    drawRect(Palette.Danger.copy(alpha = 0.16f), Offset(a, 0f), Size(bw, h))
                    drawLine(Palette.Danger.copy(alpha = 0.75f), Offset(a, h - 1.5.dp.toPx()), Offset(a + bw, h - 1.5.dp.toPx()), 3.dp.toPx())
                }
            }

            // efeitos de câmera: faixa amarela no topo com um losango no começo
            fxMarks.forEachIndexed { k, r ->
                val a = x(r.first); val b = x(r.last)
                if (b < 0f || a > w) return@forEachIndexed
                val sel = k == fxSelected
                val col = if (sel) Palette.Signal else YellowFx
                drawRect(col.copy(alpha = if (sel) 0.22f else 0.12f), Offset(a, 0f), Size(max(b - a, 2.dp.toPx()), h))
                drawLine(col, Offset(a, 1.5.dp.toPx()), Offset(max(b, a + 2.dp.toPx()), 1.5.dp.toPx()), 3.dp.toPx())
                val d = if (sel) 6.dp.toPx() else 4.5.dp.toPx()
                val p = androidx.compose.ui.graphics.Path().apply { moveTo(a, 0f); lineTo(a + d, d); lineTo(a, 2 * d); lineTo(a - d, d); close() }
                drawPath(p, col)
            }

            // música: faixa verde embaixo, com rampas nas entradas e saídas suaves
            music?.let { ms ->
                val y0 = h - 7.dp.toPx(); val th = 5.dp.toPx()
                val a = x(ms.start); val b = x(ms.fullFrom); val c = x(ms.fullTo); val d = x(ms.end)
                if (d > 0f && a < w) {
                    val p = androidx.compose.ui.graphics.Path().apply {
                        moveTo(a, y0 + th); lineTo(b, y0); lineTo(c, y0); lineTo(d, y0 + th); close()
                    }
                    drawPath(p, MusicGreen.copy(alpha = 0.85f))
                    drawRect(MusicGreen.copy(alpha = 0.08f), Offset(a, 0f), Size(max(d - a, 1f), h))
                }
            }

            // fora do corte: véu
            if (xs > 0f) drawRect(Palette.Bg.copy(alpha = 0.55f), Offset.Zero, Size(xs.coerceAtMost(w), h))
            if (xe < w) drawRect(Palette.Bg.copy(alpha = 0.55f), Offset(xe.coerceAtLeast(0f), 0f), Size(w - xe.coerceAtLeast(0f), h))

            // moldura e alças do corte
            val trimmed = trimStartMs > 0 || trimEndMs < dur
            if (trimmed) {
                drawRoundRect(Palette.Signal.copy(alpha = 0.7f), Offset(xs, 0.5f), Size(xe - xs, h - 1f), CornerRadius(6.dp.toPx()), style = Stroke(1.5.dp.toPx()))
            }
            val handleW = 7.dp.toPx()
            listOf(xs to 1, xe to 2).forEach { (hx, id) ->
                if (hx < -handleW || hx > w + handleW) return@forEach
                val active = dragging.intValue == id
                val col = if (trimmed || active) Palette.Signal else Palette.TextFaint
                val left = if (id == 1) hx else hx - handleW
                drawRoundRect(col, Offset(left, 0f), Size(handleW, h), CornerRadius(3.dp.toPx()))
                drawLine(Palette.Bg, Offset(left + handleW / 2, h * 0.38f), Offset(left + handleW / 2, h * 0.62f), 1.5.dp.toPx())
            }

            if (peaks != null && playX in 0f..w) {
                drawLine(Palette.Text, Offset(playX, 0f), Offset(playX, h), 1.5.dp.toPx())
                drawCircle(Palette.Text, 3.5.dp.toPx(), Offset(playX, 2.dp.toPx()))
            }
        }

        // com zoom (pinça de dois dedos), um atalho para voltar a ver o vídeo inteiro
        if (showZoomButtons && peaks != null && zoom > 1.01f) {
            Row(
                Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 30.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Palette.PanelSolid.copy(alpha = 0.88f)).padding(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${zoom.toInt()}×", style = Type.Small.copy(color = Palette.TextDim), modifier = Modifier.padding(horizontal = 6.dp))
                Text(
                    "Ver tudo", style = Type.Small.copy(color = Palette.Signal),
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { setZoom(1f, 0, 0f) }.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}


private fun rulerLabel(ms: Long, step: Long): String {
    val s = ms / 1000; val m = s / 60
    return if (step < 1000) String.format(java.util.Locale.US, "%d:%02d,%d", m, s % 60, (ms % 1000) / 100) else String.format(java.util.Locale.US, "%d:%02d", m, s % 60)
}
