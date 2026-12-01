package com.soundless.app.ui.editor

import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.Montage
import com.soundless.app.core.MontageClip
import com.soundless.app.core.Transition
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.SecondaryButton
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import com.soundless.app.ui.theme.card
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Ferramenta Clipes: a montagem do vídeo. Os clipes em fila (toque para aparar, mover,
 * dividir ou excluir), a transição entre eles e o botão de adicionar mais. Aparar e
 * excluir aparecem na hora; mover e adicionar juntam os clipes de novo num arquivo.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClipsTool(vm: EditorViewModel, u: EditorUi, positionMs: Long, onAddClips: () -> Unit, modifier: Modifier = Modifier) {
    val media = u.media ?: return
    val mt = remember(u.montage, u.trim, media) { vm.clips() } ?: return
    val visible = mt.visible
    val isMontage = u.montage != null
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var transitions by rememberSaveable { mutableStateOf(false) }
    // um clipe só: já vem selecionado (aparar é o que se faz com ele)
    val sel = visible.firstOrNull { it.clip.id == selected } ?: visible.singleOrNull()
    val busy = u.montageWork
    val total = visible.sumOf { it.clip.keptMs }

    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (visible.size == 1) "1 clipe" else "${visible.size} clipes", style = Type.Title)
                Text("Vídeo final ${fmtTime(total)}", style = Type.Small)
            }
            if (media.hasVideo) {
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(Palette.SignalDeep)
                        .border(1.dp, Palette.Signal.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .clickable(enabled = busy == null, onClick = onAddClips).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Ph.Plus, null, tint = Palette.Signal, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Adicionar clipe", style = Type.Label.copy(color = Palette.Signal))
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        busy?.let { w -> WorkCard(w.label, w.progress); Spacer(Modifier.height(12.dp)) }

        // fila de clipes, com a transição entre eles
        val list = rememberLazyListState()
        LazyRow(
            state = list,
            horizontalArrangement = Arrangement.spacedBy(0.dp),
            contentPadding = PaddingValues(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(visible, key = { _, p -> p.clip.id }) { i, p ->
                Row(Modifier.animateItem(), verticalAlignment = Alignment.CenterVertically) {
                    if (i > 0) Junction(u.edit.transition, transitions) { transitions = !transitions; selected = null }
                    val playing = positionMs >= p.kept.first && positionMs < p.kept.last
                    ClipCard(
                        p.clip, i + 1, selected = sel?.clip?.id == p.clip.id && visible.size > 1, playing = playing && visible.size > 1,
                    ) {
                        selected = if (selected == p.clip.id) null else p.clip.id
                        transitions = false
                        vm.seekTo(p.kept.first)
                    }
                }
            }
            if (media.hasVideo) item(key = "add") {
                Box(
                    Modifier.padding(start = 8.dp).size(width = 64.dp, height = 84.dp).clip(RoundedCornerShape(14.dp))
                        .border(1.dp, Palette.LineStrong, RoundedCornerShape(14.dp)).clickable(enabled = busy == null, onClick = onAddClips),
                    contentAlignment = Alignment.Center,
                ) { Icon(Ph.Plus, "Adicionar clipe", tint = Palette.TextDim, modifier = Modifier.size(22.dp)) }
            }
        }

        AnimatedVisibility(transitions && visible.size > 1, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(Modifier.padding(top = 14.dp)) {
                Overline("Transição entre os clipes")
                Text("Vale também para os cortes de pausas e vícios.", style = Type.Small, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Transition.None, Transition.Fade, Transition.Flash, Transition.Whip, Transition.Impact, Transition.Shake, Transition.PunchIn, Transition.Mix).forEach { t ->
                        Chip(t.label, u.edit.transition == t, { vm.updateEdit { it.copy(transition = t) }; if (t != Transition.None) vm.previewEffect() })
                    }
                }
                Text(u.edit.transition.detail, style = Type.Small, modifier = Modifier.padding(top = 8.dp))
            }
        }

        val p = sel
        if (p != null && !transitions) {
            Spacer(Modifier.height(16.dp))
            val c = p.clip
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (visible.size > 1) "Clipe ${visible.indexOf(p) + 1} · ${clipName(c.name)}" else "Aparar",
                    style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Text(secs(c.keptMs), style = Type.Value.copy(color = Palette.Signal))
            }
            Spacer(Modifier.height(10.dp))
            // o arquivo de trabalho tem o clipe inteiro: arrastar mostra o quadro na prévia
            val toFile: (Long) -> Long = { src -> p.atMs + (src - c.srcStart) }
            ClipTrimmer(
                c, enabled = busy == null,
                onPreview = { src -> vm.player.pause(); vm.seekTo(toFile(src)) },
                onTrim = { a, b -> vm.trimClip(c.id, a, b) },
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (media.hasVideo) {
                    val inside = positionMs > p.kept.first + 150 && positionMs < p.kept.last - 150
                    SecondaryButton(Ph.Scissors, "Dividir aqui", Modifier.weight(1f), enabled = busy == null && inside) {
                        if (vm.splitHere()) selected = null
                    }
                }
                if (isMontage && visible.size > 1) {
                    val i = visible.indexOf(p)
                    com.soundless.app.ui.components.IconBtn(Ph.CaretLeft, "Mover para a esquerda", { vm.moveClip(c.id, -1) }, enabled = busy == null && i > 0, outlined = true, size = 46.dp)
                    com.soundless.app.ui.components.IconBtn(Ph.CaretRight, "Mover para a direita", { vm.moveClip(c.id, 1) }, enabled = busy == null && i < visible.lastIndex, outlined = true, size = 46.dp)
                    com.soundless.app.ui.components.IconBtn(Ph.Trash, "Excluir clipe", { vm.removeClip(c.id); selected = null }, enabled = busy == null, outlined = true, size = 46.dp, tint = if (busy == null) Palette.Danger else null)
                }
            }
            if (media.hasVideo) {
                Text(
                    if (visible.size > 1) "Dividir corta o clipe no ponto em que o vídeo está. As setas mudam a ordem."
                    else "Dividir corta no ponto em que o vídeo está: depois dá para mudar a ordem ou tirar um pedaço.",
                    style = Type.Small, modifier = Modifier.padding(top = 10.dp),
                )
            }
        } else if (!transitions && visible.size > 1) {
            Text(
                "Toque num clipe para aparar, dividir, mudar de lugar ou excluir. Toque entre dois clipes para escolher a transição.",
                style = Type.Small, modifier = Modifier.padding(top = 14.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun WorkCard(label: String, progress: Float) {
    val a by animateFloatAsState(progress.coerceIn(0.02f, 1f), label = "work")
    Column(Modifier.fillMaxWidth().card(RoundedCornerShape(14.dp), selected = true).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Type.Label, modifier = Modifier.weight(1f))
            Text("${(progress * 100).toInt()}%", style = Type.Value.copy(color = Palette.Signal))
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Line)) {
            Box(Modifier.fillMaxWidth(a).fillMaxHeight().background(Palette.Signal))
        }
        Text("Suas legendas e ajustes vão junto. Só os clipes novos ganham legenda nova.", style = Type.Small, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Junction(t: Transition, open: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(width = 26.dp, height = 84.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 14.dp).background(Palette.LineStrong))
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(if (open || t != Transition.None) Palette.Signal else Palette.RaisedSolid)
                .border(1.dp, Palette.LineStrong, CircleShape).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (t == Transition.None) Ph.Sparkle else Ph.SparkleFill, "Transição: ${t.label}",
                tint = if (open || t != Transition.None) Palette.Bg else Palette.TextDim, modifier = Modifier.size(12.dp),
            )
        }
    }
}

