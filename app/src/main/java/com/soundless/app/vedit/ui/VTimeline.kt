package com.soundless.app.vedit.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.vedit.Sel
import com.soundless.app.vedit.VAudio
import com.soundless.app.vedit.VOverlay
import com.soundless.app.vedit.VProject
import kotlin.math.abs
import kotlin.math.roundToInt

/** Ações da linha do tempo. */
class TimelineActions(
    val seek: (Long) -> Unit,
    val scrub: (Boolean) -> Unit,
    val select: (Sel) -> Unit,
    val trimClip: (String, Boolean, Long) -> Unit,
    val trimOverlay: (String, Boolean, Long) -> Unit,
    val moveOverlay: (String, Long) -> Unit,
    val trimAudio: (String, Boolean, Long) -> Unit,
    val moveAudio: (String, Long) -> Unit,
    val moveClip: (Int, Int) -> Unit,
    val toggleMute: () -> Unit,
    val addMedia: () -> Unit,
    val gestureStart: () -> Unit,
)

private sealed interface Target {
    data class Clip(val index: Int, val id: String) : Target
    data class Over(val id: String) : Target
    data class Aud(val id: String) : Target
}

private sealed interface Hit {
    data object None : Hit
    data class Body(val t: Target) : Hit
    data class Handle(val t: Target, val start: Boolean) : Hit
    data class Joint(val index: Int) : Hit
}

private enum class Mode { Pending, Scroll, Trim, Move, Reorder, Pinch }

/** Uma linha extra (textos, figurinhas ou áudio). */
private data class Lane(val kind: Int, val lane: Int, val y: Float)

private const val K_TEXT = 0
private const val K_STICK = 1
private const val K_AUDIO = 2

/**
 * Linha do tempo no estilo CapCut: o cursor fica fixo no meio e a linha do tempo corre
 * por baixo. Arrastar = navegar; pinça = zoom; tocar = selecionar; alças brancas =
 * aparar; segurar um clipe = reordenar; arrastar um texto/áudio selecionado = mover.
 */
