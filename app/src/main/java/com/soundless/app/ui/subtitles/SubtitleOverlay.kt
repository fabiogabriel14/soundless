package com.soundless.app.ui.subtitles

import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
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
) {
    val cues = remember(doc) { doc.cues() }
    val boxes = remember { arrayOf<List<WordBox>>(emptyList()) }
    val latestDoc by rememberUpdatedState(doc)
    val latestCues by rememberUpdatedState(cues)
    val latestPos by rememberUpdatedState(positionMs)
    val edit by rememberUpdatedState(editing)
    val haptics = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    var snapX by remember { mutableStateOf(false) }
    var snapY by remember { mutableStateOf(false) }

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
            var cue: Cue? = null
            var cx = 0f
            var cy = 0f
            detectDragGestures(
                onDragStart = { o ->
                    val c = latestDoc.cueAt(latestPos, latestCues)
                    val bounds = union(boxes[0])
                    val grab = 32.dp.toPx()
                    // só começa a arrastar se o dedo estiver sobre a legenda
                    cue = if (c != null && bounds != null && o.x in bounds.left - grab..bounds.right + grab && o.y in bounds.top - grab..bounds.bottom + grab) c else null
                    cue?.let {
                        val (x, y) = latestDoc.cuePosition(it)
                        cx = x; cy = y
                        dragging = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                },
                onDragEnd = { if (cue != null) edit?.onMoveEnd?.invoke(); cue = null; dragging = false; snapX = false; snapY = false },
                onDragCancel = { cue = null; dragging = false; snapX = false; snapY = false },
            ) { change, d ->
                val c = cue ?: return@detectDragGestures
                change.consume()
                cx += d.x / size.width
                cy += d.y / size.height
                // ímã no centro horizontal e no centro vertical
                val nx = if (abs(cx - 0.5f) < 0.025f) 0.5f else cx
                val ny = if (abs(cy - 0.5f) < 0.02f) 0.5f else cy
                if ((nx == 0.5f) != snapX || (ny == 0.5f) != snapY) {
                    if (nx == 0.5f && !snapX || ny == 0.5f && !snapY) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                snapX = nx == 0.5f
                snapY = ny == 0.5f
                edit?.onMove?.invoke(c.wordIdx.first(), nx, ny)
            }
        }

    Canvas(modifier.then(gestures)) {
        drawIntoCanvas { c ->
            boxes[0] = renderer.draw(c.nativeCanvas, size.width.toInt(), size.height.toInt(), doc, cues, positionMs, selected, outputMs)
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
