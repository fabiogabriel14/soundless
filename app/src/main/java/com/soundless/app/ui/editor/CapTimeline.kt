package com.soundless.app.ui.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soundless.app.core.HookTitle
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.core.Transition
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Um bloco da linha do tempo: o que fica de um clipe entre dois cortes (tempo do arquivo montado). */
data class Piece(
    val clipId: String,
    val uri: String,
    /** Onde o clipe começa/termina no arquivo e em que ponto do original ele começa. */
    val clipAt: Long,
    val srcStart: Long,
    val clipEnd: Long,
    val range: LongRange,
) {
    fun src(fileMs: Long) = srcStart + (fileMs - clipAt)
}

/** O que está selecionado na linha do tempo. */
sealed interface TimelineSel {
    /** Bloco de vídeo (identificado por um instante dentro dele). */
    data class Clip(val at: Long, val clipId: String) : TimelineSel
    /** Bloco de legenda: palavras [first]..[last]. */
    data class Cue(val first: Int, val last: Int) : TimelineSel
    data object Hook : TimelineSel
}

/**
 * Eixo = o vídeo final: só os trechos que ficam, um depois do outro (o que foi cortado não
 * aparece, como num editor de vídeo). Converte entre o tempo do arquivo e o do vídeo final.
 */
class OutAxis(val segs: List<Seg>) {
    data class Seg(val piece: Piece, val axisStart: Long) {
        val fileStart get() = piece.range.first
        val fileEnd get() = piece.range.last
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
        fun of(pieces: List<Piece>, override: Pair<Int, LongRange>? = null): OutAxis {
            var a = 0L
            return OutAxis(pieces.mapIndexed { i, p ->
                val q = if (override != null && override.first == i) p.copy(range = override.second) else p
                Seg(q, a).also { a += q.range.last - q.range.first }
            })
        }
    }
}

private enum class Lane { Ruler, Video, Audio, Subs, Hook, Music }

/**
 * Linha do tempo no jeito do CapCut: cursor parado no meio, o vídeo corre por baixo.
 * Arraste para andar; pince para aproximar; toque para selecionar; arraste as alças para
 * aparar ou trazer de volta o que foi cortado; segure um clipe e arraste para mudar a ordem.
 */