@Composable
fun VTimeline(
    project: VProject,
    positionMs: Long,
    sel: Sel,
    thumbs: Map<String, Map<Long, Bitmap>>,
    near: (Map<Long, Bitmap>?, Long) -> Bitmap?,
    actions: TimelineActions,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    var pxPerMs by remember { mutableFloatStateOf(with(density) { 0.06.dp.toPx() }) }
    val minScale = with(density) { 0.004.dp.toPx() }
    val maxScale = with(density) { 0.8.dp.toPx() }
    val proj by rememberUpdatedState(project)
    val pos by rememberUpdatedState(positionMs)
    val selected by rememberUpdatedState(sel)
    val act by rememberUpdatedState(actions)
    var reorderFrom by remember { mutableIntStateOf(-1) }
    var reorderX by remember { mutableFloatStateOf(0f) }
    var widthPx by remember { mutableIntStateOf(1) }
    val images = remember { HashMap<Bitmap, ImageBitmap>() }

    val rulerH = with(density) { 22.dp.toPx() }
    val mainY = rulerH + with(density) { 6.dp.toPx() }
    val mainH = with(density) { 54.dp.toPx() }
    val laneH = with(density) { 26.dp.toPx() }
    val laneGap = with(density) { 5.dp.toPx() }
    val handleW = with(density) { 14.dp.toPx() }
    val jointR = with(density) { 9.dp.toPx() }

    fun lanes(p: VProject): List<Lane> {
        val out = mutableListOf<Lane>()
        var y = mainY + mainH + laneGap * 2
        p.overlays.filter { it.kind == VOverlay.Kind.Text }.map { it.lane }.distinct().sorted().forEach { out += Lane(K_TEXT, it, y); y += laneH + laneGap }
        p.overlays.filter { it.kind != VOverlay.Kind.Text }.map { it.lane }.distinct().sorted().forEach { out += Lane(K_STICK, it, y); y += laneH + laneGap }
        p.audios.map { it.lane }.distinct().sorted().forEach { out += Lane(K_AUDIO, it, y); y += laneH + laneGap }
        return out
    }

    fun xOf(ms: Long, cx: Float, p: Long) = cx + (ms - p) * pxPerMs

    fun overlayLaneY(p: VProject, o: VOverlay): Float? {
        val k = if (o.kind == VOverlay.Kind.Text) K_TEXT else K_STICK
        return lanes(p).firstOrNull { it.kind == k && it.lane == o.lane }?.y
    }

    fun audioLaneY(p: VProject, a: VAudio): Float? = lanes(p).firstOrNull { it.kind == K_AUDIO && it.lane == a.lane }?.y

    fun hitTest(o: Offset): Hit {
        val p = proj
        val cx = widthPx / 2f
        val starts = p.clipStarts()
        val s = selected
        // alças do item selecionado têm prioridade
        fun handles(t: Target, x0: Float, x1: Float, y0: Float, y1: Float): Hit? {
            if (o.y < y0 - 8 || o.y > y1 + 8) return null
            if (o.x in (x0 - handleW - 6)..(x0 + 4)) return Hit.Handle(t, true)
            if (o.x in (x1 - 4)..(x1 + handleW + 6)) return Hit.Handle(t, false)
            return null
        }
        when (s) {
            is Sel.Clip -> p.clips.indexOfFirst { it.id == s.id }.takeIf { it >= 0 }?.let { i ->
                handles(Target.Clip(i, s.id), xOf(starts[i], cx, pos), xOf(starts[i] + p.clips[i].durationMs, cx, pos), mainY, mainY + mainH)?.let { return it }
            }
            is Sel.Overlay -> p.overlays.firstOrNull { it.id == s.id }?.let { ov ->
                overlayLaneY(p, ov)?.let { y -> handles(Target.Over(ov.id), xOf(ov.startMs, cx, pos), xOf(ov.endMs, cx, pos), y, y + laneH)?.let { return it } }
            }
            is Sel.Audio -> p.audios.firstOrNull { it.id == s.id }?.let { a ->
                audioLaneY(p, a)?.let { y -> handles(Target.Aud(a.id), xOf(a.startMs, cx, pos), xOf(a.endMs, cx, pos), y, y + laneH)?.let { return it } }
            }
            else -> Unit
        }
        // junções (transições)
        if (o.y in (mainY - 4)..(mainY + mainH + 4)) {
            for (i in 0 until p.clips.size - 1) {
                val jx = xOf(starts[i + 1], cx, pos)
                if (abs(o.x - jx) <= jointR * 1.6f && abs(o.y - (mainY + mainH / 2)) <= jointR * 1.8f) return Hit.Joint(i)
            }
            p.clips.forEachIndexed { i, c ->
                val x0 = xOf(starts[i], cx, pos)
                val x1 = xOf(starts[i] + c.durationMs, cx, pos)
                if (o.x in x0..x1) return Hit.Body(Target.Clip(i, c.id))
            }
            return Hit.None
        }
        for (l in lanes(p)) {
            if (o.y !in l.y..(l.y + laneH)) continue
            val t = pos
            when (l.kind) {
                K_AUDIO -> p.audios.filter { it.lane == l.lane }.firstOrNull { o.x in xOf(it.startMs, cx, t)..xOf(it.endMs, cx, t) }?.let { return Hit.Body(Target.Aud(it.id)) }
                else -> p.overlays.filter { (if (l.kind == K_TEXT) it.kind == VOverlay.Kind.Text else it.kind != VOverlay.Kind.Text) && it.lane == l.lane }
                    .firstOrNull { o.x in xOf(it.startMs, cx, t)..xOf(it.endMs, cx, t) }?.let { return Hit.Body(Target.Over(it.id)) }
            }
        }
        return Hit.None
    }

    fun isSelected(t: Target): Boolean = when (val s = selected) {
        is Sel.Clip -> t is Target.Clip && t.id == s.id
        is Sel.Overlay -> t is Target.Over && t.id == s.id
        is Sel.Audio -> t is Target.Aud && t.id == s.id
        else -> false
    }

    val laneList = lanes(project)
    val totalH = (laneList.lastOrNull()?.let { it.y + laneH } ?: (mainY + mainH)) + laneGap * 3
    val heightDp = with(density) { totalH.toDp() }.coerceAtLeast(120.dp)

    Box(modifier.fillMaxWidth().height(heightDp)) {
        Canvas(
            Modifier.fillMaxWidth().height(heightDp)
                .pointerInput(Unit) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        act.gestureStart()
                        val hit = hitTest(down.position)
                        var mode = Mode.Pending
                        var lastX = down.position.x
                        var moved = 0f
                        var accum = 0f
                        // segurar um clipe parado = reordenar
                        if (hit is Hit.Body && hit.t is Target.Clip && proj.clips.size > 1) {
                            val ev = withTimeoutOrNull(450) {
                                var e = awaitPointerEvent()
                                while (e.changes.all { it.pressed } && e.changes.sumOf { abs(it.position.x - down.position.x).toDouble() } < slop) e = awaitPointerEvent()
                                e
                            }
                            if (ev == null) {
                                mode = Mode.Reorder
                                reorderFrom = (hit.t as Target.Clip).index
                                reorderX = down.position.x
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        }
                        while (true) {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                if (mode == Mode.Scroll) act.scrub(false)
                                mode = Mode.Pinch
                                val z = ev.calculateZoom()
                                if (z != 1f) pxPerMs = (pxPerMs * z).coerceIn(minScale, maxScale)
                                ev.changes.forEach { it.consume() }
                                continue
                            }
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                            if (!ch.pressed) {
                                when (mode) {
                                    Mode.Pending -> if (moved < slop) when (hit) {
                                        is Hit.Joint -> act.select(Sel.Joint(hit.index))
                                        is Hit.Body -> {
                                            val s = when (val t = hit.t) {
                                                is Target.Clip -> Sel.Clip(t.id)
                                                is Target.Over -> Sel.Overlay(t.id)
                                                is Target.Aud -> Sel.Audio(t.id)
                                            }
                                            act.select(if (isSelected(hit.t)) Sel.None else s)
                                        }
                                        is Hit.Handle -> Unit
                                        Hit.None -> act.select(Sel.None)
                                    }
                                    Mode.Scroll -> act.scrub(false)
                                    Mode.Reorder -> {
                                        val p = proj
                                        val cx = widthPx / 2f
                                        val starts = p.clipStarts()
                                        val t = pos + ((reorderX - cx) / pxPerMs).toLong()
                                        var to = p.clips.indices.count { i -> starts[i] + p.clips[i].durationMs / 2 < t }
                                        if (to > reorderFrom) to -= 1
                                        if (to != reorderFrom) act.moveClip(reorderFrom, to)
                                        reorderFrom = -1
                                    }
                                    else -> Unit
                                }
                                break
                            }
                            val dx = ch.position.x - lastX
                            lastX = ch.position.x
                            moved += abs(dx) + abs(ch.position.y - ch.previousPosition.y)
                            if (mode == Mode.Pending && moved > slop) {
                                mode = when {
                                    hit is Hit.Handle -> Mode.Trim
                                    hit is Hit.Body && hit.t !is Target.Clip && isSelected(hit.t) -> Mode.Move
                                    else -> Mode.Scroll.also { act.scrub(true) }
                                }
                            }
                            when (mode) {
                                Mode.Scroll -> act.seek((pos - dx / pxPerMs).toLong())
                                Mode.Trim, Mode.Move -> {
                                    accum += dx / pxPerMs
                                    val step = accum.toLong()
                                    if (abs(step) >= 15) {
                                        accum -= step
                                        when (hit) {
                                            is Hit.Handle -> when (val t = hit.t) {
                                                is Target.Clip -> act.trimClip(t.id, hit.start, step)
                                                is Target.Over -> act.trimOverlay(t.id, hit.start, step)
                                                is Target.Aud -> act.trimAudio(t.id, hit.start, step)
                                            }
                                            is Hit.Body -> when (val t = hit.t) {
                                                is Target.Over -> act.moveOverlay(t.id, step)
                                                is Target.Aud -> act.moveAudio(t.id, step)
                                                else -> Unit
                                            }
                                            else -> Unit
                                        }
                                    }
                                }
                                Mode.Reorder -> reorderX = ch.position.x
                                else -> Unit
                            }
                            ch.consume()
                        }
                    }
                },
        ) {
            widthPx = size.width.roundToInt().coerceAtLeast(1)
            val p = project
            val cx = size.width / 2f
            val t0 = positionMs
            fun x(ms: Long) = cx + (ms - t0) * pxPerMs
            val nc = drawContext.canvas.nativeCanvas
            val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10.dp.toPx(); color = 0xFF9AA0A6.toInt() }
            val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11.dp.toPx(); color = 0xFFFFFFFF.toInt(); typeface = Typeface.DEFAULT_BOLD }

            // régua
            val stepMs = listOf(100L, 250L, 500L, 1000L, 2000L, 5000L, 10000L, 30000L, 60000L).first { it * pxPerMs >= 70.dp.toPx() }
            val firstTick = ((t0 - cx / pxPerMs) / stepMs).toLong().coerceAtLeast(0) * stepMs
            var tk = firstTick
            while (x(tk) < size.width) {
                val xx = x(tk)
                if (tk <= p.durationMs + stepMs) {
                    drawLine(Palette.LineStrong, Offset(xx, rulerH - 6.dp.toPx()), Offset(xx, rulerH), 1.dp.toPx())
                    nc.drawText(fmtShort(tk), xx + 3.dp.toPx(), rulerH - 8.dp.toPx(), label)
                    val half = x(tk + stepMs / 2)
                    drawCircle(Palette.Line, 1.5.dp.toPx(), Offset(half, rulerH - 3.dp.toPx()))
                }
                tk += stepMs
            }

            // faixa principal
            val starts = p.clipStarts()
            val r = 6.dp.toPx()
            p.clips.forEachIndexed { i, c ->
                if (i == reorderFrom) return@forEachIndexed
                val x0 = x(starts[i]) + 1
                val x1 = x(starts[i] + c.durationMs) - 1
                if (x1 < 0 || x0 > size.width) return@forEachIndexed
                drawRoundRect(Palette.Raised, Offset(x0, mainY), Size(x1 - x0, mainH), CornerRadius(r))
                // miniaturas em mosaico
                val map = thumbs[c.uri]
                clipRect(x0, mainY, x1, mainY + mainH) {
                    val tileW = mainH * (c.aspect.coerceIn(0.5f, 1.8f))
                    var tx = x0
                    while (tx < x1) {
                        if (tx + tileW >= 0 && tx <= size.width) {
                            val rel = ((tx - x0) / pxPerMs).toLong()
                            val src = c.srcStartMs + (rel * (if (c.isImage) 0f else c.speed)).toLong()
                            near(map, src)?.let { b ->
                                val img = images.getOrPut(b) { b.asImageBitmap() }
                                drawImage(img, dstOffset = IntOffset(tx.roundToInt(), mainY.roundToInt()), dstSize = IntSize(tileW.roundToInt(), mainH.roundToInt()))
                            }
                        }
                        tx += tileW
                    }
                }
                // selos: velocidade, sem som, filtro, estabilizado
                val tags = buildList {
                    if (!c.isImage && c.speed != 1f) add("${trim(c.speed)}x")
                    if (c.volume == 0f || p.muteMain) add("mudo")
                    if (c.stabilize > 0) add("estab.")
                    if (c.filter != null) add("filtro")
                }
                if (tags.isNotEmpty()) {
                    val txt = tags.joinToString(" · ")
                    val tw = label.measureText(txt) + 8.dp.toPx()
                    drawRoundRect(Color(0xB3000000), Offset(x0 + 4.dp.toPx(), mainY + 4.dp.toPx()), Size(tw, 14.dp.toPx()), CornerRadius(4.dp.toPx()))
                    label.color = 0xFFFFFFFF.toInt()
                    nc.drawText(txt, x0 + 8.dp.toPx(), mainY + 15.dp.toPx(), label)
                    label.color = 0xFF9AA0A6.toInt()
                }
                val dur = fmtShort(c.durationMs)
                val dw = label.measureText(dur) + 8.dp.toPx()
                if (x1 - x0 > dw + 10.dp.toPx()) {
                    drawRoundRect(Color(0xB3000000), Offset(x1 - dw - 4.dp.toPx(), mainY + mainH - 18.dp.toPx()), Size(dw, 14.dp.toPx()), CornerRadius(4.dp.toPx()))
                    label.color = 0xFFFFFFFF.toInt()
                    nc.drawText(dur, x1 - dw, mainY + mainH - 7.dp.toPx(), label)
                    label.color = 0xFF9AA0A6.toInt()
                }
                if (isSelected(Target.Clip(i, c.id))) drawSelection(x0, x1, mainY, mainH, handleW)
            }
            // junções: botão de transição entre clipes
            for (i in 0 until p.clips.size - 1) {
                if (reorderFrom >= 0) break
                val jx = x(starts[i + 1])
                if (jx < -jointR || jx > size.width + jointR) continue
                val on = p.clips[i + 1].transitionIn != null
                val sel = (sel as? Sel.Joint)?.index == i
                drawRoundRect(if (on || sel) Palette.Signal else Color.White, Offset(jx - jointR, mainY + mainH / 2 - jointR), Size(jointR * 2, jointR * 2), CornerRadius(3.dp.toPx()))
                val path = Path().apply {
                    // ícone "⋈" simplificado
                    moveTo(jx - jointR * 0.5f, mainY + mainH / 2 - jointR * 0.45f); lineTo(jx, mainY + mainH / 2); lineTo(jx - jointR * 0.5f, mainY + mainH / 2 + jointR * 0.45f)
                    moveTo(jx + jointR * 0.5f, mainY + mainH / 2 - jointR * 0.45f); lineTo(jx, mainY + mainH / 2); lineTo(jx + jointR * 0.5f, mainY + mainH / 2 + jointR * 0.45f)
                }
                drawPath(path, Palette.Bg, style = Stroke(1.6.dp.toPx()))
            }
            // clipe sendo reordenado (flutuando no dedo)
            if (reorderFrom >= 0 && reorderFrom < p.clips.size) {
                val c = p.clips[reorderFrom]
                val w = mainH * 1.2f
                drawRoundRect(Palette.Signal, Offset(reorderX - w / 2, mainY - 6.dp.toPx()), Size(w, mainH + 12.dp.toPx()), CornerRadius(r))
                near(thumbs[c.uri], c.srcStartMs)?.let { b ->
                    val img = images.getOrPut(b) { b.asImageBitmap() }
                    drawImage(img, dstOffset = IntOffset((reorderX - w / 2 + 3.dp.toPx()).roundToInt(), (mainY - 3.dp.toPx()).roundToInt()), dstSize = IntSize((w - 6.dp.toPx()).roundToInt(), (mainH + 6.dp.toPx()).roundToInt()))
                }
            }

            // linhas de texto, figurinhas e áudio
            for (l in laneList) {
                when (l.kind) {
                    K_AUDIO -> p.audios.filter { it.lane == l.lane }.forEach { a ->
                        val x0 = x(a.startMs); val x1 = x(a.endMs)
                        if (x1 < 0 || x0 > size.width) return@forEach
                        val col = when (a.kind) { VAudio.Kind.Music -> Color(0xFF2E7D6B); VAudio.Kind.Voice -> Color(0xFF3B6FB6); VAudio.Kind.Effect -> Color(0xFF8A5CF6); VAudio.Kind.Extracted -> Color(0xFF2F8F9D) }
                        drawRoundRect(col, Offset(x0, l.y), Size(x1 - x0, laneH), CornerRadius(5.dp.toPx()))
                        // "onda" decorativa
                        var wx = x0 + 4.dp.toPx()
                        var k = 0
                        while (wx < x1 - 4.dp.toPx()) {
                            val hgt = laneH * (0.2f + 0.5f * abs(kotlin.math.sin(k * 0.7f + a.id.hashCode())))
                            drawLine(Color.White.copy(alpha = 0.25f), Offset(wx, l.y + laneH / 2 - hgt / 2), Offset(wx, l.y + laneH / 2 + hgt / 2), 1.5.dp.toPx())
                            wx += 4.dp.toPx(); k++
                        }
                        clipRect(x0, l.y, x1, l.y + laneH) { nc.drawText("♪ ${a.name}", x0 + 6.dp.toPx(), l.y + laneH / 2 + 4.dp.toPx(), name) }
                        if (isSelected(Target.Aud(a.id))) drawSelection(x0, x1, l.y, laneH, handleW)
                    }
                    else -> p.overlays.filter { (if (l.kind == K_TEXT) it.kind == VOverlay.Kind.Text else it.kind != VOverlay.Kind.Text) && it.lane == l.lane }.forEach { o ->
                        val x0 = x(o.startMs); val x1 = x(o.endMs)
                        if (x1 < 0 || x0 > size.width) return@forEach
                        val col = if (o.kind == VOverlay.Kind.Text) (if (o.caption) Color(0xFF6D4AB8) else Color(0xFF8E5BD6)) else Color(0xFFD9822B)
                        drawRoundRect(col, Offset(x0, l.y), Size(x1 - x0, laneH), CornerRadius(5.dp.toPx()))
                        val txt = when (o.kind) { VOverlay.Kind.Text -> "T  ${o.text.replace('\n', ' ')}"; VOverlay.Kind.Sticker -> o.text; VOverlay.Kind.Image -> "▣ Imagem" }
                        clipRect(x0, l.y, x1, l.y + laneH) { nc.drawText(txt, x0 + 6.dp.toPx(), l.y + laneH / 2 + 4.dp.toPx(), name) }
                        if (isSelected(Target.Over(o.id))) drawSelection(x0, x1, l.y, laneH, handleW)
                    }
                }
            }

            // cursor fixo no meio
            drawLine(Color.White, Offset(cx, 2.dp.toPx()), Offset(cx, size.height), 2.dp.toPx())
            drawCircle(Color.White, 4.dp.toPx(), Offset(cx, 3.dp.toPx()))
        }

        // botão de som original (antes do primeiro clipe) e "+" no fim
        val muteX = with(density) { (widthPx / 2f + (0 - positionMs) * pxPerMs - 52.dp.toPx()).toDp() }
        Box(
            Modifier.offset(x = muteX, y = with(density) { (mainY + mainH / 2).toDp() } - 20.dp).size(40.dp)
                .clip(RoundedCornerShape(10.dp)).background(Palette.Raised).clickable { actions.toggleMute() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (project.muteMain) Ph.SpeakerX else Ph.SpeakerSimpleHigh, "Som dos clipes", tint = if (project.muteMain) Palette.Danger else Palette.Text, modifier = Modifier.size(18.dp))
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(end = 10.dp).offset(y = with(density) { (mainY + mainH / 2).toDp() } - 20.dp)
                .size(40.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).clickable { actions.addMedia() },
            contentAlignment = Alignment.Center,
        ) { Icon(Ph.Plus, "Adicionar vídeo ou foto", tint = Palette.Bg, modifier = Modifier.size(20.dp)) }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSelection(x0: Float, x1: Float, y: Float, h: Float, handleW: Float) {
    drawRect(Color.White, Offset(x0, y), Size(x1 - x0, h), style = Stroke(2.dp.toPx()))
    listOf(x0 - handleW to true, x1 to false).forEach { (hx, left) ->
        drawRoundRect(Color.White, Offset(hx, y), Size(handleW, h), CornerRadius(4.dp.toPx()))
        val mx = hx + handleW / 2
        drawLine(Palette.Bg, Offset(mx, y + h * 0.35f), Offset(mx, y + h * 0.65f), 2.dp.toPx())
        if (left) Unit
    }
}

private fun trim(v: Float): String = if (v == v.toInt().toFloat()) v.toInt().toString() else String.format(java.util.Locale.US, "%.1f", v)

fun fmtShort(ms: Long): String {
    val s = ms / 1000
    val frac = (ms % 1000) / 100
    return if (ms < 10_000) String.format(java.util.Locale.US, "%d.%ds", s, frac)
    else String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60)
}

@Suppress("unused")
private fun Rect.containsX(x: Float) = x in left..right
