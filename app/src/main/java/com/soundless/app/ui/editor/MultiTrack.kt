package com.soundless.app.ui.editor

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.soundless.app.core.CamFx
import com.soundless.app.core.CamMove
import com.soundless.app.core.Ease
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Um bloco numa faixa (legenda, som, música). */
data class TrackBlock(val startMs: Long, val endMs: Long, val label: String, val color: Color, val markMs: Long? = null, val endEdge: Boolean = true)

/** Qual bloco está selecionado: faixa + índice. */
data class TrackSel(val track: Track, val index: Int)

enum class Track { Video, Audio, Camera, Captions, Sounds, Music }

/** Partes de um bloco que dá para arrastar. */
private object Part { const val START = 1; const val END = 2; const val BODY = 3 }

/**
 * Linha do tempo de várias faixas, no modelo dos editores profissionais (CapCut):
 * a agulha fica fixa no meio e o vídeo corre por baixo; cada coisa tem a sua faixa
 * (vídeo, áudio, câmera, legendas, sons, música), uma embaixo da outra, com rolagem
 * vertical. Pinça muda o zoom; arrastar rola o tempo; tocar num bloco seleciona; no
 * bloco selecionado, arrastar o meio muda o lugar e as pontas mudam começo e fim.
 */
@Composable
fun MultiTrack(
    durationMs: Long,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    onScrub: (Boolean) -> Unit,
    trimStart: Long,
    trimEnd: Long,
    onTrim: (Long, Long) -> Unit,
    peaks: FloatArray?,
    gaps: List<LongRange>,
    thumbs: List<Pair<Long, ImageBitmap>>,
    hasVideo: Boolean,
    fx: List<CamFx>,
    captions: List<TrackBlock>,
    sounds: List<TrackBlock>,
    music: TrackBlock?,
    selected: TrackSel?,
    onSelect: (TrackSel?) -> Unit,
    /** Arraste de um bloco selecionado: parte (1 começo, 2 fim, 3 corpo), ms desde o começo, primeiro passo. */
    onDrag: (TrackSel, Int, Long, Boolean) -> Unit,
    /** Toque numa faixa vazia: adicionar. */
    onAdd: (Track) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dur = durationMs.coerceAtLeast(1)
    // zoom: milissegundos por pixel (começa mostrando ~12 s na largura)
    var msPerPx by remember(durationMs) { mutableFloatStateOf(0f) }
    var scrubPos by remember { mutableStateOf<Long?>(null) }
    val pos = scrubPos ?: positionMs
    val posNow by rememberUpdatedState(pos)
    val sel by rememberUpdatedState(selected)
    val trimS by rememberUpdatedState(trimStart)
    val trimE by rememberUpdatedState(trimEnd)
    val onTrimNow by rememberUpdatedState(onTrim)
    val onDragNow by rememberUpdatedState(onDrag)
    val onSelectNow by rememberUpdatedState(onSelect)
    val onAddNow by rememberUpdatedState(onAdd)
    val onSeekNow by rememberUpdatedState(onSeek)
    val onScrubNow by rememberUpdatedState(onScrub)
    val haptics = LocalHapticFeedback.current
    val label = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true } }
    val dens = androidx.compose.ui.platform.LocalDensity.current
    val grabPx = with(dens) { 20.dp.toPx() }
    val lanePx = with(dens) { 38.dp.toPx() }

    var widthPx by remember { mutableFloatStateOf(1f) }
    if (msPerPx <= 0f && widthPx > 1f) msPerPx = (min(dur, 12_000L) / widthPx).coerceAtLeast(1f)
    val mpp = msPerPx.coerceAtLeast(0.5f)
    fun xOf(ms: Long, w: Float) = w / 2f + (ms - pos) / mpp
    fun msAt(x: Float, w: Float) = (pos + (x - w / 2f) * mpp).toLong()
    // para os gestos: sempre os valores atuais (o gesto vive mais que uma composição)
    fun gx(ms: Long, w: Float) = w / 2f + (ms - posNow) / msPerPx.coerceAtLeast(0.5f)
    fun gms(x: Float, w: Float) = (posNow + (x - w / 2f) * msPerPx.coerceAtLeast(0.5f)).toLong()

    // camadas da câmera: efeitos que se sobrepõem vão para camadas de baixo
    val lanes = remember(fx) {
        val ends = mutableListOf<Long>()
        fx.map { f ->
            val l = ends.indexOfFirst { it <= f.atMs }.let { if (it < 0) { ends += 0L; ends.lastIndex } else it }
            ends[l] = f.endMs
            l
        }
    }
    val laneCount = max(1, (lanes.maxOrNull() ?: 0) + 1)
    val fxNow by rememberUpdatedState(fx)
    val lanesNow by rememberUpdatedState(lanes)

    /** Rolagem do tempo (arrastar) e toque, comuns a todas as faixas. */
    fun Modifier.trackInput(
        track: Track,
        rowH: () -> Float,
        hitBlock: (Offset, Float) -> Int?,
        partOf: (Int, Offset, Float) -> Int,
        empty: () -> Boolean,
    ): Modifier = this
        .pointerInput(track) {
            detectTapGestures { o ->
                val k = hitBlock(o, size.width.toFloat())
                when {
                    k != null -> { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onSelectNow(TrackSel(track, k)) }
                    empty() -> onAddNow(track)
                    else -> onSelectNow(null)
                }
            }
        }
        .pointerInput(track) {
            var mode = 0
            var x0 = 0f
            var startPos = 0L
            var first = true
            var target: TrackSel? = null
            detectHorizontalDragGestures(
                onDragStart = { o ->
                    val w = size.width.toFloat()
                    val s = sel
                    mode = 0
                    if (s != null && s.track == track) {
                        val p = partOf(s.index, o, w)
                        if (p != 0) { mode = p; target = s }
                    }
                    if (mode == 0 && track == Track.Video) {
                        // pontas do vídeo (cortar começo e fim)
                        val xs = gx(trimS, w); val xe = gx(trimE, w)
                        val grab = 22.dp.toPx()
                        if (abs(o.x - xs) < grab && abs(o.x - xs) <= abs(o.x - xe)) mode = 11
                        else if (abs(o.x - xe) < grab) mode = 12
                    }
                    x0 = o.x; startPos = posNow; first = true
                    if (mode != 0) haptics.performHapticFeedback(HapticFeedbackType.LongPress) else { onScrubNow(true); scrubPos = posNow }
                },
                onDragEnd = { if (mode == 0) { scrubPos?.let(onSeekNow); scrubPos = null; onScrubNow(false) }; mode = 0 },
                onDragCancel = { if (mode == 0) { scrubPos = null; onScrubNow(false) }; mode = 0 },
            ) { change, _ ->
                change.consume()
                val w = size.width.toFloat()
                val dx = change.position.x - x0
                when (mode) {
                    0 -> { // rolar o tempo: o vídeo corre por baixo da agulha
                        val p = (startPos - dx * msPerPx.coerceAtLeast(0.5f)).toLong().coerceIn(0, dur)
                        scrubPos = p; onSeekNow(p)
                    }
                    11 -> onTrimNow(gms(change.position.x, w).coerceIn(0, trimE - 300), trimE)
                    12 -> onTrimNow(trimS, gms(change.position.x, w).coerceIn(trimS + 300, dur))
                    else -> target?.let { t -> onDragNow(t, mode, (dx * msPerPx.coerceAtLeast(0.5f)).toLong(), first); first = false }
                }
            }
        }

    Box(
        modifier
            .pointerInput(Unit) { widthPx = size.width.toFloat() }
            // pinça em qualquer faixa: zoom do tempo
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.changes.count { it.pressed } >= 2) {
                            val z = ev.calculateZoom()
                            if (z != 1f) msPerPx = (msPerPx / z).coerceIn(2f, (dur / (size.width * 0.5f)).coerceAtLeast(4f))
                            ev.changes.forEach { it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            },
    ) {
        Column(Modifier.fillMaxSize()) {
            // régua
            Canvas(Modifier.fillMaxWidth().height(22.dp).trackInput(Track.Audio, { 0f }, { _, _ -> null }, { _, _, _ -> 0 }, { false })) {
                val w = size.width
                label.textSize = 10.dp.toPx(); label.color = Palette.TextFaint.toArgb(); label.isFakeBoldText = false
                val vis = w * mpp
                val step = listOf(500L, 1000L, 2000L, 5000L, 10_000L, 30_000L, 60_000L).firstOrNull { it / mpp > 64.dp.toPx() } ?: 120_000L
                var t = ((pos - vis / 2).toLong() / step).coerceAtLeast(0) * step
                while (t <= pos + vis / 2 && t <= dur) {
                    val x = xOf(t, w)
                    drawCircle(Palette.TextFaint, 1.5.dp.toPx(), Offset(x, 15.dp.toPx()))
                    drawContext.canvas.nativeCanvas.drawText(fmtTime(t), x + 4.dp.toPx(), 12.dp.toPx(), label)
                    t += step
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                // ---------- vídeo (quadros) + áudio (onda) ----------
                if (hasVideo) TrackRow(Ph.FilmStrip, 52.dp) {
                    Canvas(Modifier.fillMaxSize().trackInput(Track.Video, { 0f }, { _, _ -> null }, { _, _, _ -> 0 }, { false })) {
                        val w = size.width; val h = size.height
                        val a = xOf(0, w); val b = xOf(dur, w)
                        val r = CornerRadius(6.dp.toPx())
                        clipRect(a, 0f, b, h) {
                            drawRoundRect(Palette.Raised, Offset(a, 0f), Size(b - a, h), r)
                            // quadros: um ladrilho a cada largura de quadro, o mais próximo no tempo
                            if (thumbs.isNotEmpty()) {
                                val img = thumbs.first().second
                                val tw = (h * img.width / img.height.coerceAtLeast(1)).coerceIn(24.dp.toPx(), 90.dp.toPx())
                                // ladrilhos presos ao tempo (não "escorregam" ao rolar)
                                var xx = a + (max(0f, -a) / tw).toInt() * tw
                                while (xx < min(b, w)) {
                                    val t = msAt(xx + tw / 2, w)
                                    val near = thumbs.minByOrNull { abs(it.first - t) }!!.second
                                    drawImage(near, srcOffset = IntOffset.Zero, srcSize = IntSize(near.width, near.height),
                                        dstOffset = IntOffset(xx.toInt(), 0), dstSize = IntSize(tw.toInt() + 1, h.toInt()))
                                    xx += tw
                                }
                            }
                            drawGaps(gaps, w, h) { xOf(it, w) }
                            // fora do corte de começo/fim: escurecido
                            val xs = xOf(trimStart, w); val xe = xOf(trimEnd, w)
                            if (xs > a) drawRect(Color(0xAA000000), Offset(a, 0f), Size(xs - a, h))
                            if (xe < b) drawRect(Color(0xAA000000), Offset(xe, 0f), Size(b - xe, h))
                        }
                        // pontas do vídeo: alças brancas (arrastar = cortar começo e fim)
                        val xs = xOf(trimStart, w); val xe = xOf(trimEnd, w)
                        drawRoundRect(Color.White, Offset(xs, 0f), Size(xe - xs, h), r, style = Stroke(2.dp.toPx()))
                        for ((hx, left) in listOf(xs to true, xe to false)) {
                            val gx = if (left) hx else hx - 10.dp.toPx()
                            drawRoundRect(Color.White, Offset(gx, 0f), Size(10.dp.toPx(), h), CornerRadius(4.dp.toPx()))
                            drawLine(Palette.Bg, Offset(gx + 5.dp.toPx(), h * 0.35f), Offset(gx + 5.dp.toPx(), h * 0.65f), 2.dp.toPx())
                        }
                    }
                }
                TrackRow(Ph.Waveform, if (hasVideo) 34.dp else 52.dp) {
                    Canvas(Modifier.fillMaxSize().trackInput(if (hasVideo) Track.Audio else Track.Video, { 0f }, { _, _ -> null }, { _, _, _ -> 0 }, { false })) {
                        val w = size.width; val h = size.height
                        val a = xOf(0, w); val b = xOf(dur, w)
                        drawRoundRect(Color(0xFF1E2A2A), Offset(a, 0f), Size(b - a, h), CornerRadius(6.dp.toPx()))
                        val p = peaks
                        if (p != null && p.isNotEmpty()) {
                            val step = 3.dp.toPx()
                            var x = max(a, 0f)
                            while (x < min(b, w)) {
                                val t = msAt(x, w)
                                val v = p[((t.toFloat() / dur) * (p.size - 1)).toInt().coerceIn(0, p.size - 1)]
                                val bh = (v.coerceIn(0f, 1f) * h * 0.85f).coerceAtLeast(1.5f)
                                drawLine(Color(0xFF6EE7C8), Offset(x, h / 2 - bh / 2), Offset(x, h / 2 + bh / 2), 1.8.dp.toPx())
                                x += step
                            }
                        }
                        drawGaps(gaps, w, h) { xOf(it, w) }
                        if (!hasVideo) {
                            // só áudio: as pontas (cortar começo e fim) ficam aqui
                            val xs = xOf(trimStart, w); val xe = xOf(trimEnd, w)
                            drawRoundRect(Color.White, Offset(xs, 0f), Size(xe - xs, h), CornerRadius(6.dp.toPx()), style = Stroke(2.dp.toPx()))
                            for ((hx, left) in listOf(xs to true, xe to false)) {
                                val gx0 = if (left) hx else hx - 10.dp.toPx()
                                drawRoundRect(Color.White, Offset(gx0, 0f), Size(10.dp.toPx(), h), CornerRadius(4.dp.toPx()))
                            }
                        }
                    }
                }

                // ---------- câmera: uma camada por efeito sobreposto ----------
                if (hasVideo) TrackRow(Ph.Sparkle, (38 * laneCount + 4).dp) {
                    val laneH = 38.dp
                    Canvas(
                        Modifier.fillMaxSize().trackInput(
                            Track.Camera, { 0f },
                            { o, w -> val f = fxNow; val ln = lanesNow; f.indices.lastOrNull { k -> val l = ln.getOrElse(k) { 0 }; o.y >= l * lanePx && o.y < (l + 1) * lanePx && o.x >= gx(f[k].atMs, w) - 6f && o.x <= max(gx(f[k].endMs, w), gx(f[k].atMs, w) + 24f) + 6f } },
                            { k, o, w -> val f = fxNow; if (k !in f.indices) 0 else partAt(o, gx(f[k].atMs, w), gx(f[k].endMs, w), lanesNow.getOrElse(k) { 0 } * lanePx, lanePx, true, grabPx) },
                            { fxNow.isEmpty() },
                        ),
                    ) {
                        val w = size.width
                        if (fx.isEmpty()) { addHint("+ Efeito de câmera", w, laneH.toPx(), label); return@Canvas }
                        fx.forEachIndexed { k, f ->
                            val top = lanes[k] * laneH.toPx() + 3.dp.toPx()
                            val bh = laneH.toPx() - 6.dp.toPx()
                            val a = xOf(f.atMs, w); val b = max(xOf(f.endMs, w), a + 8.dp.toPx())
                            if (b < 0 || a > w) return@forEachIndexed
                            val on = selected?.track == Track.Camera && selected.index == k
                            val col = fxColor(f.move)
                            drawRoundRect(col.copy(alpha = 0.28f), Offset(a, top), Size(b - a, bh), CornerRadius(6.dp.toPx()))
                            // desenho do movimento (quanto aproxima ao longo do bloco)
                            val path = Path()
                            val n = 40
                            for (i in 0..n) {
                                val t = f.durMs * i / n.toFloat()
                                val lv = fxLevel(f, t)
                                val px = a + (b - a) * i / n
                                val py = top + bh - bh * 0.85f * lv
                                if (i == 0) { path.moveTo(px, top + bh); path.lineTo(px, py) } else path.lineTo(px, py)
                            }
                            path.lineTo(b, top + bh); path.close()
                            drawPath(path, col.copy(alpha = 0.45f))
                            label.textSize = 11.dp.toPx(); label.color = Palette.Text.toArgb(); label.isFakeBoldText = true
                            drawBlockLabel(fxShort(f).let { "${f.move.label} $it" }, a, b, top, bh, label)
                            if (on) selectedFrame(a, b, top, bh, true)
                        }
                    }
                }

                // ---------- legendas, sons, música ----------
                val blocksRow: @Composable (ImageVector, Track, List<TrackBlock>, String, Dp) -> Unit = { icon, track, list, hint, rowH ->
                    val listNow by rememberUpdatedState(list)
                    TrackRow(icon, rowH) {
                        Canvas(
                            Modifier.fillMaxSize().trackInput(
                                track, { 0f },
                                { o, w -> val l = listNow; l.indices.lastOrNull { k -> o.x >= gx(l[k].startMs, w) - 4f && o.x <= max(gx(l[k].endMs, w), gx(l[k].startMs, w) + 20f) + 4f } },
                                { k, o, w -> val l = listNow; if (k !in l.indices) 0 else partAt(o, gx(l[k].startMs, w), gx(l[k].endMs, w), 0f, with(dens) { rowH.toPx() }, l[k].endEdge, grabPx) },
                                { listNow.isEmpty() },
                            ),
                        ) {
                            val w = size.width; val h = size.height
                            if (list.isEmpty()) { addHint(hint, w, h, label); return@Canvas }
                            list.forEachIndexed { k, bl ->
                                val a = xOf(bl.startMs, w); val b = max(xOf(bl.endMs, w), a + 6.dp.toPx())
                                if (b < 0 || a > w) return@forEachIndexed
                                val top = 3.dp.toPx(); val bh = h - 6.dp.toPx()
                                drawRoundRect(bl.color.copy(alpha = 0.32f), Offset(a, top), Size(b - a, bh), CornerRadius(5.dp.toPx()))
                                drawRoundRect(bl.color.copy(alpha = 0.7f), Offset(a, top), Size(b - a, bh), CornerRadius(5.dp.toPx()), style = Stroke(1.dp.toPx()))
                                bl.markMs?.let { m -> val mx = xOf(m, w); if (mx in a..b) drawLine(bl.color, Offset(mx, top), Offset(mx, top + bh * 0.4f), 2.dp.toPx()) }
                                label.textSize = 11.dp.toPx(); label.color = Palette.Text.toArgb(); label.isFakeBoldText = false
                                drawBlockLabel(bl.label, a, b, top, bh, label)
                                if (selected?.track == track && selected.index == k) selectedFrame(a, b, top, bh, bl.endEdge)
                            }
                        }
                    }
                }
                blocksRow(Ph.Subtitles, Track.Captions, captions, "+ Gerar legendas", 34.dp)
                blocksRow(Ph.SpeakerSimpleHigh, Track.Sounds, sounds, "+ Efeito sonoro", 34.dp)
                blocksRow(Ph.MusicNotes, Track.Music, listOfNotNull(music), "+ Música de fundo", 34.dp)
                Box(Modifier.height(16.dp))
            }
        }
        // agulha fixa no meio
        Canvas(Modifier.fillMaxSize()) {
            val x = size.width / 2
            drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
            drawCircle(Color.White, 4.dp.toPx(), Offset(x, 4.dp.toPx()))
        }
    }
}