@Composable
fun CapTimeline(
    pieces: List<Piece>,
    positionMs: Long,
    peaks: FloatArray?,
    fileDurationMs: Long,
    doc: SubtitleDoc?,
    hook: HookTitle?,
    musicName: String?,
    junctionKinds: Map<String, Transition>,
    selected: TimelineSel?,
    reorderable: Boolean,
    onSeek: (Long) -> Unit,
    onScrubStart: () -> Unit,
    onSelect: (TimelineSel?) -> Unit,
    onPieceAdjust: (LongRange, LongRange) -> Unit,
    onPreview: (Long) -> Unit,
    onCueRange: (Int, Int, Long, Long) -> Unit,
    onHookTiming: (Long, Long) -> Unit,
    onJunction: (String) -> Unit,
    onAddClip: (() -> Unit)?,
    onMoveClip: (String, Int) -> Unit,
    onSubtitlesEmpty: () -> Unit,
    onMusic: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val ctx = LocalContext.current
    val measurer = rememberTextMeasurer()

    // aparar ao vivo: o bloco (índice) com as pontas novas
    var dragPiece by remember { mutableStateOf<Pair<Int, LongRange>?>(null) }
    val axis = remember(pieces, dragPiece) { OutAxis.of(pieces, dragPiece) }
    val axisNow by rememberUpdatedState(axis)
    val piecesNow by rememberUpdatedState(pieces)
    // legenda e título sendo arrastados (tempo do vídeo final)
    var dragCue by remember { mutableStateOf<Triple<Int, Long, Long>?>(null) }
    var dragHook by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    // clipe sendo levado para outro lugar: (id, posição do dedo no eixo)
    var moving by remember { mutableStateOf<Pair<String, Float>?>(null) }

    var pxPerSec by remember { mutableFloatStateOf(with(density) { 44.dp.toPx() }) }
    val minPps = with(density) { 4.dp.toPx() }
    val maxPps = with(density) { 600.dp.toPx() }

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
    val headNow by rememberUpdatedState(head)
    val ppsNow by rememberUpdatedState(pxPerSec)
    val selNow by rememberUpdatedState(selected)

    val thumbs = remember { mutableStateMapOf<String, ImageBitmap>() }
    val loader = remember { ThumbLoader(ctx.applicationContext) }
    DisposableEffect(Unit) { onDispose { loader.close() } }
    LaunchedEffect(loader) { loader.run { key, img -> thumbs[key] = img } }

    // blocos de legenda (palavras do documento inteiro, no eixo do vídeo final)
    val cues = remember(doc, axis) {
        doc?.takeIf { it.words.isNotEmpty() }?.cues()?.mapNotNull { c ->
            val a = axis.toAxis(doc.words[c.wordIdx.first()].startMs); val b = axis.toAxis(doc.words[c.wordIdx.last()].endMs)
            if (b - a < 40) null else Triple(c.wordIdx.first(), c.wordIdx.last(), a..b)
        }.orEmpty()
    }
    val cuesNow by rememberUpdatedState(cues)
    val hookNow by rememberUpdatedState(hook)

    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val w = with(density) { maxWidth.toPx() }
        val dp1 = with(density) { 1.dp.toPx() }
        // trilhas: a de vídeo cresce até 60 dp; sem espaço, somem a da música e depois a do áudio
        val hAll = with(density) { maxHeight.toPx() }
        val rulerH = 18 * dp1; val gap = 4 * dp1; val laneH = 20 * dp1
        var audioH = 22 * dp1
        val hasHook = hook != null && hook.text.isNotBlank()
        var showMusic = true; var showAudio = true
        var videoH = hAll - rulerH - (gap + audioH) - (gap + laneH) - (if (hasHook) gap + laneH else 0f) - (gap + laneH) - 2 * dp1
        if (videoH < 40 * dp1) { showMusic = false; videoH += gap + laneH }
        if (videoH < 40 * dp1) { showAudio = false; videoH += gap + audioH; audioH = 0f }
        videoH = videoH.coerceIn(30 * dp1, 60 * dp1)
        val yVideo = rulerH
        val yAudio = yVideo + videoH + gap
        val ySubs = if (showAudio) yAudio + audioH + gap else yAudio
        val yHook = ySubs + laneH + gap
        val yMusic = if (hasHook) yHook + laneH + gap else yHook
        val center = w / 2f
        val pps = pxPerSec
        fun x(a: Float) = center + (a - head) / 1000f * pps
        fun axisAt(px: Float) = head + (px - center) / pps * 1000f
        fun gx(a: Float) = center + (a - headNow) / 1000f * ppsNow
        fun gAxis(px: Float) = headNow + (px - center) / ppsNow * 1000f
        fun laneAt(y: Float): Lane = when {
            y < yVideo -> Lane.Ruler
            y < yVideo + videoH + gap / 2 -> Lane.Video
            showAudio && y < yAudio + audioH + gap / 2 -> Lane.Audio
            y < ySubs + laneH + gap / 2 -> Lane.Subs
            hasHook && y < yHook + laneH + gap / 2 -> Lane.Hook
            else -> if (showMusic) Lane.Music else Lane.Subs
        }
        val tileW = videoH * 0.78f
        val tileMs = tileW / pps * 1000f
        val bucketMs = ThumbLoader.bucketSize(tileMs)

        // quadros visíveis, do mais perto do cursor para o mais longe
        SideEffect {
            val out = ArrayList<Triple<String, Long, Float>>()
            val a0 = axisAt(-tileW * 3); val a1 = axisAt(w + tileW * 3)
            for (s in axis.segs) {
                if (s.axisEnd < a0 || s.axisStart > a1) continue
                val n = ceil(s.len / tileMs).toInt().coerceAtLeast(1)
                for (k in 0 until n) {
                    val ta = s.axisStart + k * tileMs
                    if (ta + tileMs < a0 || ta > a1) continue
                    val src = s.piece.src(s.fileStart + (k * tileMs + tileMs / 2).toLong().coerceAtMost(s.len))
                    out += Triple(s.piece.uri, ThumbLoader.bucket(src, bucketMs), abs(ta + tileMs / 2 - head))
                }
            }
            loader.want(out.sortedBy { it.third }.map { it.first to it.second }.distinct())
        }

        val handleHit = 24 * dp1
        Canvas(
            Modifier.fillMaxSize()
                // alças, segurar-e-arrastar e pinça: pegam o toque antes da rolagem
                .pointerInput(videoH, showAudio, showMusic, hasHook, reorderable) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val ax = axisNow
                        val lane = laneAt(down.position.y)
                        val sel = selNow
                        // 1) alças do que está selecionado
                        var handle = 0
                        var target: Any? = null
                        when {
                            sel is TimelineSel.Clip && lane == Lane.Video -> {
                                val i = ax.segs.indexOfFirst { sel.at in it.fileStart..it.fileEnd && it.piece.clipId == sel.clipId }
                                if (i >= 0) {
                                    val s = ax.segs[i]
                                    if (abs(down.position.x - gx(s.axisStart.toFloat())) < handleHit) { handle = 1; target = i }
                                    else if (abs(down.position.x - gx(s.axisEnd.toFloat())) < handleHit) { handle = 2; target = i }
                                }
                            }
                            sel is TimelineSel.Cue && lane == Lane.Subs -> {
                                val c = cuesNow.firstOrNull { it.first == sel.first }
                                if (c != null) {
                                    if (abs(down.position.x - gx(c.third.first.toFloat())) < handleHit) { handle = 1; target = c }
                                    else if (abs(down.position.x - gx(c.third.last.toFloat())) < handleHit) { handle = 2; target = c }
                                }
                            }
                            sel is TimelineSel.Hook && lane == Lane.Hook -> {
                                val h = hookNow
                                if (h != null) {
                                    if (abs(down.position.x - gx(h.startMs.toFloat())) < handleHit) { handle = 1; target = h }
                                    else if (abs(down.position.x - gx((h.startMs + h.durationMs).toFloat())) < handleHit) { handle = 2; target = h }
                                }
                            }
                        }
                        if (handle != 0) {
                            down.consume()
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            var acc = 0f
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                acc += ch.position.x - ch.previousPosition.x
                                ch.consume()
                                val dMs = (acc / ppsNow * 1000f).toLong()
                                when (val t = target) {
                                    is Int -> {
                                        val p = piecesNow[t]
                                        // limites: o próprio clipe, sem passar por cima do bloco vizinho do mesmo clipe
                                        val prev = piecesNow.getOrNull(t - 1)?.takeIf { it.clipId == p.clipId }
                                        val next = piecesNow.getOrNull(t + 1)?.takeIf { it.clipId == p.clipId }
                                        val lo = prev?.range?.last ?: p.clipAt
                                        val hi = next?.range?.first ?: p.clipEnd
                                        val r = if (handle == 1) (p.range.first + dMs).coerceIn(lo, p.range.last - 200)..p.range.last
                                        else p.range.first..(p.range.last + dMs).coerceIn(p.range.first + 200, hi)
                                        dragPiece = t to r
                                        onPreview(if (handle == 1) r.first else r.last - 40)
                                    }
                                    is Triple<*, *, *> -> {
                                        val r = t.third as LongRange
                                        val a = if (handle == 1) (r.first + dMs).coerceIn(0, r.last - 150) else r.first
                                        val b = if (handle == 2) (r.last + dMs).coerceIn(r.first + 150, axisNow.total) else r.last
                                        dragCue = Triple(t.first as Int, a, b)
                                        onPreview(axisNow.toFile(if (handle == 1) a else b - 40))
                                    }
                                    is HookTitle -> {
                                        val a = if (handle == 1) (t.startMs + dMs).coerceIn(0, t.startMs + t.durationMs - 500) else t.startMs
                                        val e = if (handle == 2) (t.startMs + t.durationMs + dMs).coerceIn(a + 500, axisNow.total.coerceAtLeast(a + 500)) else t.startMs + t.durationMs
                                        dragHook = a to (e - a)
                                        onPreview(axisNow.toFile(if (handle == 1) a else e - 40))
                                    }
                                }
                            }
                            dragPiece?.let { (i, r) -> onPieceAdjust(piecesNow[i].range, r) }
                            dragCue?.let { (first, a, b) -> cuesNow.firstOrNull { it.first == first }?.let { c -> onCueRange(c.first, c.second, axisNow.toFile(a), axisNow.toFile(b)) } }
                            dragHook?.let { (a, d) -> onHookTiming(a, d) }
                            dragPiece = null; dragCue = null; dragHook = null
                            return@awaitEachGesture
                        }
                        // 2) segurar: levar o clipe para outro lugar (ou o título para outro momento)
                        val slop = viewConfiguration.touchSlop
                        var released = false
                        val held = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            var moved = false
                            while (!moved && !released) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id }
                                if (ch == null || !ch.pressed || ev.changes.count { it.pressed } > 1) released = true
                                else if ((ch.position - down.position).getDistance() > slop) moved = true
                            }
                            true
                        } == null
                        if (held) {
                            val a0 = gAxis(down.position.x)
                            val seg = ax.segAt(a0.toLong())
                            val h = hookNow
                            if (lane == Lane.Video && reorderable && seg != null) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                val id = seg.piece.clipId
                                moving = id to a0
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    ch.consume()
                                    if (!ch.pressed) break
                                    moving = id to gAxis(ch.position.x)
                                }
                                val drop = moving?.second ?: a0
                                moving = null
                                onMoveClip(id, dropIndex(axisNow, id, drop))
                                return@awaitEachGesture
                            }
                            if (lane == Lane.Hook && h != null && a0 >= h.startMs && a0 <= h.startMs + h.durationMs) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSelect(TimelineSel.Hook)
                                var acc = 0f
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    ch.consume()
                                    if (!ch.pressed) break
                                    acc += ch.position.x - ch.previousPosition.x
                                    val st = (h.startMs + (acc / ppsNow * 1000f).toLong()).coerceIn(0, (axisNow.total - h.durationMs).coerceAtLeast(0))
                                    dragHook = st to h.durationMs
                                    onPreview(axisNow.toFile(st))
                                }
                                dragHook?.let { (a, d) -> onHookTiming(a, d) }
                                dragHook = null
                                return@awaitEachGesture
                            }
                            return@awaitEachGesture
                        }
                        if (released) return@awaitEachGesture
                        // 3) dois dedos: zoom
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
                .pointerInput(videoH, showAudio, showMusic, hasHook, onAddClip != null) {
                    detectTapGestures { o ->
                        val ax = axisNow
                        val a = gAxis(o.x)
                        when (laneAt(o.y)) {
                            Lane.Ruler -> onSeek(ax.toFile(a.toLong().coerceIn(0, ax.total)))
                            Lane.Video -> {
                                if (onAddClip != null && o.x > w - 52 * dp1) { onAddClip(); return@detectTapGestures }
                                // quadradinho de transição na emenda entre clipes
                                val tol = 16 * dp1
                                val j = ax.segs.withIndex().drop(1).firstOrNull { (i, s) -> s.piece.clipId != ax.segs[i - 1].piece.clipId && abs(gx(s.axisStart.toFloat()) - o.x) < tol }
                                if (j != null) { onJunction(j.value.piece.clipId); return@detectTapGestures }
                                val s = ax.segAt(a.toLong())
                                val cur = selNow
                                onSelect(
                                    if (s == null || (cur is TimelineSel.Clip && cur.at in s.fileStart..s.fileEnd)) null
                                    else TimelineSel.Clip((s.fileStart + s.fileEnd) / 2, s.piece.clipId),
                                )
                            }
                            Lane.Audio -> onSelect(null)
                            Lane.Subs -> {
                                val c = cuesNow.firstOrNull { a.toLong() in it.third }
                                when {
                                    c != null -> onSelect(if ((selNow as? TimelineSel.Cue)?.first == c.first) null else TimelineSel.Cue(c.first, c.second))
                                    cuesNow.isEmpty() -> onSubtitlesEmpty()
                                    else -> onSelect(null)
                                }
                            }
                            Lane.Hook -> {
                                val h = hookNow
                                onSelect(if (h != null && a >= h.startMs && a <= h.startMs + h.durationMs && selNow != TimelineSel.Hook) TimelineSel.Hook else null)
                            }
                            Lane.Music -> onMusic()
                        }
                    }
                },
        ) {
            val total = axis.total.toFloat()
            val a0 = axisAt(0f); val a1 = axisAt(size.width)

            // ---- régua
            val stepSec = listOf(1, 2, 5, 10, 15, 30, 60, 120).firstOrNull { it * pps >= 64 * dp1 } ?: 300
            val first = floor(max(a0, 0f) / 1000f / stepSec).toInt()
            val last = ceil(min(a1, total) / 1000f / stepSec).toInt()
            for (k in first..last) {
                val t = k * stepSec * 1000f
                if (t > total + 1) break
                val label = measurer.measure(fmtTime(t.toLong()), TextStyle(fontSize = 9.5.sp, color = Palette.TextFaint, fontFamily = Type.Value.fontFamily))
                drawText(label, topLeft = Offset(x(t) - label.size.width / 2f, 1f))
                val mt = t + stepSec * 500f
                if (mt < total) drawCircle(Palette.TextFaint.copy(alpha = 0.7f), 1.3f * dp1, Offset(x(mt), label.size.height / 2f + 1f))
            }

            // ---- vídeo: blocos com a tira de quadros
            val movingId = moving?.first
            val r6 = 6 * dp1
            for ((i, s) in axis.segs.withIndex()) {
                val prevSame = axis.segs.getOrNull(i - 1)?.piece?.clipId == s.piece.clipId
                val nextSame = axis.segs.getOrNull(i + 1)?.piece?.clipId == s.piece.clipId
                // entre clipes, um respiro; entre pedaços do mesmo clipe, um corte fininho
                val padL = if (i > 0) (if (prevSame) 0.75f else 1.5f) * dp1 else 0f
                val padR = if (i < axis.segs.lastIndex) (if (nextSame) 0.75f else 1.5f) * dp1 else 0f
                var off = 0f
                var top = yVideo
                var alpha = 1f
                if (movingId != null && s.piece.clipId == movingId) {
                    // clipe sendo levado: segue o dedo, um pouco acima
                    val grabbed = axis.segs.filter { it.piece.clipId == movingId }
                    off = (moving!!.second - (grabbed.first().axisStart + grabbed.last().axisEnd) / 2f) / 1000f * pps
                    top -= 6 * dp1; alpha = 0.85f
                }
                val l = x(s.axisStart.toFloat()) + padL + off
                val r = x(s.axisEnd.toFloat()) - padR + off
                if (r < 0f || l > size.width) continue
                val path = Path().apply { addRoundRect(RoundRect(l, top, r, top + videoH, CornerRadius(r6))) }
                clipPath(path) {
                    drawRect(Palette.RaisedSolid, Offset(l, top), Size(r - l, videoH))
                    val n = ceil(s.len / tileMs).toInt().coerceAtLeast(1)
                    for (k in 0 until n) {
                        val tl = x(s.axisStart + k * tileMs) + off
                        if (tl > size.width || tl + tileW < 0f) continue
                        val src = s.piece.src(s.fileStart + (k * tileMs + tileMs / 2).toLong().coerceAtMost(s.len))
                        val img = thumbs["${s.piece.uri}@${ThumbLoader.bucket(src, bucketMs)}"] ?: continue
                        val sw = img.width; val sh = img.height
                        val want = tileW / videoH
                        val cw: Int; val chh: Int
                        if (sw.toFloat() / sh > want) { chh = sh; cw = (sh * want).toInt().coerceAtLeast(1) } else { cw = sw; chh = (sw / want).toInt().coerceAtLeast(1) }
                        drawImage(img, IntOffset((sw - cw) / 2, (sh - chh) / 2), IntSize(cw, chh), IntOffset(tl.toInt(), top.toInt()), IntSize(ceil(tileW).toInt() + 1, videoH.toInt()), alpha = alpha)
                    }
                }
                if (s.piece.clipId == movingId) drawRoundRect(Color.White, Offset(l, top), Size(r - l, videoH), CornerRadius(r6), style = Stroke(2 * dp1))
                val sel = selected
                if (sel is TimelineSel.Clip && sel.clipId == s.piece.clipId && (sel.at in s.fileStart..s.fileEnd || dragPiece?.first == i)) {
                    selectedBox(l, top, r, videoH, r6, dp1)
                    durationBadge(measurer, secsLabel(s.len), l + 18 * dp1, top + 4 * dp1, dp1)
                }
            }
            // onde o clipe vai cair
            moving?.let { (id, at) ->
                val idx = dropIndex(axis, id, at)
                val starts = clipStarts(axis).filter { it.first != id }
                val ax0 = starts.getOrNull(idx)?.second ?: (axis.segs.lastOrNull()?.axisEnd ?: 0L)
                val ix = x(ax0.toFloat())
                drawLine(Palette.Signal, Offset(ix, yVideo - 4 * dp1), Offset(ix, yVideo + videoH + 4 * dp1), 3 * dp1)
            }
            // emendas entre clipes: quadradinho da transição
            if (movingId == null) for ((i, s) in axis.segs.withIndex()) {
                if (i == 0 || axis.segs[i - 1].piece.clipId == s.piece.clipId) continue
                val jx = x(s.axisStart.toFloat())
                if (jx < -20f || jx > size.width + 20f) continue
                val q = 18 * dp1
                val top = yVideo + videoH / 2 - q / 2
                val kind = junctionKinds[s.piece.clipId]
                drawRoundRect(if (kind != null && kind != Transition.None) Palette.Signal else Color.White, Offset(jx - q / 2, top), Size(q, q), CornerRadius(4 * dp1))
                val cy = top + q / 2; val k = 4 * dp1
                drawPath(Path().apply { moveTo(jx - k - 1f, cy - k); lineTo(jx - 1f, cy); lineTo(jx - k - 1f, cy + k); close() }, Palette.Bg)
                drawPath(Path().apply { moveTo(jx + k + 1f, cy - k); lineTo(jx + 1f, cy); lineTo(jx + k + 1f, cy + k); close() }, Palette.Bg)
            }

            // ---- áudio do vídeo
            if (showAudio && peaks != null && peaks.size > 1 && fileDurationMs > 0) {
                val bar = 2 * dp1; val step = 3 * dp1
                val l = max(x(0f), 0f); val end = min(size.width, x(total))
                val mid = yAudio + audioH / 2
                drawRoundRect(Palette.Panel, Offset(x(0f), yAudio), Size(x(total) - x(0f), audioH), CornerRadius(r6))
                var px = l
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

            // ---- legendas
            val chip = TextStyle(fontSize = 10.5.sp, color = Palette.Bg, fontFamily = Type.Label.fontFamily)
            if (cues.isNotEmpty() && doc != null) {
                for ((fw, lw, r0) in cues) {
                    val dc = dragCue
                    val r = if (dc != null && dc.first == fw) dc.second..dc.third else r0
                    val l = x(r.first.toFloat()) + 1f; val rr = x(r.last.toFloat()) - 1f
                    if (rr < 0f || l > size.width) continue
                    drawRoundRect(Palette.Signal, Offset(l, ySubs), Size(rr - l, laneH), CornerRadius(4 * dp1))
                    val txt = (fw..lw).joinToString(" ") { doc.words[it].text.trim() }
                    val maxW = (rr - l - 8 * dp1).toInt()
                    if (maxW > 12) {
                        val t = measurer.measure(txt, chip, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = maxW))
                        drawText(t, topLeft = Offset(l + 4 * dp1, ySubs + (laneH - t.size.height) / 2))
                    }
                    if ((selected as? TimelineSel.Cue)?.first == fw) selectedBox(l, ySubs, rr, laneH, 4 * dp1, dp1, thin = true)
                }
            } else {
                placeholder(measurer, "+  Gerar legendas", x(0f), ySubs, laneH, dp1)
            }

            // ---- título
            if (hasHook && hook != null) {
                val (st, du) = dragHook ?: (hook.startMs to hook.durationMs)
                val l = x(st.toFloat()); val r = x((st + du).toFloat())
                drawRoundRect(Color(0xFFB794F6), Offset(l, yHook), Size(r - l, laneH), CornerRadius(4 * dp1))
                val maxW = (r - l - 8 * dp1).toInt()
                if (maxW > 12) {
                    val t = measurer.measure("T  ${hook.text}", chip, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = maxW))
                    drawText(t, topLeft = Offset(l + 4 * dp1, yHook + (laneH - t.size.height) / 2))
                }
                if (selected == TimelineSel.Hook) selectedBox(l, yHook, r, laneH, 4 * dp1, dp1, thin = true)
            }

            // ---- música
            if (showMusic) {
                if (musicName != null) {
                    val l = max(x(0f), -10f); val r = min(x(total), size.width + 10f)
                    drawRoundRect(Palette.Ok.copy(alpha = 0.85f), Offset(l, yMusic), Size(r - l, laneH), CornerRadius(4 * dp1))
                    val t = measurer.measure("♪  $musicName", chip, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = max(20, (r - l - 12 * dp1).toInt())))
                    drawText(t, topLeft = Offset(max(l, 0f) + 6 * dp1, yMusic + (laneH - t.size.height) / 2))
                } else {
                    placeholder(measurer, "+  Adicionar música", x(0f), yMusic, laneH, dp1)
                }
            }

            // ---- cursor
            drawLine(Color.White, Offset(center, 0f), Offset(center, size.height), 2 * dp1)
            drawCircle(Color.White, 3 * dp1, Offset(center, 2 * dp1))

            // ---- "+" fixo na borda direita
            if (onAddClip != null) {
                val q = 34 * dp1
                val bx = size.width - q - 8 * dp1
                val by = yVideo + (videoH - q) / 2
                drawRoundRect(Color.Black.copy(alpha = 0.35f), Offset(bx - 3 * dp1, by - 3 * dp1), Size(q + 6 * dp1, q + 6 * dp1), CornerRadius(9 * dp1))
                drawRoundRect(Color.White, Offset(bx, by), Size(q, q), CornerRadius(7 * dp1))
                val cx = bx + q / 2; val cy = by + q / 2; val k = 7 * dp1
                drawLine(Palette.Bg, Offset(cx - k, cy), Offset(cx + k, cy), 2.2f * dp1)
                drawLine(Palette.Bg, Offset(cx, cy - k), Offset(cx, cy + k), 2.2f * dp1)
            }
        }
    }
}

