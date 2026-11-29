package com.soundless.app.ui.subtitles

import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.soundless.app.core.Cue
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.subtitles.SubtitleRenderer
import com.soundless.app.subtitles.WordBox
import com.soundless.app.ui.theme.Palette
import kotlin.math.abs

/** Ações de edição direta na prévia. null = prévia só para ver. */
class OverlayEditing(
    val onTapWord: (Int?) -> Unit,
    /** Novo centro (x, y) em frações, para o bloco que começa em `firstWord`. */
    val onMove: (firstWord: Int, x: Float, y: Float) -> Unit,
    val onMoveEnd: () -> Unit,
    /** Toque duplo numa palavra (liga/desliga o destaque). */
    val onDoubleTapWord: ((Int) -> Unit)? = null,
    /** Pinça: multiplica o tamanho (bloco que começa em `firstWord`). */
    val onPinch: ((firstWord: Int, factor: Float) -> Unit)? = null,
    /** Arrastar a palavra selecionada sozinha (deslocamento em frações da tela). */
    val onMoveWord: ((index: Int, dx: Float, dy: Float) -> Unit)? = null,
)

/**
 * Desenha a legenda do instante atual por cima do vídeo com o MESMO renderizador
 * da exportação. Toque numa palavra para selecioná-la; arraste a legenda para movê-la.
 */
