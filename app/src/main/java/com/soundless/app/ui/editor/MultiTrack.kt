package com.soundless.app.ui.editor

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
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
import kotlin.math.floor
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
 * Linha do tempo de várias faixas, no modelo dos editores profissionais: cada coisa na sua
 * faixa (vídeo, áudio, câmera em camadas, legendas, sons, música), uma embaixo da outra, com
 * rolagem vertical e os ícones fixos à esquerda. O tempo começa logo ao lado dos ícones.
 *
 * Gestos: arrastar em qualquer lugar rola o tempo (o conteúdo segue o dedo 1:1); pegar a
 * agulha arrasta a agulha; tocar leva a agulha até ali; pinça muda o zoom. Num bloco
 * selecionado, o meio muda o lugar e as pontas mudam começo e fim, sem a tela andar (a ponta
 * fica embaixo do dedo). Tocando, a tela acompanha a agulha.
 */
@Composable
fun MultiTrack(
    durationMs: Long,
    positionMs: Long,
    playing: Boolean,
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
    /** Fim do arraste de um bloco (aí a edição é gravada de verdade). */
    onDragEnd: (TrackSel) -> Unit = {},
    /** Toque no convite de uma faixa vazia: adicionar. */
    onAdd: (Track) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dur = durationMs.coerceAtLeast(1)
    val dens = androidx.compose.ui.platform.LocalDensity.current
    val iconW = 40.dp
    val iconPx = with(dens) { iconW.toPx() }
    val grabPx = with(dens) { 22.dp.toPx() }
    val lanePx = with(dens) { 38.dp.toPx() }
    var widthPx by remember { mutableFloatStateOf(0f) }        // largura da área do tempo
    var msPerPx by remember(durationMs) { mutableFloatStateOf(0f) }
    var viewStart by remember(durationMs) { mutableFloatStateOf(0f) }
    var scrubPos by remember { mutableStateOf<Long?>(null) }
    // pontas do vídeo durante o arraste: só na tela; grava ao soltar (fluido)
    var trimDraft by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    if (msPerPx <= 0f && widthPx > 1f) msPerPx = (min(dur, 12_000L) / widthPx).coerceAtLeast(1f)
    val mpp = msPerPx.coerceAtLeast(0.5f)
    val pos = scrubPos ?: positionMs
    fun maxStart() = (dur - widthPx * msPerPx.coerceAtLeast(0.5f)).coerceAtLeast(0f)
    fun clampView() { viewStart = viewStart.coerceIn(0f, maxStart()) }

    // tocando: a tela acompanha a agulha (fica perto de 40% da largura)
    androidx.compose.runtime.LaunchedEffect(positionMs, playing, widthPx) {
        if (widthPx <= 0f || scrubPos != null) return@LaunchedEffect
        val x = (positionMs - viewStart) / mpp
        if (playing && x > widthPx * 0.6f || x < 0f || x > widthPx) {
            viewStart = (positionMs - widthPx * mpp * (if (playing) 0.4f else 0.5f)); clampView()
        }
    }

    val posNow by rememberUpdatedState(pos)
    val sel by rememberUpdatedState(selected)
    val trimS by rememberUpdatedState(trimDraft?.first ?: trimStart)
    val trimE by rememberUpdatedState(trimDraft?.second ?: trimEnd)
    val onDragEndNow by rememberUpdatedState(onDragEnd)
    val onTrimNow by rememberUpdatedState(onTrim)
    val onDragNow by rememberUpdatedState(onDrag)
    val onSelectNow by rememberUpdatedState(onSelect)
    val onAddNow by rememberUpdatedState(onAdd)
    val onSeekNow by rememberUpdatedState(onSeek)
    val onScrubNow by rememberUpdatedState(onScrub)
    val haptics = LocalHapticFeedback.current
    val label = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true } }

    // desenho (valores desta composição)
    fun xOf(ms: Long) = (ms - viewStart) / mpp
    // gestos (sempre os valores atuais)
    fun gx(ms: Long) = (ms - viewStart) / msPerPx.coerceAtLeast(0.5f)
    fun gms(x: Float) = (viewStart + x * msPerPx.coerceAtLeast(0.5f)).toLong().coerceIn(0, dur)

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

    /**
     * Toque e arraste num bloco de uma faixa. Só "pega" o gesto quando o dedo cai num bloco
     * (ou numa ponta do vídeo); senão o gesto passa para a rolagem do tempo.
     */
    fun Modifier.blockInput(
        track: Track,
        hitBlock: (Offset) -> Int?,
        partOf: (Int, Offset) -> Int,
        hint: () -> Pair<Boolean, Float>,
    ): Modifier = this
        .pointerInput(track) {
            detectTapGestures { o ->
                val k = hitBlock(o)
                val (empty, hintEnd) = hint()
                when {
                    k != null -> { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onSelectNow(TrackSel(track, k)); onSeekNow(gms(o.x)) }
                    empty && o.x < hintEnd -> onAddNow(track)
                    else -> { onSelectNow(null); onSeekNow(gms(o.x)) }
                }
            }
        }
        .pointerInput(track) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val s = sel
                var part = 0
                if (s != null && s.track == track) part = partOf(s.index, down.position)
                if (part == 0 && (track == Track.Video || track == Track.Audio && !hasVideo)) {
                    val xs = gx(trimS); val xe = gx(trimE)
                    if (abs(down.position.x - xs) < grabPx && abs(down.position.x - xs) <= abs(down.position.x - xe)) part = 11
                    else if (abs(down.position.x - xe) < grabPx) part = 12
                }
                if (part == 0) return@awaitEachGesture
                val x0 = down.position.x
                val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { ch, _ -> ch.consume() }
                    ?: return@awaitEachGesture
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                fun apply(x: Float, first: Boolean) {
                    when (part) {
                        11 -> trimDraft = gms(x).coerceIn(0, trimE - 300) to trimE
                        12 -> trimDraft = trimS to gms(x).coerceIn(trimS + 300, dur)
                        else -> s?.let { onDragNow(it, part, ((x - x0) * msPerPx.coerceAtLeast(0.5f)).toLong(), first) }
                    }
                }
                apply(drag.position.x, true)
                horizontalDrag(drag.id) { ch -> ch.consume(); apply(ch.position.x, false) }
                if (part >= 11) { trimDraft?.let { (a, b) -> onTrimNow(a, b) }; trimDraft = null }
                else s?.let(onDragEndNow)
            }
        }

    Column(
        modifier
            // pinça em qualquer faixa: zoom do tempo, em volta dos dedos
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.changes.count { it.pressed } >= 2) {
                            val z = ev.calculateZoom()
                            val cx = (ev.calculateCentroid(useCurrent = true).x - iconPx).coerceIn(0f, widthPx)
                            if (z != 1f && widthPx > 0f) {
                                val at = viewStart + cx * msPerPx
                                msPerPx = (msPerPx / z).coerceIn(2f, (dur / widthPx).coerceAtLeast(4f))
                                viewStart = at - cx * msPerPx; clampView()
                            }
                            ev.changes.forEach { it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            }
            // arrastar em qualquer lugar (o que os blocos não pegaram): rola o tempo; na agulha, arrasta a agulha
            .pointerInput(Unit) {
                var scrub = false
                detectHorizontalDragGestures(
                    onDragStart = { o ->
                        scrub = abs(o.x - iconPx - gx(posNow)) < grabPx
                        if (scrub) { onScrubNow(true); scrubPos = posNow; haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                    },
                    onDragEnd = { if (scrub) { scrubPos = null; onScrubNow(false) }; scrub = false },
                    onDragCancel = { if (scrub) { scrubPos = null; onScrubNow(false) }; scrub = false },
                ) { ch, dx ->
                    ch.consume()
                    if (scrub) { val p = gms(ch.position.x - iconPx); scrubPos = p; onSeekNow(p) }
                    else { viewStart -= dx * msPerPx.coerceAtLeast(0.5f); clampView() }
                }
            }
            .pointerInput(Unit) { detectTapGestures { o -> onSelectNow(null); onSeekNow(gms(o.x - iconPx)) } },
    ) {
        // régua
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().height(22.dp)) {
            Box(Modifier.width(iconW))
            Canvas(Modifier.weight(1f).height(22.dp).onSizeChanged { widthPx = it.width.toFloat() }) {
                val w = size.width
                label.textSize = 10.dp.toPx(); label.color = Palette.TextFaint.toArgb(); label.isFakeBoldText = false
                val step = listOf(500L, 1000L, 2000L, 5000L, 10_000L, 30_000L, 60_000L).firstOrNull { it / mpp > 64.dp.toPx() } ?: 120_000L
                var t = (viewStart.toLong() / step).coerceAtLeast(0) * step
                while (t <= viewStart + w * mpp && t <= dur) {
                    val x = xOf(t)
                    drawCircle(Palette.TextFaint, 1.5.dp.toPx(), Offset(x, 16.dp.toPx()))
                    drawContext.canvas.nativeCanvas.drawText(fmtTime(t), x + 4.dp.toPx(), 12.dp.toPx(), label)
                    t += step
                }
                // cabeça da agulha
                val px = xOf(pos)
                if (px in -8f..w + 8f) {
                    drawRoundRect(Color.White, Offset(px - 5.dp.toPx(), 2.dp.toPx()), Size(10.dp.toPx(), 18.dp.toPx()), CornerRadius(3.dp.toPx()))
                    drawLine(Palette.Bg, Offset(px, 6.dp.toPx()), Offset(px, 16.dp.toPx()), 1.5.dp.toPx())
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                // ---------- vídeo (quadros) ----------
                if (hasVideo) TrackRow(Ph.FilmStrip, 52.dp, iconW) {
                    Canvas(Modifier.fillMaxSize().blockInput(Track.Video, { null }, { _, _ -> 0 }, { false to 0f })) {
                        val w = size.width; val h = size.height
                        val a = xOf(0); val b = xOf(dur)
                        val r = CornerRadius(6.dp.toPx())
                        clipRect(max(a, 0f), 0f, min(b, w), h) {
                            drawRoundRect(Palette.Raised, Offset(a, 0f), Size(b - a, h), r)
                            if (thumbs.isNotEmpty()) {
                                val img = thumbs.first().second
                                val tw = (h * img.width / img.height.coerceAtLeast(1)).coerceIn(24.dp.toPx(), 90.dp.toPx())
                                var xx = a + (max(0f, -a) / tw).toInt() * tw
                                while (xx < min(b, w)) {
                                    val t = (viewStart + (xx + tw / 2) * mpp).toLong()
                                    val near = thumbs.minByOrNull { abs(it.first - t) }!!.second
                                    drawImage(near, srcOffset = IntOffset.Zero, srcSize = IntSize(near.width, near.height),
                                        dstOffset = IntOffset(xx.toInt(), 0), dstSize = IntSize(tw.toInt() + 1, h.toInt()))
                                    xx += tw
                                }
                            }
                            drawGaps(gaps, w, h) { xOf(it) }
                            val xs = xOf(trimS); val xe = xOf(trimE)
                            if (xs > a) drawRect(Color(0xAA000000), Offset(a, 0f), Size(xs - a, h))
                            if (xe < b) drawRect(Color(0xAA000000), Offset(xe, 0f), Size(b - xe, h))
                        }
                        trimFrame(xOf(trimS), xOf(trimE), h)
                    }
                }
                // ---------- áudio (onda) ----------
                TrackRow(Ph.Waveform, if (hasVideo) 34.dp else 52.dp, iconW) {
                    Canvas(Modifier.fillMaxSize().blockInput(Track.Audio, { null }, { _, _ -> 0 }, { false to 0f })) {
                        val w = size.width; val h = size.height
                        val a = xOf(0); val b = xOf(dur)
                        drawRoundRect(Color(0xFF1E2A2A), Offset(a, 0f), Size(b - a, h), CornerRadius(6.dp.toPx()))
                        val p = peaks
                        if (p != null && p.isNotEmpty()) {
                            // barras presas ao tempo (não ao pixel): ao rolar, elas andam junto com o
                            // conteúdo em vez de trocar de altura a cada quadro (sem tremer)
                            val stepMs = (3.dp.toPx() * mpp).let { st -> listOf(10f, 20f, 40f, 80f, 160f, 320f, 640f, 1280f, 2560f).firstOrNull { it >= st } ?: st }
                            val binMs = dur.toFloat() / p.size
                            var t = (floor(viewStart / stepMs) * stepMs)
                            val tEnd = viewStart + w * mpp
                            while (t <= tEnd && t <= dur) {
                                val i0 = (t / binMs).toInt().coerceIn(0, p.size - 1)
                                val i1 = ((t + stepMs) / binMs).toInt().coerceIn(i0, p.size - 1)
                                var v = 0f
                                for (i in i0..i1) v = max(v, p[i])
                                val x = xOf(t.toLong())
                                val bh = (v.coerceIn(0f, 1f) * h * 0.85f).coerceAtLeast(1.5f)
                                drawLine(Color(0xFF6EE7C8), Offset(x, h / 2 - bh / 2), Offset(x, h / 2 + bh / 2), 1.8.dp.toPx())
                                t += stepMs
                            }
                        }
                        drawGaps(gaps, w, h) { xOf(it) }
                        if (!hasVideo) trimFrame(xOf(trimS), xOf(trimE), h)
                    }
                }

                // ---------- câmera: uma camada por efeito sobreposto ----------
                if (hasVideo) TrackRow(Ph.Sparkle, (38 * laneCount + 4).dp, iconW) {
                    Canvas(
                        Modifier.fillMaxSize().blockInput(
                            Track.Camera,
                            { o -> val f = fxNow; val ln = lanesNow; f.indices.lastOrNull { k -> val l = ln.getOrElse(k) { 0 }; o.y >= l * lanePx && o.y < (l + 1) * lanePx && o.x >= gx(f[k].atMs) - 6f && o.x <= max(gx(f[k].endMs), gx(f[k].atMs) + 24f) + 6f } },
                            { k, o -> val f = fxNow; if (k !in f.indices) 0 else partAt(o, gx(f[k].atMs), gx(f[k].endMs), lanesNow.getOrElse(k) { 0 } * lanePx, lanePx, true, grabPx) },
                            { fxNow.isEmpty() to hintWidth(label, "+ Efeito de câmera", dens.density) },
                        ),
                    ) {
                        val w = size.width
                        if (fx.isEmpty()) { addHint("+ Efeito de câmera", lanePx, label); return@Canvas }
                        fx.forEachIndexed { k, f ->
                            val top = lanes[k] * lanePx + 3.dp.toPx()
                            val bh = lanePx - 6.dp.toPx()
                            val a = xOf(f.atMs); val b = max(xOf(f.endMs), a + 8.dp.toPx())
                            if (b < 0 || a > w) return@forEachIndexed
                            val on = selected?.track == Track.Camera && selected.index == k
                            val col = fxColor(f.move)
                            drawRoundRect(col.copy(alpha = 0.28f), Offset(a, top), Size(b - a, bh), CornerRadius(6.dp.toPx()))
                            val path = Path()
                            val n = 40
                            for (i in 0..n) {
                                val lv = fxLevel(f, f.durMs * i / n.toFloat())
                                val px = a + (b - a) * i / n
                                val py = top + bh - bh * 0.85f * lv
                                if (i == 0) { path.moveTo(px, top + bh); path.lineTo(px, py) } else path.lineTo(px, py)
                            }
                            path.lineTo(b, top + bh); path.close()
                            drawPath(path, col.copy(alpha = 0.45f))
                            label.textSize = 11.dp.toPx(); label.color = Palette.Text.toArgb(); label.isFakeBoldText = true
                            drawBlockLabel("${f.move.label} ${fxShort(f)}", a, b, top, bh, label)
                            if (on) selectedFrame(a, b, top, bh, true)
                        }
                    }
                }

                // ---------- legendas, sons, música ----------
                val blocksRow: @Composable (ImageVector, Track, List<TrackBlock>, String) -> Unit = { icon, track, list, hint ->
                    val listNow by rememberUpdatedState(list)
                    val rowPx = with(dens) { 34.dp.toPx() }
                    TrackRow(icon, 34.dp, iconW) {
                        Canvas(
                            Modifier.fillMaxSize().blockInput(
                                track,
                                { o -> val l = listNow; l.indices.lastOrNull { k -> o.x >= gx(l[k].startMs) - 4f && o.x <= max(gx(l[k].endMs), gx(l[k].startMs) + 20f) + 4f } },
                                { k, o -> val l = listNow; if (k !in l.indices) 0 else partAt(o, gx(l[k].startMs), gx(l[k].endMs), 0f, rowPx, l[k].endEdge, grabPx) },
                                { listNow.isEmpty() to hintWidth(label, hint, dens.density) },
                            ),
                        ) {
                            val w = size.width; val h = size.height
                            if (list.isEmpty()) { addHint(hint, h, label); return@Canvas }
                            list.forEachIndexed { k, bl ->
                                val a = xOf(bl.startMs); val b = max(xOf(bl.endMs), a + 6.dp.toPx())
                                if (b < 0 || a > w) return@forEachIndexed
                                val top = 3.dp.toPx(); val bh = h - 6.dp.toPx()
                                drawRoundRect(bl.color.copy(alpha = 0.32f), Offset(a, top), Size(b - a, bh), CornerRadius(5.dp.toPx()))
                                drawRoundRect(bl.color.copy(alpha = 0.7f), Offset(a, top), Size(b - a, bh), CornerRadius(5.dp.toPx()), style = Stroke(1.dp.toPx()))
                                bl.markMs?.let { m -> val mx = xOf(m); if (mx in a..b) drawLine(bl.color, Offset(mx, top), Offset(mx, top + bh * 0.4f), 2.dp.toPx()) }
                                label.textSize = 11.dp.toPx(); label.color = Palette.Text.toArgb(); label.isFakeBoldText = false
                                drawBlockLabel(bl.label, a, b, top, bh, label)
                                if (selected?.track == track && selected.index == k) selectedFrame(a, b, top, bh, bl.endEdge)
                            }
                        }
                    }
                }
                blocksRow(Ph.Subtitles, Track.Captions, captions, "+ Gerar legendas")
                blocksRow(Ph.SpeakerSimpleHigh, Track.Sounds, sounds, "+ Efeito sonoro")
                blocksRow(Ph.MusicNotes, Track.Music, listOfNotNull(music), "+ Música de fundo")
                Box(Modifier.height(80.dp))
            }
            // agulha (pode ser puxada) sobre todas as faixas
            Canvas(Modifier.fillMaxSize().padding(start = iconW)) {
                val x = xOf(pos)
                if (x in -2f..size.width + 2f) {
                    drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                }
            }
        }
    }
    // cabeça da agulha na régua (fica por cima de tudo, fácil de pegar)
}