/** Primeiro bloco de cada clipe, na ordem: (id, início no eixo). */
private fun clipStarts(axis: OutAxis): List<Pair<String, Long>> {
    val out = mutableListOf<Pair<String, Long>>()
    for (s in axis.segs) if (out.none { it.first == s.piece.clipId }) out += s.piece.clipId to s.axisStart
    return out
}

/** Posição nova (entre os outros clipes) para onde o clipe [id] foi solto em [at]. */
private fun dropIndex(axis: OutAxis, id: String, at: Float): Int {
    val others = axis.segs.groupBy { it.piece.clipId }.filterKeys { it != id }
        .map { (_, ss) -> (ss.first().axisStart + ss.last().axisEnd) / 2f }.sorted()
    return others.count { it < at }
}

private fun DrawScope.selectedBox(l: Float, top: Float, r: Float, h: Float, radius: Float, dp1: Float, thin: Boolean = false) {
    val hw = (if (thin) 10 else 14) * dp1
    drawRoundRect(Color.White, Offset(l, top), Size(r - l, h), CornerRadius(radius), style = Stroke(2 * dp1))
    for (hx in listOf(l, r - hw)) {
        drawRoundRect(Color.White, Offset(hx, top), Size(hw, h), CornerRadius(radius))
        val gx = hx + hw / 2
        drawLine(Palette.Bg, Offset(gx, top + h * 0.32f), Offset(gx, top + h * 0.68f), 2 * dp1)
    }
}

