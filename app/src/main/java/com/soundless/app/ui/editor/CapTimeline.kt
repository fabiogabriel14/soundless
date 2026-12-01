package com.soundless.app.ui.editor

import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soundless.app.core.CutMark
import com.soundless.app.core.Montage
import com.soundless.app.core.MontageClip
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Eixo da linha do tempo: os trechos que ficam de cada clipe, um depois do outro (as pontas
 * aparadas não aparecem, como num editor de vídeo). Converte entre o tempo do arquivo
 * montado e a posição na linha do tempo.
 */
class ClipAxis(val segs: List<Seg>) {
    data class Seg(val clip: MontageClip, val fileStart: Long, val fileEnd: Long, val axisStart: Long) {
        val len get() = fileEnd - fileStart
        val axisEnd get() = axisStart + len
    }

    val total: Long = segs.lastOrNull()?.axisEnd ?: 0L

    fun toAxis(fileMs: Long): Long {
        for (s in segs) {
            if (fileMs < s.fileStart) return s.axisStart
            if (fileMs <= s.fileEnd) return s.axisStart + (fileMs - s.fileStart)
        }
        return total
    }

    fun toFile(axisMs: Long): Long {
        val s = segs.firstOrNull { axisMs < it.axisEnd } ?: segs.lastOrNull() ?: return 0L
        return s.fileStart + (axisMs - s.axisStart).coerceIn(0, s.len)
    }

    fun segAt(axisMs: Long): Seg? = segs.firstOrNull { axisMs >= it.axisStart && axisMs < it.axisEnd }

    companion object {
        fun of(m: Montage, override: MontageClip? = null): ClipAxis {
            var a = 0L
            return ClipAxis(
                m.visible.map { p ->
                    val c = if (override != null && override.id == p.clip.id) override else p.clip
                    val fs = p.atMs + c.inMs - c.srcStart
                    val fe = p.atMs + c.outMs - c.srcStart
                    Seg(c, fs, fe, a).also { a += fe - fs }
                },
            )
        }
    }
}

/** Partes da linha do tempo que respondem a toque. */
private enum class Lane { Ruler, Video, Audio, Subs, Music }

/**
 * Linha do tempo no estilo dos editores de vídeo do celular: o cursor fica parado no meio
 * e o vídeo corre por baixo. Arraste para andar, pince para aproximar, toque num clipe para
 * selecionar (aparece com alças para aparar), segure para mudar a ordem. Embaixo, o áudio,
 * as legendas e a música do projeto, alinhados ao vídeo.
 */