@Composable
private fun ClipCard(c: MontageClip, number: Int, selected: Boolean, playing: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(ClipThumbs.cached(c.uri, c.inMs), c.uri, c.inMs) {
        value = withContext(Dispatchers.IO) { ClipThumbs.at(ctx, c.uri, c.inMs + 200) }
    }
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier.size(width = 84.dp, height = 84.dp).clip(shape).background(Palette.PanelSolid)
            .border(if (selected) 2.dp else 1.dp, if (selected) Palette.Signal else Palette.LineStrong, shape)
            .clickable(onClick = onClick),
    ) {
        bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)))))
        Text(
            "$number", style = Type.Value.copy(color = if (selected) Palette.Bg else Palette.Text),
            modifier = Modifier.padding(6.dp).clip(RoundedCornerShape(6.dp)).background(if (selected) Palette.Signal else Color.Black.copy(alpha = 0.5f)).padding(horizontal = 6.dp, vertical = 1.dp),
        )
        Text(secs(c.keptMs), style = Type.Value.copy(color = Color.White), modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
        if (playing) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(6.dp).clip(CircleShape).background(Palette.Signal))
    }
}

/**
 * Aparar: tira de quadros do trecho do clipe com duas alças. Arrastar mostra o quadro na
 * prévia; soltar aplica (na hora, sem montar de novo).
 */
