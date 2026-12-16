package com.soundless.app.ui.editor

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soundless.app.core.CamFx
import com.soundless.app.core.CamMove
import com.soundless.app.core.Ease
import com.soundless.app.ui.components.AppDialog
import com.soundless.app.ui.components.TimelineView
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlin.math.abs
import kotlin.math.max

/** Cor de cada tipo de efeito na faixa (o mesmo tipo, a mesma cor). */
fun fxColor(m: CamMove): Color = when (m) {
    CamMove.PushBack, CamMove.PushStay, CamMove.Impact -> Color(0xFFFFD43B)
    CamMove.Flash -> Color(0xFFE5E7EB)
    CamMove.Shake -> Color(0xFFFB923C)
    CamMove.Whip -> Color(0xFF60A5FA)
}

/** Nome curto para caber no bloco. */
fun fxShort(m: CamMove): String = when (m) {
    CamMove.PushBack -> "Aproximar"
    CamMove.PushStay -> "Aproximar e ficar"
    CamMove.Impact -> "Impacto"
    CamMove.Flash -> "Flash"
    CamMove.Shake -> "Tremida"
    CamMove.Whip -> "Chicote"
}

/** Muda a duração total mantendo a proporção entre chegar, ficar e voltar. */
fun CamFx.withTotal(totalMs: Long): CamFx {
    val cur = (endMs - atMs).coerceAtLeast(1)
    val t = totalMs.coerceIn(120, 20_000)
    val f = t.toFloat() / cur
    return copy(
        inMs = (inMs * f).toInt().coerceAtLeast(40),
        holdMs = if (move.hasHold) (holdMs * f).toInt().coerceAtLeast(0) else holdMs,
        outMs = if (move.hasOut) (outMs * f).toInt().coerceAtLeast(40) else outMs,
    )
}

/**
 * Faixa de efeitos, logo abaixo da linha do tempo e alinhada com ela: cada efeito é um bloco
 * com nome. Tocar seleciona; no selecionado, as alças mudam o começo e o fim, e arrastar o
 * corpo muda o lugar.
 */
@Composable
fun FxLane(
    fx: List<CamFx>,
    selected: Int,
    view: TimelineView,
    onSelect: (Int) -> Unit,
    onChange: (Int, CamFx) -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val list by rememberUpdatedState(fx)
    val sel by rememberUpdatedState(selected)
    val haptics = LocalHapticFeedback.current
    val label = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    }
    Canvas(
        modifier.fillMaxWidth().height(26.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val w = size.width.toFloat()
                    val handle = 16.dp.toPx()
                    val x0 = down.position.x
                    // o que está debaixo do dedo
                    val hit = list.indices.lastOrNull { k ->
                        val a = view.xOf(list[k].atMs, w); val b = view.xOf(list[k].endMs, w)
                        x0 >= a - 6f && x0 <= max(b, a + 24f) + 6f
                    }
                    val s = sel
                    val mode = if (s in list.indices) {
                        val a = view.xOf(list[s].atMs, w); val b = view.xOf(list[s].endMs, w)
                        when {
                            abs(x0 - a) <= handle -> 1
                            abs(x0 - b) <= handle -> 2
                            x0 in a..b -> 3
                            else -> 0
                        }
                    } else 0
                    val start = if (s in list.indices) list[s] else null
                    var moved = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull() ?: break
                        if (!c.pressed) break
                        val dx = c.position.x - x0
                        if (!moved && abs(dx) > viewConfiguration.touchSlop && mode != 0) {
                            moved = true; haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        if (moved && start != null) {
                            val dms = (dx / w * view.visible()).toLong()
                            val next = when (mode) {
                                1 -> { // começo: o fim fica onde está
                                    val newAt = (start.atMs + dms).coerceIn(0, start.endMs - 120)
                                    start.copy(atMs = newAt).withTotal(start.endMs - newAt)
                                }
                                2 -> start.withTotal(start.endMs - start.atMs + dms)
                                else -> start.copy(atMs = (start.atMs + dms).coerceAtLeast(0))
                            }
                            onChange(s, next)
                            onSeek(if (mode == 2) next.endMs else next.atMs)
                            c.consume()
                        }
                    }
                    if (!moved) {
                        if (hit != null) { onSelect(hit); onSeek(list[hit].atMs) } else onSelect(-1)
                    }
                }
            },
    ) {
        val w = size.width; val h = size.height
        drawRoundRect(Palette.Panel, Offset(0f, 0f), Size(w, h), CornerRadius(8.dp.toPx()))
        if (fx.isEmpty()) {
            label.textSize = 10.5.dp.toPx(); label.color = Palette.TextFaint.toArgb()
            drawContext.canvas.nativeCanvas.drawText("Efeitos: toque em + Efeito para adicionar", 10.dp.toPx(), h / 2 + 4.dp.toPx(), label)
            return@Canvas
        }
        fx.forEachIndexed { k, f ->
            val a = view.xOf(f.atMs, w); val b = max(view.xOf(f.endMs, w), a + 6.dp.toPx())
            if (b < 0f || a > w) return@forEachIndexed
            val on = k == selected
            val col = fxColor(f.move)
            val top = 3.dp.toPx(); val bh = h - 6.dp.toPx()
            drawRoundRect(col.copy(alpha = if (on) 0.38f else 0.2f), Offset(a, top), Size(b - a, bh), CornerRadius(6.dp.toPx()))
            drawRoundRect(col.copy(alpha = if (on) 1f else 0.7f), Offset(a, top), Size(b - a, bh), CornerRadius(6.dp.toPx()), style = Stroke(if (on) 2.dp.toPx() else 1.dp.toPx()))
            // nome, se couber
            label.textSize = 10.5.dp.toPx(); label.color = Palette.Text.toArgb()
            val name = fxShort(f.move)
            val tw = label.measureText(name)
            if (b - a > tw + 12.dp.toPx()) drawContext.canvas.nativeCanvas.drawText(name, a + 6.dp.toPx(), top + bh / 2 + 3.5.dp.toPx(), label)
            if (on) { // alças
                val hw = 5.dp.toPx()
                drawRoundRect(col, Offset(a - hw / 2, top - 1f), Size(hw, bh + 2f), CornerRadius(2.dp.toPx()))
                drawRoundRect(col, Offset(b - hw / 2, top - 1f), Size(hw, bh + 2f), CornerRadius(2.dp.toPx()))
            }
        }
    }
}