/** Uma faixa: ícone fixo à esquerda (por cima do conteúdo) e o conteúdo com a largura toda. */
@Composable
private fun TrackRow(icon: ImageVector, height: Dp, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().height(height).padding(vertical = 2.dp)) {
        content()
        Box(
            Modifier.padding(start = 6.dp).size(26.dp).align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).background(Color(0xCC111113)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = Palette.TextDim, modifier = Modifier.size(14.dp)) }
    }
}

/** Parte do bloco no toque: pontas (largas, fáceis de pegar) ou o corpo. */
private fun partAt(o: Offset, a: Float, b0: Float, top: Float, h: Float, endEdge: Boolean, grab: Float): Int {
    val b = max(b0, a + 8f)
    if (o.y < top - 4f || o.y > top + h + 4f) return 0
    return when {
        abs(o.x - a) <= grab && o.x <= (a + b) / 2 -> Part.START
        endEdge && abs(o.x - b) <= grab -> Part.END
        o.x in a..b -> Part.BODY
        else -> 0
    }
}

/** Trechos cortados: escurecidos com um risco vermelho. */
private fun DrawScope.drawGaps(gaps: List<LongRange>, w: Float, h: Float, x: (Long) -> Float) {
    for (g in gaps) {
        val a = x(g.first); val b = x(g.last)
        if (b < 0 || a > w) continue
        drawRect(Color(0xB3000000), Offset(a, 0f), Size(b - a, h))
        drawLine(Palette.Danger, Offset(a, h - 2.dp.toPx()), Offset(b, h - 2.dp.toPx()), 2.dp.toPx())
    }
}