/** Uma faixa: ícone fixo numa coluna à esquerda, o tempo começa logo ao lado. */
@Composable
private fun TrackRow(icon: ImageVector, height: Dp, iconW: Dp, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().height(height).padding(vertical = 2.dp)) {
        Box(Modifier.width(iconW).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF1A1A1D)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Palette.TextDim, modifier = Modifier.size(15.dp))
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) { content() }
    }
}

/** Moldura branca do trecho usado, com alças nas pontas (arrastar = cortar começo e fim). */
private fun DrawScope.trimFrame(xs: Float, xe: Float, h: Float) {
    val r = CornerRadius(6.dp.toPx())
    drawRoundRect(Color.White, Offset(xs, 0f), Size(xe - xs, h), r, style = Stroke(2.dp.toPx()))
    for ((hx, left) in listOf(xs to true, xe to false)) {
        val gx = if (left) hx else hx - 10.dp.toPx()
        drawRoundRect(Color.White, Offset(gx, 0f), Size(10.dp.toPx(), h), CornerRadius(4.dp.toPx()))
        drawLine(Palette.Bg, Offset(gx + 5.dp.toPx(), h * 0.35f), Offset(gx + 5.dp.toPx(), h * 0.65f), 2.dp.toPx())
    }
}

private fun hintWidth(p: Paint, text: String, density: Float): Float {
    p.textSize = 11f * density
    return 8f * density + p.measureText(text) + 20f * density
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

/** Faixa vazia: convite para adicionar, no começo da faixa. */
private fun DrawScope.addHint(text: String, h: Float, p: Paint) {
    p.textSize = 11.dp.toPx(); p.color = Palette.TextFaint.toArgb(); p.isFakeBoldText = false
    val tw = p.measureText(text)
    val x = 8.dp.toPx()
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