private fun DrawScope.durationBadge(measurer: TextMeasurer, text: String, x: Float, y: Float, dp1: Float) {
    val t = measurer.measure(text, TextStyle(fontSize = 10.sp, color = Color.White, fontFamily = Type.Value.fontFamily))
    drawRoundRect(Color.Black.copy(alpha = 0.6f), Offset(x, y), Size(t.size.width + 8 * dp1, t.size.height + 2 * dp1), CornerRadius(4 * dp1))
    drawText(t, topLeft = Offset(x + 4 * dp1, y + 1 * dp1))
}

private fun DrawScope.placeholder(measurer: TextMeasurer, text: String, x0: Float, y: Float, h: Float, dp1: Float) {
    val t = measurer.measure(text, TextStyle(fontSize = 11.sp, color = Palette.TextDim, fontFamily = Type.Label.fontFamily))
    val w = t.size.width + 20 * dp1
    drawRoundRect(Palette.Panel, Offset(x0, y), Size(w, h), CornerRadius(4 * dp1))
    drawRoundRect(Palette.LineStrong, Offset(x0, y), Size(w, h), CornerRadius(4 * dp1), style = Stroke(dp1, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * dp1, 3 * dp1))))
    drawText(t, topLeft = Offset(x0 + 10 * dp1, y + (h - t.size.height) / 2))
}