/** Faixa vazia: convite para adicionar, logo à direita da agulha. */
private fun DrawScope.addHint(text: String, w: Float, h: Float, p: Paint) {
    p.textSize = 11.dp.toPx(); p.color = Palette.TextFaint.toArgb(); p.isFakeBoldText = false
    val tw = p.measureText(text)
    val x = w / 2 + 10.dp.toPx()
    drawRoundRect(Color(0xFF242428), Offset(x, 4.dp.toPx()), Size(tw + 20.dp.toPx(), h - 8.dp.toPx()), CornerRadius(6.dp.toPx()))
    drawContext.canvas.nativeCanvas.drawText(text, x + 10.dp.toPx(), h / 2 + 4.dp.toPx(), p)
}

private fun DrawScope.drawBlockLabel(text: String, a: Float, b: Float, top: Float, h: Float, p: Paint) {
    val x0 = max(a, 0f) + 6.dp.toPx()
    val avail = min(b, size.width) - x0 - 6.dp.toPx()
    if (avail < 14.dp.toPx()) return
    val k = p.breakText(text, true, avail, null)
    val shown = if (k >= text.length) text else if (k >= 3) text.take(k - 1) + "…" else return
    drawContext.canvas.nativeCanvas.drawText(shown, x0, top + h / 2 + p.textSize * 0.36f, p)
}

