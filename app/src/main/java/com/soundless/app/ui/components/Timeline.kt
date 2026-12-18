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
    val maxZoom = (durationMs / 2500f).coerceIn(1f, 60f) // até ~2,5 s na tela
    fun visible() = (dur / zoom).toLong().coerceAtLeast(1)
    fun clampView(v: Long) = v.coerceIn(0, (dur - visible()).coerceAtLeast(0))
    fun setZoom(z: Float, anchorMs: Long, anchorFrac: Float) {
        zoom = z.coerceIn(1f, maxZoom)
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
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                val z = event.calculateZoom()
                                val c = event.calculateCentroid(useCurrent = true)
                                if (z != 1f && c != Offset.Unspecified) {
                                    val frac = (c.x / size.width).coerceIn(0f, 1f)
                                    val at = viewStart + (visible() * frac).toLong()
                                    setZoom(zoom * z, at, frac)
                                }
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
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

            if (!words.isNullOrEmpty()) {
                // um cartão por palavra: dá para ver o que é dito em cada ponto e mirar os efeitos
                val pad = 1.dp.toPx()
                val top = h * 0.14f; val bh = h * 0.72f
                wordLabel.textSize = min(11.dp.toPx(), bh * 0.62f)
                for ((a0, b0, t) in words) {
                    val a = x(a0) + pad; val b = x(b0) - pad
                    if (b < 0f || a > w || b - a < 1f) continue
                    val inside = b >= xs && a <= xe
                    val played = b <= playX
                    val fill = when {
                        !inside -> Palette.Line
                        played -> playedColor.copy(alpha = 0.85f)
                        else -> Color(0xFF3A3A40)
                    }
                    drawRoundRect(fill, Offset(a, top), Size(b - a, bh), CornerRadius(4.dp.toPx()))
                    val tw = wordLabel.measureText(t)
                    if (b - a > tw + 6.dp.toPx()) {
                        wordLabel.color = (if (played && inside) Palette.Bg else Palette.Text).toArgb()
                        drawContext.canvas.nativeCanvas.drawText(t, a + 3.dp.toPx(), top + bh / 2 + wordLabel.textSize * 0.36f, wordLabel)
                    }
                }
            } else for (i in 0 until n) {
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
                val bh = amp * h * 0.86f
                val inside = bx + barW >= xs && bx <= xe
                val color = when {
                    peaks == null -> Palette.LineStrong
                    !inside -> Palette.Line
                    bx + barW <= playX -> playedColor
                    // onda clara (a mesma da linha do tempo das legendas): bem visível sobre o vidro
                    else -> WaveIdle
                }
                drawRoundRect(color, Offset(bx, mid - bh / 2), Size(barW, bh), CornerRadius(barW / 2))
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