@Composable
fun SubtitleOverlay(
    renderer: SubtitleRenderer,
    doc: SubtitleDoc,
    positionMs: Long,
    selected: Int?,
    editing: OverlayEditing?,
    modifier: Modifier = Modifier.fillMaxSize(),
    /** Tempo no vídeo final (para o título de gancho). */
    outputMs: Long? = null,
    /** Recorte da pessoa no instante (texto atrás dela). */
    behindAt: ((Long, Int, Int) -> com.soundless.app.media.BehindMask?)? = null,
) {
    val cues = remember(doc) { doc.cues() }
    val boxes = remember { arrayOf<List<WordBox>>(emptyList()) }
    val latestDoc by rememberUpdatedState(doc)
    val latestCues by rememberUpdatedState(cues)
    val latestPos by rememberUpdatedState(positionMs)
    val latestSel by rememberUpdatedState(selected)
    val edit by rememberUpdatedState(editing)
    val haptics = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    var snapX by remember { mutableStateOf(false) }
    var snapY by remember { mutableStateOf(false) }
    var showPct by remember { mutableStateOf(false) }
    var pinchPct by remember { mutableStateOf(100) }

    val gestures = if (editing == null) Modifier else Modifier
        .pointerInput(renderer) {
            val slop = 24.dp.toPx()
            detectTapGestures(
                onDoubleTap = { o ->
                    val i = renderer.hitTest(boxes[0], o.x, o.y, slop)
                    val cb = edit?.onDoubleTapWord
                    if (i != null && cb != null) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        cb(i)
                    } else edit?.onTapWord?.invoke(i)
                },
                onTap = { o -> edit?.onTapWord?.invoke(renderer.hitTest(boxes[0], o.x, o.y, slop)) },
            )
        }
        .pointerInput(renderer) {
            // um dedo sobre a legenda arrasta; dois dedos (pinça) aumentam/diminuem e arrastam juntos
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val grab = 32.dp.toPx()
                val c = latestDoc.cueAt(latestPos, latestCues) ?: return@awaitEachGesture
                val bounds = union(boxes[0])
                val onText = bounds != null && down.position.x in bounds.left - grab..bounds.right + grab &&
                    down.position.y in bounds.top - grab..bounds.bottom + grab
                // dedo em cima da palavra SELECIONADA: arrasta só ela, para onde quiser
                val sel = latestSel
                val wordBox = sel?.let { s -> boxes[0].firstOrNull { it.index == s }?.rect }
                val onWord = edit?.onMoveWord != null && wordBox != null &&
                    down.position.x in wordBox.left - grab * 0.6f..wordBox.right + grab * 0.6f &&
                    down.position.y in wordBox.top - grab * 0.6f..wordBox.bottom + grab * 0.6f
                var started = false
                var pinching = false
                var cx = 0f
                var cy = 0f
                var panAcc = Offset.Zero
                var zoomAcc = 1f
                pinchPct = 100
                while (true) {
                    val ev = awaitPointerEvent()
                    val pressed = ev.changes.count { it.pressed }
                    if (pressed == 0) break
                    if (ev.changes.any { it.isConsumed } && !started) break
                    val zoom = ev.calculateZoom()
                    val pan = ev.calculatePan()
                    if (!started) {
                        panAcc += pan
                        zoomAcc *= zoom
                        val twoFingers = pressed >= 2 && edit?.onPinch != null && abs(zoomAcc - 1f) > 0.04f
                        val dragOk = (onText || onWord) && panAcc.getDistance() > viewConfiguration.touchSlop
                        if (twoFingers || dragOk) {
                            started = true
                            val (x, y) = latestDoc.cuePosition(c)
                            cx = x; cy = y
                            dragging = true
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        } else continue
                    }
                    ev.changes.forEach { if (it.positionChanged()) it.consume() }
                    if (pressed >= 2 && zoom != 1f) {
                        pinching = true
                        edit?.onPinch?.invoke(c.wordIdx.first(), zoom)
                        pinchPct = (pinchPct * zoom).toInt().coerceIn(10, 900)
                    }
                    if (onWord && pressed == 1) {
                        edit?.onMoveWord?.invoke(sel!!, pan.x / size.width, pan.y / size.height)
                        continue
                    }
                    if (onWord) continue
                    cx += pan.x / size.width
                    cy += pan.y / size.height
                    // ímã no centro horizontal e no centro vertical
                    val nx = if (abs(cx - 0.5f) < 0.025f) 0.5f else cx
                    val ny = if (abs(cy - 0.5f) < 0.02f) 0.5f else cy
                    if (nx == 0.5f && !snapX || ny == 0.5f && !snapY) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    snapX = nx == 0.5f
                    snapY = ny == 0.5f
                    edit?.onMove?.invoke(c.wordIdx.first(), nx, ny)
                    showPct = pinching
                }
                if (started) edit?.onMoveEnd?.invoke()
                dragging = false; snapX = false; snapY = false; showPct = false
            }
        }

    Canvas(modifier.then(gestures)) {
        drawIntoCanvas { c ->
            val behind = if (doc.anyBehind || doc.hook?.behind == true) behindAt?.invoke(positionMs, size.width.toInt(), size.height.toInt()) else null
            boxes[0] = renderer.draw(c.nativeCanvas, size.width.toInt(), size.height.toInt(), doc, cues, positionMs, selected, outputMs, behind)
        }
        if (dragging) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
            val guide = Palette.Signal.copy(alpha = 0.9f)
            if (snapX) drawLine(guide, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.5.dp.toPx(), pathEffect = dash)
            if (snapY) drawLine(guide, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.5.dp.toPx(), pathEffect = dash)
            union(boxes[0])?.let { r ->
                val p = 8.dp.toPx()
                drawRoundRect(
                    Palette.Signal, Offset(r.left - p, r.top - p), Size(r.width() + 2 * p, r.height() + 2 * p),
                    CornerRadius(8.dp.toPx()), style = Stroke(1.5.dp.toPx(), pathEffect = dash),
                )
                if (showPct) drawIntoCanvas { cv ->
                    val tp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.WHITE; textSize = 13.dp.toPx(); textAlign = android.graphics.Paint.Align.CENTER
                    }
                    val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC000000.toInt() }
                    val label = "$pinchPct%"
                    val w = tp.measureText(label) + 16.dp.toPx()
                    val y = (r.top - p - 10.dp.toPx()).coerceAtLeast(22.dp.toPx())
                    cv.nativeCanvas.drawRoundRect(r.centerX() - w / 2, y - 18.dp.toPx(), r.centerX() + w / 2, y + 4.dp.toPx(), 11.dp.toPx(), 11.dp.toPx(), bg)
                    cv.nativeCanvas.drawText(label, r.centerX(), y - 2.dp.toPx(), tp)
                }
            }
        }
    }
}

private fun union(boxes: List<WordBox>): RectF? {
    if (boxes.isEmpty()) return null
    val r = RectF(boxes[0].rect)
    boxes.forEach { r.union(it.rect) }
    return r
}