@Composable
fun CapTimeline(
    mt: Montage,
    positionMs: Long,
    peaks: FloatArray?,
    fileDurationMs: Long,
    doc: SubtitleDoc?,
    musicName: String?,
    cuts: List<CutMark>,
    selected: String?,
    hasTransition: Boolean,
    onSeek: (Long) -> Unit,
    onScrubStart: () -> Unit,
    onSelect: (String?) -> Unit,
    onTrim: (String, Long, Long) -> Unit,
    onTrimPreview: (Long) -> Unit,
    onToggleCut: (CutMark) -> Unit,
    onTransition: () -> Unit,
    onAddClip: (() -> Unit)?,
    onReorder: (String) -> Unit,
    onSubtitles: () -> Unit,
    onMusic: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val ctx = LocalContext.current
    val measurer = rememberTextMeasurer()

    // aparar ao vivo: o clipe selecionado com as pontas que estão sendo arrastadas
    var dragClip by remember { mutableStateOf<MontageClip?>(null) }
    val axis = remember(mt, dragClip) { ClipAxis.of(mt, dragClip) }
    val axisNow by rememberUpdatedState(axis)

    // zoom: pixels por segundo
    var pxPerSec by remember { mutableFloatStateOf(with(density) { 44.dp.toPx() }) }
    val minPps = with(density) { 6.dp.toPx() }
    val maxPps = with(density) { 600.dp.toPx() }

    // cursor: enquanto o dedo arrasta, a linha do tempo manda; senão, segue o vídeo
    var userMs by remember { mutableFloatStateOf(-1f) }
    val scroll = rememberScrollableState { d ->
        val ax = axisNow
        val cur = if (userMs >= 0f) userMs else ax.toAxis(positionMs).toFloat()
        val next = (cur - d / pxPerSec * 1000f).coerceIn(0f, ax.total.toFloat())
        if (userMs < 0f) onScrubStart()
        userMs = next
        onSeek(ax.toFile(next.toLong()))
        d
    }
    LaunchedEffect(scroll.isScrollInProgress) { if (!scroll.isScrollInProgress) userMs = -1f }
    val head = if (userMs >= 0f) userMs else axis.toAxis(positionMs).toFloat()
    // os gestos leem sempre o cursor e o zoom atuais
    val headNow by rememberUpdatedState(head)
    val ppsNow by rememberUpdatedState(pxPerSec)

    val handleW = with(density) { 14.dp.toPx() }
    val r6 = with(density) { 6.dp.toPx() }

    // miniaturas
    val thumbs = remember { mutableStateMapOf<String, ImageBitmap>() }
    val loader = remember { ThumbLoader(ctx) }
    DisposableEffect(Unit) { onDispose { loader.close() } }

    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val w = with(density) { maxWidth.toPx() }
        // trilhas cabem na altura que houver: a de vídeo cresce até 60 dp; em tela baixa, some a da música e depois a do áudio
        val hAll = with(density) { maxHeight.toPx() }
        val dp1 = with(density) { 1.dp.toPx() }
        val rulerH = 18 * dp1
        val gap = 4 * dp1
        val laneH = 20 * dp1
        var audioH = 22 * dp1
        var showMusic = true
        var showAudio = true
        var videoH = hAll - rulerH - (gap + audioH) - (gap + laneH) - (gap + laneH) - 2 * dp1
        if (videoH < 40 * dp1) { showMusic = false; videoH += gap + laneH }
        if (videoH < 40 * dp1) { showAudio = false; videoH += gap + audioH; audioH = 0f }
        videoH = videoH.coerceIn(30 * dp1, 60 * dp1)
        val yVideo = rulerH
        val yAudio = yVideo + videoH + gap
        val ySubs = if (showAudio) yAudio + audioH + gap else yAudio
        val yMusic = if (showMusic) ySubs + laneH + gap else Float.MAX_VALUE
        val center = w / 2f
        val pps = pxPerSec
        fun x(axisMs: Float) = center + (axisMs - head) / 1000f * pps
        fun axisAt(px: Float) = head + (px - center) / pps * 1000f
        fun gx(axisMs: Float) = center + (axisMs - headNow) / 1000f * ppsNow
        fun gAxis(px: Float) = headNow + (px - center) / ppsNow * 1000f
        val tileW = videoH * 0.78f
        val tileMs = tileW / pps * 1000f

        // quadros visíveis que ainda faltam
        val wanted = remember(axis, (head / max(tileMs, 1f)).toInt(), pps.toInt() / 8, w.toInt()) {
            val out = mutableListOf<Pair<String, Long>>()
            val a0 = axisAt(-tileW * 2); val a1 = axisAt(w + tileW * 2)
            for (s in axis.segs) {
                if (s.axisEnd < a0 || s.axisStart > a1) continue
                val n = ceil(s.len / tileMs).toInt().coerceAtLeast(1)
                for (k in 0 until n) {
                    val ta = s.axisStart + k * tileMs
                    if (ta + tileMs < a0 || ta > a1) continue
                    val src = s.clip.inMs + (k * tileMs + tileMs / 2).toLong().coerceAtMost(s.len)
                    out += s.clip.uri to ThumbLoader.bucket(src)
                }
            }
            out.distinct()
        }
        LaunchedEffect(wanted) {
            for ((uri, ms) in wanted) {
                val key = "$uri@$ms"
                if (thumbs.containsKey(key)) continue
                loader.load(uri, ms)?.let { thumbs[key] = it }
            }
        }

        val selClip = selected
        val handleHit = with(density) { 24.dp.toPx() }
        Canvas(
            Modifier.fillMaxSize()
                // pinça (zoom) e alças de aparar: pegam o toque antes da rolagem
                .pointerInput(selClip, mt, videoH) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val ax = axisNow
                        val seg = ax.segs.firstOrNull { it.clip.id == selClip }
                        val onVideo = down.position.y in yVideo..(yVideo + videoH)
                        val which = if (seg != null && onVideo) {
                            val xl = gx(seg.axisStart.toFloat()); val xr = gx(seg.axisEnd.toFloat())
                            when {
                                abs(down.position.x - xl) < handleHit -> 1
                                abs(down.position.x - xr) < handleHit -> 2
                                else -> 0
                            }
                        } else 0
                        if (which != 0 && seg != null) {
                            down.consume()
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            var c = seg.clip
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                val dMs = ((ch.position.x - ch.previousPosition.x) / ppsNow * 1000f).toLong()
                                c = if (which == 1) c.copy(inMs = (c.inMs + dMs).coerceIn(c.srcStart, c.outMs - 300))
                                else c.copy(outMs = (c.outMs + dMs).coerceIn(c.inMs + 300, c.srcEnd))
                                dragClip = c
                                val p = mt.placed.first { it.clip.id == c.id }
                                onTrimPreview(p.atMs + (if (which == 1) c.inMs else c.outMs - 40) - c.srcStart)
                                ch.consume()
                            }
                            dragClip?.let { onTrim(it.id, it.inMs, it.outMs) }
                            dragClip = null
                            return@awaitEachGesture
                        }
                        // dois dedos: zoom
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            if (ev.changes.none { it.pressed }) break
                            if (ev.changes.count { it.pressed } >= 2) {
                                val z = ev.calculateZoom()
                                if (z != 1f) pxPerSec = (pxPerSec * z).coerceIn(minPps, maxPps)
                                ev.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
                .scrollable(scroll, Orientation.Horizontal)
                .pointerInput(mt, selClip, hasTransition, cuts, onAddClip != null, videoH, showAudio, showMusic) {
                    detectTapGestures(
                        onTap = { o ->
                            val ax = axisNow
                            val lane = when {
                                o.y < yVideo -> Lane.Ruler
                                o.y < yVideo + videoH + gap / 2 -> Lane.Video
                                showAudio && o.y < yAudio + audioH + gap / 2 -> Lane.Audio
                                o.y < ySubs + laneH + gap / 2 -> Lane.Subs
                                else -> if (showMusic) Lane.Music else Lane.Subs
                            }
                            val a = gAxis(o.x)
                            when (lane) {
                                Lane.Ruler -> onSeek(ax.toFile(a.toLong().coerceIn(0, ax.total)))
                                Lane.Video -> {
                                    // "+" fixo na borda direita
                                    if (onAddClip != null && o.x > w - with(density) { 52.dp.toPx() }) { onAddClip(); return@detectTapGestures }
                                    // botão de transição na emenda
                                    val tol = with(density) { 16.dp.toPx() }
                                    if (ax.segs.size > 1 && ax.segs.drop(1).any { abs(gx(it.axisStart.toFloat()) - o.x) < tol }) { onTransition(); return@detectTapGestures }
                                    // corte automático: manter / voltar a cortar
                                    val f = ax.toFile(a.toLong())
                                    val mark = cuts.firstOrNull { f in it.range && ax.toAxis(it.range.first) <= a && a <= ax.toAxis(it.range.last) }
                                    if (mark != null) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onToggleCut(mark); return@detectTapGestures }
                                    val s = ax.segAt(a.toLong())
                                    onSelect(if (s == null || s.clip.id == selClip) null else s.clip.id)
                                }
                                Lane.Audio -> onSelect(null)
                                Lane.Subs -> onSubtitles()
                                Lane.Music -> onMusic()
                            }
                        },
                        onLongPress = { o ->
                            if (o.y in yVideo..(yVideo + videoH) && axisNow.segs.size > 1) {
                                axisNow.segAt(gAxis(o.x).toLong())?.let { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onReorder(it.clip.id) }
                            }
                        },
                    )
                },
        ) {
            val a0 = axisAt(0f); val a1 = axisAt(size.width)
            val total = axis.total.toFloat()

            // ---- régua: tempos a cada N segundos, pontinhos entre eles
            val stepSec = listOf(1, 2, 5, 10, 15, 30, 60, 120).firstOrNull { it * pps >= with(density) { 64.dp.toPx() } } ?: 300
            val first = floor(max(a0, 0f) / 1000f / stepSec).toInt()
            val last = ceil(min(a1, total) / 1000f / stepSec).toInt()
            for (k in first..last) {
                val t = k * stepSec * 1000f
                if (t > total + 1) break
                val tx = x(t)
                val label = measurer.measure(fmtTime(t.toLong()), TextStyle(fontSize = 9.5.sp, color = Palette.TextFaint, fontFamily = Type.Value.fontFamily))
                drawText(label, topLeft = Offset(tx - label.size.width / 2f, 1f))
                // pontinho no meio do intervalo
                val mid = x(t + stepSec * 500f)
                if (t + stepSec * 500f < total) drawCircle(Palette.TextFaint.copy(alpha = 0.7f), 1.3.dp.toPx(), Offset(mid, label.size.height / 2f + 1f))
            }

            // ---- trilha de vídeo: cada clipe com a tira de quadros
            val junctionGap = 2.dp.toPx()
            for ((i, s) in axis.segs.withIndex()) {
                val l = x(s.axisStart.toFloat()) + if (i > 0) junctionGap / 2 else 0f
                val r = x(s.axisEnd.toFloat()) - if (i < axis.segs.lastIndex) junctionGap / 2 else 0f
                if (r < 0f || l > size.width) continue
                val rect = RoundRect(l, yVideo, r, yVideo + videoH, CornerRadius(r6))
                val path = Path().apply { addRoundRect(rect) }
                clipPath(path) {
                    drawRect(Palette.RaisedSolid, Offset(l, yVideo), Size(r - l, videoH))
                    val n = ceil(s.len / tileMs).toInt().coerceAtLeast(1)
                    for (k in 0 until n) {
                        val tl = x(s.axisStart + k * tileMs)
                        if (tl > size.width || tl + tileW < 0f) continue
                        val src = s.clip.inMs + (k * tileMs + tileMs / 2).toLong().coerceAtMost(s.len)
                        val img = thumbs["${s.clip.uri}@${ThumbLoader.bucket(src)}"] ?: continue
                        // recorte central quadrado-ish do quadro
                        val sw = img.width; val sh = img.height
                        val want = tileW / videoH
                        val cw: Int; val chh: Int
                        if (sw.toFloat() / sh > want) { chh = sh; cw = (sh * want).toInt().coerceAtLeast(1) } else { cw = sw; chh = (sw / want).toInt().coerceAtLeast(1) }
                        drawImage(
                            img, IntOffset((sw - cw) / 2, (sh - chh) / 2), IntSize(cw, chh),
                            IntOffset(tl.toInt(), yVideo.toInt()), IntSize(ceil(tileW).toInt() + 1, videoH.toInt()),
                        )
                    }
                    // cortes automáticos (pausas, vícios) dentro do clipe
                    for (m in cuts) {
                        if (m.range.last < s.fileStart || m.range.first > s.fileEnd) continue
                        val cl = x(s.axisStart + (max(m.range.first, s.fileStart) - s.fileStart).toFloat())
                        val cr = x(s.axisStart + (min(m.range.last, s.fileEnd) - s.fileStart).toFloat())
                        val cw = max(cr - cl, 2.dp.toPx())
                        if (m.restored) {
                            drawRect(Palette.Signal.copy(alpha = 0.16f), Offset(cl, yVideo), Size(cw, videoH))
                            drawRect(Palette.Signal, Offset(cl, yVideo + 1f), Size(cw, videoH - 2f), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
                        } else {
                            drawRect(Color.Black.copy(alpha = 0.55f), Offset(cl, yVideo), Size(cw, videoH))
                            drawRect(Palette.Danger.copy(alpha = 0.35f), Offset(cl, yVideo), Size(cw, videoH))
                            drawLine(Palette.Danger, Offset(cl, yVideo + videoH - 1.5.dp.toPx()), Offset(cl + cw, yVideo + videoH - 1.5.dp.toPx()), 3.dp.toPx())
                        }
                    }
                }
                // selecionado: moldura branca com alças grossas e a duração
                if (s.clip.id == selected) {
                    drawRoundRect(Color.White, Offset(l, yVideo), Size(r - l, videoH), CornerRadius(r6), style = Stroke(2.dp.toPx()))
                    for (hx in listOf(l, r - handleW)) {
                        drawRoundRect(Color.White, Offset(hx, yVideo), Size(handleW, videoH), CornerRadius(r6))
                        val gx = hx + handleW / 2
                        drawLine(Palette.Bg, Offset(gx, yVideo + videoH * 0.36f), Offset(gx, yVideo + videoH * 0.64f), 2.dp.toPx())
                    }
                    val dur = measurer.measure(secsLabel(s.len), TextStyle(fontSize = 10.sp, color = Color.White, fontFamily = Type.Value.fontFamily))
                    val bx = l + handleW + 4.dp.toPx()
                    drawRoundRect(Color.Black.copy(alpha = 0.6f), Offset(bx, yVideo + 4.dp.toPx()), Size(dur.size.width + 8.dp.toPx(), dur.size.height + 2.dp.toPx()), CornerRadius(4.dp.toPx()))
                    drawText(dur, topLeft = Offset(bx + 4.dp.toPx(), yVideo + 5.dp.toPx()))
                }
            }
            // emendas: quadradinho branco da transição
            for (s in axis.segs.drop(1)) {
                val jx = x(s.axisStart.toFloat())
                if (jx < -20f || jx > size.width + 20f) continue
                val q = 18.dp.toPx()
                val top = yVideo + videoH / 2 - q / 2
                drawRoundRect(if (hasTransition) Palette.Signal else Color.White, Offset(jx - q / 2, top), Size(q, q), CornerRadius(4.dp.toPx()))
                // ícone: dois triângulos se encontrando
                val cy = top + q / 2
                val k = 4.dp.toPx()
                drawPath(Path().apply { moveTo(jx - k - 1f, cy - k); lineTo(jx - 1f, cy); lineTo(jx - k - 1f, cy + k); close() }, Palette.Bg)
                drawPath(Path().apply { moveTo(jx + k + 1f, cy - k); lineTo(jx + 1f, cy); lineTo(jx + k + 1f, cy + k); close() }, Palette.Bg)
            }

            // ---- áudio do vídeo: forma de onda alinhada aos clipes
            if (showAudio && peaks != null && peaks.size > 1 && fileDurationMs > 0) {
                val bar = 2.dp.toPx(); val step = 3.dp.toPx()
                var px = max(0f, x(0f))
                val end = min(size.width, x(total))
                val mid = yAudio + audioH / 2
                drawRoundRect(Palette.Panel, Offset(x(0f), yAudio), Size(x(total) - x(0f), audioH), CornerRadius(r6))
                while (px < end) {
                    val fa = axis.toFile(axisAt(px).toLong()); val fb = axis.toFile(axisAt(px + step).toLong())
                    val ia = (fa * peaks.size / fileDurationMs).toInt().coerceIn(0, peaks.size - 1)
                    val ib = max(ia + 1, (fb * peaks.size / fileDurationMs).toInt()).coerceAtMost(peaks.size)
                    var m = 0f
                    for (q in ia until ib) if (peaks[q] > m) m = peaks[q]
                    val amp = if (m <= 1e-4f) 0.04f else (((20f * kotlin.math.log10(m)) + 40f) / 40f).coerceIn(0.04f, 1f)
                    val bh = amp * audioH * 0.8f
                    drawRoundRect(Palette.Raw.copy(alpha = 0.9f), Offset(px, mid - bh / 2), Size(bar, bh), CornerRadius(bar / 2))
                    px += step
                }
            }

            // ---- legendas: um bloco por frase
            val chipStyle = TextStyle(fontSize = 10.5.sp, color = Palette.Bg, fontFamily = Type.Label.fontFamily)
            if (doc != null && doc.words.isNotEmpty()) {
                val cues = doc.cues()
                for (cue in cues) {
                    val la = axis.toAxis(cue.startMs).toFloat(); val ra = axis.toAxis(cue.endMs).toFloat()
                    if (ra <= la) continue
                    val l = x(la) + 1f; val r = x(ra) - 1f
                    if (r < 0f || l > size.width) continue
                    drawRoundRect(Palette.Signal, Offset(l, ySubs), Size(r - l, laneH), CornerRadius(4.dp.toPx()))
                    val txt = cue.wordIdx.joinToString(" ") { doc.words[it].text.trim() }
                    val maxW = (r - l - 8.dp.toPx()).toInt()
                    if (maxW > 12) {
                        val t = measurer.measure(txt, chipStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = maxW))
                        drawText(t, topLeft = Offset(l + 4.dp.toPx(), ySubs + (laneH - t.size.height) / 2))
                    }
                }
            } else {
                placeholder(measurer, "+  Gerar legendas", x(0f), ySubs, laneH)
            }

            // ---- música
            if (!showMusic) Unit else if (musicName != null) {
                val l = max(x(0f), -10f); val r = min(x(total), size.width + 10f)
                drawRoundRect(Palette.Ok.copy(alpha = 0.85f), Offset(l, yMusic), Size(r - l, laneH), CornerRadius(4.dp.toPx()))
                val t = measurer.measure("♪  $musicName", chipStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = max(20, (r - l - 12.dp.toPx()).toInt())))
                drawText(t, topLeft = Offset(max(l, 0f) + 6.dp.toPx(), yMusic + (laneH - t.size.height) / 2))
            } else {
                placeholder(measurer, "+  Adicionar música", x(0f), yMusic, laneH)
            }

            // ---- cursor fixo no meio
            drawLine(Color.White, Offset(center, 0f), Offset(center, size.height), 2.dp.toPx())
            drawCircle(Color.White, 3.dp.toPx(), Offset(center, 2.dp.toPx()))

            // ---- "+" fixo na borda direita (adicionar clipe)
            if (onAddClip != null) {
                val q = 34.dp.toPx()
                val bx = size.width - q - 8.dp.toPx()
                val by = yVideo + (videoH - q) / 2
                drawRoundRect(Color.Black.copy(alpha = 0.35f), Offset(bx - 3.dp.toPx(), by - 3.dp.toPx()), Size(q + 6.dp.toPx(), q + 6.dp.toPx()), CornerRadius(9.dp.toPx()))
                drawRoundRect(Color.White, Offset(bx, by), Size(q, q), CornerRadius(7.dp.toPx()))
                val cx = bx + q / 2; val cy = by + q / 2; val k = 7.dp.toPx()
                drawLine(Palette.Bg, Offset(cx - k, cy), Offset(cx + k, cy), 2.2.dp.toPx())
                drawLine(Palette.Bg, Offset(cx, cy - k), Offset(cx, cy + k), 2.2.dp.toPx())
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.placeholder(
    measurer: androidx.compose.ui.text.TextMeasurer, text: String, x0: Float, y: Float, h: Float,
) {
    val t = measurer.measure(text, TextStyle(fontSize = 11.sp, color = Palette.TextDim, fontFamily = Type.Label.fontFamily))
    val w = t.size.width + 20.dp.toPx()
    drawRoundRect(Palette.Panel, Offset(x0, y), Size(w, h), CornerRadius(4.dp.toPx()))
    drawRoundRect(Palette.LineStrong, Offset(x0, y), Size(w, h), CornerRadius(4.dp.toPx()), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
    drawText(t, topLeft = Offset(x0 + 10.dp.toPx(), y + (h - t.size.height) / 2))
}

fun secsLabel(ms: Long): String = if (ms >= 60_000) fmtTime(ms) else String.format(Locale.US, "%.1fs", ms / 1000f)

/**
 * Carrega quadros dos clipes para a tira da linha do tempo, reaproveitando um leitor por
 * arquivo (abrir o arquivo a cada quadro deixaria a rolagem lenta).
 */
class ThumbLoader(private val context: android.content.Context) {
    private val readers = HashMap<String, android.media.MediaMetadataRetriever>()

    suspend fun load(uri: String, ms: Long): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "$uri@$ms"
        cache.get(key)?.let { return@withContext it }
        val r = synchronized(readers) {
            readers.getOrPut(uri) { android.media.MediaMetadataRetriever().apply { runCatching { setDataSource(context, Uri.parse(uri)) } } }
        }
        val bmp: Bitmap? = runCatching {
            synchronized(r) {
                r.getScaledFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 200, 200)
            }
        }.getOrNull()
        bmp?.let { f ->
            val s = 120f / max(f.width, f.height)
            val small = if (s < 1f) Bitmap.createScaledBitmap(f, (f.width * s).toInt().coerceAtLeast(1), (f.height * s).toInt().coerceAtLeast(1), true).also { if (it !== f) f.recycle() } else f
            small.asImageBitmap().also { cache.put(key, it) }
        }
    }

    fun close() {
        synchronized(readers) { readers.values.forEach { runCatching { it.release() } }; readers.clear() }
    }

    companion object {
        private val cache = LruCache<String, ImageBitmap>(260)
        /** Quadros a cada 250 ms: o mesmo quadro serve para vários níveis de zoom. */
        fun bucket(ms: Long) = (ms / 250) * 250 + 125
    }
}