@Composable
private fun ClipTrimmer(c: MontageClip, enabled: Boolean, onPreview: (Long) -> Unit, onTrim: (Long, Long) -> Unit) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    var inL by remember(c.id, c.inMs) { mutableLongStateOf(c.inMs) }
    var outL by remember(c.id, c.outMs) { mutableLongStateOf(c.outMs) }
    val clip by rememberUpdatedState(c)
    val n = 8
    val frames by produceState<List<Bitmap?>>(List(n) { null }, c.uri, c.srcStart, c.srcEnd) {
        val step = (c.srcEnd - c.srcStart) / n
        val got = MutableList<Bitmap?>(n) { null }
        for (k in 0 until n) {
            got[k] = withContext(Dispatchers.IO) { ClipThumbs.at(ctx, c.uri, c.srcStart + step * k + step / 2) }
            value = got.toList()
        }
    }
    Column {
        BoxWithConstraints(Modifier.fillMaxWidth().height(52.dp)) {
            val wPx = with(density) { maxWidth.toPx() }
            val len = (clip.srcEnd - clip.srcStart).coerceAtLeast(1)
            fun x(ms: Long) = (ms - clip.srcStart).toFloat() / len * wPx
            fun ms(px: Float) = clip.srcStart + (px / wPx * len).toLong().coerceIn(0, len)
            Row(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(Palette.PanelSolid)) {
                frames.forEach { b ->
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        b?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                }
            }
            val xs = with(density) { x(inL).toDp() }
            val xe = with(density) { x(outL).toDp() }
            // véu fora do trecho que fica
            Box(Modifier.width(xs).fillMaxHeight().clip(RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp)).background(Palette.Bg.copy(alpha = 0.7f)))
            Box(Modifier.offset(x = xe).width(maxWidth - xe).fillMaxHeight().background(Palette.Bg.copy(alpha = 0.7f)))
            // moldura e alças
            Box(Modifier.offset(x = xs).width((xe - xs).coerceAtLeast(2.dp)).fillMaxHeight().border(2.dp, Palette.Signal, RoundedCornerShape(10.dp)))
            listOf(xs to true, xe to false).forEach { (hx, start) ->
                Box(
                    Modifier.offset(x = if (start) hx else hx - 12.dp).width(12.dp).fillMaxHeight()
                        .clip(RoundedCornerShape(if (start) 10.dp else 0.dp, if (start) 0.dp else 10.dp, if (start) 0.dp else 10.dp, if (start) 10.dp else 0.dp))
                        .background(Palette.Signal),
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.width(2.dp).height(16.dp).clip(RoundedCornerShape(1.dp)).background(Palette.Bg)) }
            }
            Box(
                Modifier.fillMaxSize().pointerInput(enabled, clip.id) {
                    if (!enabled) return@pointerInput
                    var which = 0
                    val grab = 32.dp.toPx()
                    detectDragGestures(
                        onDragStart = { o ->
                            val ds = kotlin.math.abs(o.x - x(inL)); val de = kotlin.math.abs(o.x - x(outL))
                            which = when { ds <= grab && ds <= de -> 1; de <= grab -> 2; else -> 0 }
                        },
                        onDrag = { change, _ ->
                            if (which == 0) return@detectDragGestures
                            change.consume()
                            val t = ms(change.position.x)
                            if (which == 1) { inL = t.coerceIn(clip.srcStart, outL - 300); onPreview(inL) }
                            else { outL = t.coerceIn(inL + 300, clip.srcEnd); onPreview(outL - 30) }
                        },
                        onDragEnd = { if (which != 0) onTrim(inL, outL); which = 0 },
                        onDragCancel = { which = 0 },
                    )
                }.pointerInput(clip.id) { detectTapGestures { o -> onPreview(ms(o.x).coerceIn(inL, outL)) } },
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text("Início ${fmtTime(inL - c.srcStart, tenths = true)}", style = Type.Small, modifier = Modifier.weight(1f))
            Text("Fim ${fmtTime(outL - c.srcStart, tenths = true)}", style = Type.Small)
        }
    }
}

private fun secs(ms: Long): String = if (ms >= 60_000) fmtTime(ms) else String.format(Locale.US, "%.1f s", ms / 1000f).replace('.', ',')

private fun clipName(raw: String) = com.soundless.app.media.MediaProbe.friendlyName(raw).substringBeforeLast('.')

/** Miniaturas dos clipes (quadro do próprio arquivo de origem). */
object ClipThumbs {
    private val cache = LruCache<String, Bitmap>(80)

    fun cached(uri: String, ms: Long): Bitmap? = cache.get("$uri@${ms / 250}")

    fun at(context: android.content.Context, uri: String, ms: Long): Bitmap? {
        val key = "$uri@${ms / 250}"
        cache.get(key)?.let { return it }
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(context, Uri.parse(uri))
            // alguns decodificadores recusam miniaturas minúsculas: pede 240 e reduz aqui
            r.getScaledFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240)?.let { f ->
                val s = 160f / maxOf(f.width, f.height)
                if (s < 1f) Bitmap.createScaledBitmap(f, (f.width * s).toInt().coerceAtLeast(1), (f.height * s).toInt().coerceAtLeast(1), true).also { if (it !== f) f.recycle() } else f
            }?.also { cache.put(key, it) }
        } catch (e: Throwable) {
            null
        } finally {
            runCatching { r.release() }
        }
    }
}