fun secsLabel(ms: Long): String = if (ms >= 60_000) fmtTime(ms) else String.format(Locale.US, "%.1fs", ms / 1000f)

/**
 * Quadros da tira da linha do tempo. Três leitores em paralelo, sempre do quadro mais
 * perto do cursor para o mais longe; nada é jogado fora ao rolar; e cada quadro fica
 * salvo em disco (abrir o projeto de novo já mostra tudo).
 */
class ThumbLoader(private val context: android.content.Context) {
    @Volatile private var wanted: List<Pair<String, Long>> = emptyList()
    private val inflight = HashSet<String>()
    private val done = HashSet<String>()
    private val readers = HashMap<String, android.media.MediaMetadataRetriever>()
    private val dir = File(context.cacheDir, "thumbs").apply { mkdirs() }

    fun want(list: List<Pair<String, Long>>) { wanted = list }

    suspend fun run(onLoaded: (String, ImageBitmap) -> Unit) = coroutineScope {
        repeat(3) { worker ->
            launch(Dispatchers.IO) {
                while (isActive) {
                    val next = synchronized(inflight) {
                        wanted.firstOrNull { (u, ms) -> val k = "$u@$ms"; k !in done && k !in inflight }?.also { (u, ms) -> inflight += "$u@$ms" }
                    }
                    if (next == null) { delay(40); continue }
                    val key = "${next.first}@${next.second}"
                    val img = runCatching { load(worker, next.first, next.second) }.getOrNull()
                    synchronized(inflight) { inflight -= key; done += key }
                    if (img != null) withContext(Dispatchers.Main) { onLoaded(key, img) }
                }
            }
        }
    }