/** Nome e duração do efeito que está passando, por cima do vídeo. */
@Composable
fun FxNowPill(fx: List<CamFx>, positionMs: Long) {
    val f = fx.lastOrNull { positionMs >= it.atMs && positionMs < it.endMs } ?: return
    Box(Modifier.fillMaxSize().padding(bottom = 10.dp), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.6f))
                .border(1.dp, fxColor(f.move).copy(alpha = 0.8f), RoundedCornerShape(50))
                .padding(horizontal = 9.dp, vertical = 3.dp),
        ) {
            Text("${fxShort(f.move)} · ${String.format(java.util.Locale.US, "%.1f s", (f.endMs - f.atMs) / 1000f).replace('.', ',')}",
                style = Type.Small.copy(color = Color.White, fontSize = 11.sp), maxLines = 1, softWrap = false)
        }
    }
}

/** Efeitos prontos da biblioteca (o que o cartão mostra é o que entra). */
val fxLibrary: List<Pair<String, CamFx>> = listOf(
    "Aproximar e voltar" to CamFx(0, CamMove.PushBack, 0.4f, 500, 1200, 500, Ease.Smooth),
    "Zoom rápido e volta" to CamFx(0, CamMove.PushBack, 0.5f, 200, 1100, 200, Ease.Speed),
    "Aproximar devagar" to CamFx(0, CamMove.PushBack, 0.25f, 2500, 400, 900, Ease.Linear),
    "Aproximar e ficar" to CamFx(0, CamMove.PushStay, 0.35f, 600, 0, 0, Ease.SlowEnd),
    "Impacto" to CamFx(0, CamMove.Impact, 0.6f, 300, 0, 0, Ease.SlowEnd),
    "Flash" to CamFx(0, CamMove.Flash, 0.7f, 220, 0, 0, Ease.Linear),
    "Chicote" to CamFx(0, CamMove.Whip, 0.7f, 260, 0, 0, Ease.SlowEnd),
    "Tremida" to CamFx(0, CamMove.Shake, 0.6f, 350, 0, 0, Ease.Linear),
)

/**
 * Biblioteca: cada cartão roda o efeito sobre um quadro do próprio vídeo, com o mesmo motor
 * de movimento da exportação. Tocar aplica no cursor.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun FxLibraryDialog(vm: EditorViewModel, onPick: (CamFx) -> Unit, onClose: () -> Unit) {
    val media = vm.ui.value.media
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pos = vm.player.currentPosition
    val frame by produceState<android.graphics.Bitmap?>(null, media?.uri) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(ctx, media!!.uri)
                    r.getScaledFrameAtTime(pos * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 360, 640)
                } finally { r.release() }
            }.getOrNull()
        }
    }
    val loop = rememberInfiniteTransition(label = "fxlib")
    val t by loop.animateFloat(0f, 3200f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "t")
    AppDialog(onClose) {
        Text("Escolha um efeito", style = Type.Title)
        Text("Entra no ponto do cursor. Depois é só ajustar o bloco na faixa.", style = Type.Small, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
        fxLibrary.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (name, tpl) ->
                    val plan = remember(tpl) {
                        com.soundless.app.core.MotionPlan(listOf(0L..3200L), com.soundless.app.core.VideoEdit(fx = listOf(tpl.copy(atMs = 400)), fxManual = true), emptyList(), null)
                    }
                    val st = remember { com.soundless.app.core.MotionState() }
                    plan.at(t.toLong(), st)
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Palette.Panel)
                            .clickable { onPick(tpl) }.padding(6.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
                            frame?.let { bmp ->
                                Image(
                                    bmp.asImageBitmap(), null, contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().graphicsLayer {
                                        scaleX = st.scale; scaleY = st.scale
                                        translationX = st.jx * size.width * 0.5f
                                        translationY = st.jy * size.height * 0.5f
                                    },
                                )
                            } ?: Text("prévia", style = Type.Small, modifier = Modifier.align(Alignment.Center))
                            if (st.flash > 0.01f) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = st.flash.coerceIn(0f, 1f))))
                        }
                        Text(name, style = Type.Label, modifier = Modifier.padding(top = 6.dp, start = 2.dp))
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        }
    }
}