/** Bloco selecionado: moldura branca com alças nas pontas (como nos editores profissionais). */
private fun DrawScope.selectedFrame(a: Float, b: Float, top: Float, h: Float, endEdge: Boolean) {
    drawRoundRect(Color.White, Offset(a, top), Size(b - a, h), CornerRadius(5.dp.toPx()), style = Stroke(2.dp.toPx()))
    val hw = 9.dp.toPx()
    val edges = if (endEdge) listOf(a, b - hw) else listOf(a)
    for (x in edges) {
        drawRoundRect(Color.White, Offset(x, top), Size(hw, h), CornerRadius(3.dp.toPx()))
        drawLine(Palette.Bg, Offset(x + hw / 2, top + h * 0.3f), Offset(x + hw / 2, top + h * 0.7f), 1.5.dp.toPx())
    }
}

/** Quanto o efeito aproxima em [t] ms (0..1), para desenhar o movimento no bloco. */
fun fxLevel(f: CamFx, t: Float): Float {
    val d = f.durMs.toFloat().coerceAtLeast(1f)
    return when (f.move) {
        CamMove.Zoom -> {
            val peak = (if (f.steps.isNotEmpty()) f.steps.maxOf { it.scale } else f.scale) - 1f
            ((f.zoomAt(t) - 1f) / peak.coerceAtLeast(0.001f)).coerceIn(0f, 1f)
        }
        CamMove.SlowZoom -> min(Ease.Smooth.of(t / d), if (f.outEff > 0) Ease.Smooth.of((d - t) / f.outEff) else 1f)
        CamMove.ZoomOut -> 1f - Ease.Smooth.of(t / d)
        else -> 1f
    }
}