    private fun load(worker: Int, uri: String, ms: Long): ImageBitmap? {
        val key = "$uri@$ms"
        memory.get(key)?.let { return it }
        val f = File(dir, sha(uri) + "_" + ms + ".jpg")
        if (f.exists()) BitmapFactory.decodeFile(f.path)?.asImageBitmap()?.let { memory.put(key, it); return it }
        val r = synchronized(readers) {
            readers.getOrPut("$worker|$uri") { android.media.MediaMetadataRetriever().apply { runCatching { setDataSource(context, Uri.parse(uri)) } } }
        }
        val frame = r.getScaledFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 200, 200) ?: return null
        val s = 120f / max(frame.width, frame.height)
        val small = if (s < 1f) Bitmap.createScaledBitmap(frame, (frame.width * s).toInt().coerceAtLeast(1), (frame.height * s).toInt().coerceAtLeast(1), true).also { if (it !== frame) frame.recycle() } else frame
        runCatching { f.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 80, it) } }
        return small.asImageBitmap().also { memory.put(key, it) }
    }

    /** Já pronto na memória (as miniaturas de clipes da faixa de reordenar usam). */
    suspend fun loadOne(uri: String, ms: Long): ImageBitmap? = withContext(Dispatchers.IO) { runCatching { load(9, uri, ms) }.getOrNull() }

    fun close() {
        synchronized(readers) { readers.values.forEach { runCatching { it.release() } }; readers.clear() }
    }

    companion object {
        private val memory = LruCache<String, ImageBitmap>(400)
        private fun sha(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

        /** Quadros em degraus de 250 ms × 2ⁿ: com o zoom afastado, pede menos quadros. */
        fun bucketSize(tileMs: Float): Long { var q = 250L; while (q < tileMs * 0.75f && q < 64_000) q *= 2; return q }
        fun bucket(ms: Long, size: Long) = (ms / size) * size + size / 2
        fun bucket(ms: Long) = bucket(ms, 250)
    }
}
