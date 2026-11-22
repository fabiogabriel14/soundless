package com.soundless.app.ui.subtitles

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.subtitles.SubtitleRenderer
import com.soundless.app.subtitles.WordBox

/**
 * Desenha a legenda do instante atual por cima do vídeo, com o MESMO renderizador
 * da exportação. Tocar numa palavra a seleciona para edição.
 */
@Composable
fun SubtitleOverlay(
    renderer: SubtitleRenderer,
    doc: SubtitleDoc,
    positionMs: Long,
    selected: Int?,
    onTapWord: ((Int?) -> Unit)?,
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    val cues = remember(doc) { doc.cues() }
    val boxes = remember { arrayOf<List<WordBox>>(emptyList()) }
    val tap by rememberUpdatedState(onTapWord)
    Canvas(
        modifier.then(
            if (onTapWord != null) Modifier.pointerInput(renderer) {
                val slop = 24.dp.toPx()
                detectTapGestures { o -> tap?.invoke(renderer.hitTest(boxes[0], o.x, o.y, slop)) }
            } else Modifier,
        ),
    ) {
        drawIntoCanvas { c ->
            boxes[0] = renderer.draw(c.nativeCanvas, size.width.toInt(), size.height.toInt(), doc, cues, positionMs, selected)
        }
    }
}