/**
 * Quadros do vídeo para a faixa de vídeo: um a cada ~1 s (até 90), carregados aos poucos em
 * segundo plano, pequenos (altura de 96 px).
 */
@Composable
fun rememberFilmstrip(uri: android.net.Uri, durationMs: Long, hasVideo: Boolean): List<Pair<Long, ImageBitmap>> {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val state = androidx.compose.runtime.produceState(emptyList<Pair<Long, ImageBitmap>>(), uri, durationMs) {
        if (!hasVideo || durationMs <= 0) return@produceState
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val mmr = android.media.MediaMetadataRetriever()
            try {
                mmr.setDataSource(ctx, uri)
                val n = (durationMs / 1000).toInt().coerceIn(8, 90)
                val step = durationMs / n
                // primeiro alguns espalhados (a faixa já aparece inteira), depois os do meio
                val order = (0 until n step 4) + (0 until n).filter { it % 4 != 0 }
                val got = mutableListOf<Pair<Long, ImageBitmap>>()
                for ((c, i) in order.withIndex()) {
                    val t = i * step + step / 2
                    val bmp = runCatching { mmr.getScaledFrameAtTime(t * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 96) }.getOrNull() ?: continue
                    got += t to bmp.asImageBitmap()
                    if (c % 4 == 3 || c == order.lastIndex) value = got.sortedBy { it.first }
                }
            } catch (_: Exception) {
            } finally { runCatching { mmr.release() } }
        }
    }
    return state.value
}
