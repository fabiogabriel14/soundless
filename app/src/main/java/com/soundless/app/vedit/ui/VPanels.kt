package com.soundless.app.vedit.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle as UiTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.SoundlessApp
import com.soundless.app.ui.components.ParamFader
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.subtitles.ColorRow
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import com.soundless.app.vedit.Adjust
import com.soundless.app.vedit.Anim
import com.soundless.app.vedit.AnimKind
import com.soundless.app.vedit.Background
import com.soundless.app.vedit.Filters
import com.soundless.app.vedit.Panel
import com.soundless.app.vedit.Ratio
import com.soundless.app.vedit.Sel
import com.soundless.app.vedit.TextStyle
import com.soundless.app.vedit.TransitionKind
import com.soundless.app.vedit.VEditorViewModel
import com.soundless.app.vedit.VOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

private val titles = mapOf(
    Panel.Speed to "Velocidade", Panel.Volume to "Volume", Panel.Animation to "Animação", Panel.Filters to "Filtros",
    Panel.Adjust to "Ajustar", Panel.Transform to "Transformar", Panel.Stabilize to "Estabilizar", Panel.Transition to "Transição",
    Panel.TextEdit to "Texto", Panel.TextStyle to "Estilo do texto", Panel.Canvas to "Formato", Panel.Background to "Fundo",
    Panel.Captions to "Legendas automáticas", Panel.Stickers to "Figurinhas", Panel.Opacity to "Opacidade", Panel.Export to "Exportar",
)

@UnstableApi
@Composable
fun PanelHost(vm: VEditorViewModel, panel: Panel, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(max = 330.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(titles[panel] ?: "", style = Type.Title, modifier = Modifier.weight(1f))
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Ph.Check, "Concluir", tint = Palette.Signal, modifier = Modifier.size(22.dp))
            }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp)) {
            when (panel) {
                Panel.Speed -> SpeedPanel(vm)
                Panel.Volume -> VolumePanel(vm)
                Panel.Animation -> AnimationPanel(vm)
                Panel.Filters -> FiltersPanel(vm)
                Panel.Adjust -> AdjustPanel(vm)
                Panel.Transform -> TransformPanel(vm)
                Panel.Stabilize -> StabilizePanel(vm)
                Panel.Transition -> TransitionPanel(vm)
                Panel.TextEdit -> TextEditPanel(vm, onClose)
                Panel.TextStyle -> TextStylePanel(vm)
                Panel.Canvas -> CanvasPanel(vm)
                Panel.Background -> BackgroundPanel(vm)
                Panel.Captions -> CaptionsPanel(vm, onClose)
                Panel.Stickers -> StickersPanel(vm, onClose)
                Panel.Opacity -> OpacityPanel(vm)
                Panel.Export -> ExportPanel(vm, onClose)
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
fun Chip(label: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        label, style = Type.Label.copy(color = if (on) Palette.Bg else Palette.Text), maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(9.dp)).background(if (on) Palette.Signal else Palette.Raised).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun ActionText(label: String, onClick: () -> Unit) {
    Text(label, style = Type.Label.copy(color = Palette.Signal), modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp))
}

private fun pct(v: Float) = "${(v * 100).roundToInt()}%"
private fun secs(ms: Float) = String.format(Locale.US, "%.1fs", ms / 1000f)

// ------------------------------------------------------------------ clipe

@UnstableApi
@Composable
private fun SpeedPanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    val c = ui.project.clips.firstOrNull { it.id == (ui.sel as? Sel.Clip)?.id } ?: return
    Chips {
        listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 3f, 5f).forEach { s -> Chip("${fmtSpeed(s)}x", c.speed == s) { vm.updateClip(c.id, false) { it.copy(speed = s) } } }
    }
    Spacer(Modifier.height(10.dp))
    ParamFader("Velocidade", log2(c.speed), -3.3f..3.3f, 0f, { "${fmtSpeed(2f.pow(it))}x" }, { v ->
        val s = (2f.pow(v) * 20).roundToInt() / 20f
        vm.updateClip(c.id) { it.copy(speed = s.coerceIn(0.1f, 10f)) }
    }, bipolar = true)
    Text("Duração: ${secs(c.durationMs.toFloat())} · o som acompanha sem mudar o tom", style = Type.Small)
}

private fun fmtSpeed(s: Float) = if (s == s.toInt().toFloat()) s.toInt().toString() else String.format(Locale.US, "%.2f", s).trimEnd('0').trimEnd('.')

@UnstableApi
@Composable
private fun VolumePanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    when (val s = ui.sel) {
        is Sel.Clip -> {
            val c = ui.project.clips.firstOrNull { it.id == s.id } ?: return
            ParamFader("Volume", c.volume, 0f..2f, 1f, ::pct, { v -> vm.updateClip(c.id) { it.copy(volume = v) } })
            ParamFader("Aparecer aos poucos", c.fadeInMs.toFloat(), 0f..5000f, 0f, ::secs, { v -> vm.updateClip(c.id) { it.copy(fadeInMs = v.toInt()) } })
            ParamFader("Sumir aos poucos", c.fadeOutMs.toFloat(), 0f..5000f, 0f, ::secs, { v -> vm.updateClip(c.id) { it.copy(fadeOutMs = v.toInt()) } })
            Toggle("Reduzir ruído (IA)", c.denoise, { on -> vm.updateClip(c.id, false) { it.copy(denoise = on) } }, hint = "Limpa a voz deste clipe")
        }
        is Sel.Audio -> {
            val a = ui.project.audios.firstOrNull { it.id == s.id } ?: return
            ParamFader("Volume", a.volume, 0f..2f, 1f, ::pct, { v -> vm.updateAudio(a.id) { it.copy(volume = v) } })
            ParamFader("Aparecer aos poucos", a.fadeInMs.toFloat(), 0f..8000f, 0f, ::secs, { v -> vm.updateAudio(a.id) { it.copy(fadeInMs = v.toInt()) } })
            ParamFader("Sumir aos poucos", a.fadeOutMs.toFloat(), 0f..8000f, 0f, ::secs, { v -> vm.updateAudio(a.id) { it.copy(fadeOutMs = v.toInt()) } })
            Toggle("Reduzir ruído (IA)", a.denoise, { on -> vm.updateAudio(a.id, false) { it.copy(denoise = on) } })
        }
        else -> Text("Selecione um clipe ou áudio.", style = Type.Small)
    }
}

@UnstableApi
@Composable
private fun AnimationPanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    var outTab by remember { mutableStateOf(false) }
    val s = ui.sel
    val clip = (s as? Sel.Clip)?.let { x -> ui.project.clips.firstOrNull { it.id == x.id } }
    val over = (s as? Sel.Overlay)?.let { x -> ui.project.overlays.firstOrNull { it.id == x.id } }
    val cur: Anim? = if (outTab) clip?.animOut ?: over?.animOut else clip?.animIn ?: over?.animIn
    fun set(a: Anim?) {
        if (clip != null) vm.updateClip(clip.id, false) { if (outTab) it.copy(animOut = a) else it.copy(animIn = a) }
        if (over != null) vm.updateOverlay(over.id, false) { if (outTab) it.copy(animOut = a) else it.copy(animIn = a) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Entrada", !outTab) { outTab = false }
        Chip("Saída", outTab) { outTab = true }
    }
    Spacer(Modifier.height(10.dp))
    Chips {
        Chip("Nenhuma", cur == null) { set(null) }
        AnimKind.entries.forEach { k -> Chip(k.label, cur?.kind == k) { set(Anim(k, cur?.durMs ?: 500)) } }
    }
    if (cur != null) {
        Spacer(Modifier.height(8.dp))
        ParamFader("Duração", cur.durMs.toFloat(), 100f..2000f, 500f, ::secs, { v ->
            val a = cur.copy(durMs = v.toInt())
            if (clip != null) vm.updateClip(clip.id) { if (outTab) it.copy(animOut = a) else it.copy(animIn = a) }
            if (over != null) vm.updateOverlay(over.id) { if (outTab) it.copy(animOut = a) else it.copy(animIn = a) }
        })
    }
}

@UnstableApi
@Composable
private fun FiltersPanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    val thumbs by vm.thumbs.cache.collectAsState()
    val c = ui.project.clips.firstOrNull { it.id == (ui.sel as? Sel.Clip)?.id } ?: return
    val src = vm.thumbs.near(thumbs[c.uri], c.srcStartMs)
    var group by remember { mutableStateOf("Todos") }
    val groups = listOf("Todos") + Filters.all.map { it.group }.distinct()
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        groups.forEach { g -> Chip(g, group == g) { group = g } }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterCard("Nenhum", src, null, c.filter == null) { vm.updateClip(c.id, false) { it.copy(filter = null) } }
        Filters.all.filter { group == "Todos" || it.group == group }.forEach { f ->
            FilterCard(f.name, src, f, c.filter == f.id) { vm.updateClip(c.id, false) { it.copy(filter = f.id) } }
        }
    }
    if (c.filter != null) {
        Spacer(Modifier.height(8.dp))
        ParamFader("Intensidade", c.filterAmount, 0f..1f, 0.8f, ::pct, { v -> vm.updateClip(c.id) { it.copy(filterAmount = v) } })
    }
    ActionText("Aplicar a todos os clipes") { vm.applyFilterToAll(c.filter, c.filterAmount) }
}

@Composable
private fun FilterCard(name: String, src: Bitmap?, f: Filters.Filter?, on: Boolean, onClick: () -> Unit) {
    val img by produceState<Bitmap?>(null, src, f) {
        value = if (src == null) null else withContext(Dispatchers.Default) { runCatching { Filters.preview(src, f) }.getOrNull() }
    }
    Column(Modifier.width(64.dp).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(60.dp).clip(RoundedCornerShape(8.dp)).background(Palette.Raised)
                .then(if (on) Modifier.border(2.dp, Palette.Signal, RoundedCornerShape(8.dp)) else Modifier),
        ) {
            img?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            if (f == null) Icon(Ph.X, null, tint = Palette.TextDim, modifier = Modifier.align(Alignment.Center).size(20.dp))
        }
        Text(name, style = Type.Small.copy(color = if (on) Palette.Signal else Palette.TextDim), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@UnstableApi
@Composable
private fun AdjustPanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    val c = ui.project.clips.firstOrNull { it.id == (ui.sel as? Sel.Clip)?.id } ?: return
    val a = c.adjust
    fun set(f: (Adjust) -> Adjust) = vm.updateClip(c.id) { it.copy(adjust = f(it.adjust)) }
    val fmt: (Float) -> String = { "${it.roundToInt()}" }
    ParamFader("Brilho", a.brightness, -100f..100f, 0f, fmt, { v -> set { it.copy(brightness = v) } }, bipolar = true)
    ParamFader("Contraste", a.contrast, -100f..100f, 0f, fmt, { v -> set { it.copy(contrast = v) } }, bipolar = true)
    ParamFader("Saturação", a.saturation, -100f..100f, 0f, fmt, { v -> set { it.copy(saturation = v) } }, bipolar = true)
    ParamFader("Temperatura", a.temperature, -100f..100f, 0f, fmt, { v -> set { it.copy(temperature = v) } }, bipolar = true)
    ParamFader("Matiz (tom)", a.tint, -100f..100f, 0f, fmt, { v -> set { it.copy(tint = v) } }, bipolar = true)
    ParamFader("Cor", a.hue, -100f..100f, 0f, fmt, { v -> set { it.copy(hue = v) } }, bipolar = true)
    ParamFader("Vinheta", a.vignette, 0f..100f, 0f, fmt, { v -> set { it.copy(vignette = v) } })
    Row {
        ActionText("Redefinir") { vm.updateClip(c.id, false) { it.copy(adjust = Adjust()) } }
        ActionText("Aplicar a todos") { vm.applyAdjustToAll(c.adjust) }
    }
}

@UnstableApi
@Composable
private fun TransformPanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    val c = ui.project.clips.firstOrNull { it.id == (ui.sel as? Sel.Clip)?.id } ?: return
    Chips {
        Chip("Girar 90°", false) { vm.updateClip(c.id, false) { it.copy(turn = (it.turn + 90) % 360) } }
        Chip("Espelhar ↔", c.flipH) { vm.updateClip(c.id, false) { it.copy(flipH = !it.flipH) } }
        Chip("Espelhar ↕", c.flipV) { vm.updateClip(c.id, false) { it.copy(flipV = !it.flipV) } }
        Chip("Redefinir", false) { vm.updateClip(c.id, false) { it.copy(turn = 0, flipH = false, flipV = false, zoom = 1f, offX = 0f, offY = 0f) } }
    }
    Spacer(Modifier.height(8.dp))
    ParamFader("Zoom", c.zoom, 0.2f..4f, 1f, ::pct, { v -> vm.updateClip(c.id) { it.copy(zoom = v) } })
    ParamFader("Posição horizontal", c.offX, -1f..1f, 0f, { "${(it * 100).roundToInt()}" }, { v -> vm.updateClip(c.id) { it.copy(offX = v) } }, bipolar = true)
    ParamFader("Posição vertical", c.offY, -1f..1f, 0f, { "${(it * 100).roundToInt()}" }, { v -> vm.updateClip(c.id) { it.copy(offY = v) } }, bipolar = true)
    Text("Dica: com o clipe selecionado, arraste e faça pinça na prévia.", style = Type.Small)
}

@UnstableApi
@Composable
private fun StabilizePanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    val c = ui.project.clips.firstOrNull { it.id == (ui.sel as? Sel.Clip)?.id } ?: return
    val prog = ui.stabilizing[c.id]
    Chips {
        listOf("Desligado", "Mínimo", "Recomendado", "Máximo").forEachIndexed { i, l -> Chip(l, c.stabilize == i) { if (prog == null) vm.stabilize(c.id, i) } }
    }
    Spacer(Modifier.height(10.dp))
    if (prog != null) {
        androidx.compose.material3.LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth(), color = Palette.Signal, trackColor = Palette.Raised)
        Text("Analisando o movimento… ${(prog * 100).toInt()}%", style = Type.Small, modifier = Modifier.padding(top = 6.dp))
    } else {
        Text("Remove a tremida da câmera analisando cada quadro no aparelho. Quanto mais forte, mais o vídeo é ampliado para esconder as bordas.", style = Type.Small)
    }
}

@UnstableApi
@Composable
private fun TransitionPanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    val j = (ui.sel as? Sel.Joint)?.index ?: return
    val c = ui.project.clips.getOrNull(j + 1) ?: return
    Chips {
        Chip("Nenhuma", c.transitionIn == null) { vm.updateClip(c.id, false) { it.copy(transitionIn = null) } }
        TransitionKind.entries.forEach { k -> Chip(k.label, c.transitionIn == k) { vm.updateClip(c.id, false) { it.copy(transitionIn = k) } } }
    }
    if (c.transitionIn != null) {
        Spacer(Modifier.height(8.dp))
        ParamFader("Duração", c.transitionMs.toFloat(), 100f..1500f, 500f, ::secs, { v -> vm.updateClip(c.id) { it.copy(transitionMs = v.toInt()) } })
    }
    ActionText("Aplicar a todas as junções") { vm.applyTransitionToAll(c.transitionIn, c.transitionMs) }
}

// ------------------------------------------------------------------ texto

@UnstableApi
@Composable
private fun TextEditPanel(vm: VEditorViewModel, onClose: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val o = ui.project.overlays.firstOrNull { it.id == (ui.sel as? Sel.Overlay)?.id } ?: return
    val focus = remember { FocusRequester() }
    LaunchedEffect(o.id) { runCatching { focus.requestFocus() } }
    BasicTextField(
        value = o.text,
        onValueChange = { t -> vm.updateOverlay(o.id) { it.copy(text = t) } },
        textStyle = UiTextStyle(color = Palette.Text, fontSize = 18.sp),
        cursorBrush = SolidColor(Palette.Signal),
        modifier = Modifier.fillMaxWidth().focusRequester(focus).clip(RoundedCornerShape(10.dp)).background(Palette.Raised).padding(12.dp),
    )
    Spacer(Modifier.height(8.dp))
    Row {
        ActionText("Estilo") { vm.openPanel(Panel.TextStyle) }
        ActionText("Animação") { vm.openPanel(Panel.Animation) }
    }
}

/** Estilos prontos de texto (lembram os do CapCut). */
val textPresets: List<Pair<String, TextStyle>> = listOf(
    "Clássico" to TextStyle(strokeWidth = 8f),
    "Amarelo" to TextStyle(color = 0xFFFFE14D.toInt(), strokeWidth = 10f, uppercase = true),
    "Caixa" to TextStyle(color = 0xFF000000.toInt(), bgColor = 0xFFFFFFFF.toInt(), shadow = false),
    "Caixa preta" to TextStyle(bgColor = 0xCC000000.toInt(), shadow = false),
    "Neon" to TextStyle(color = 0xFF39FF14.toInt(), strokeColor = 0xFF003300.toInt(), strokeWidth = 6f),
    "Rosa" to TextStyle(color = 0xFFFF4FA3.toInt(), strokeColor = 0xFFFFFFFF.toInt(), strokeWidth = 8f, uppercase = true),
    "Vermelho" to TextStyle(color = 0xFFFFFFFF.toInt(), bgColor = 0xFFE53935.toInt(), shadow = false, uppercase = true),
    "Sombra" to TextStyle(strokeWidth = 0f, shadow = true, sizePct = 7f),
    "Grande" to TextStyle(strokeWidth = 12f, sizePct = 10f, uppercase = true),
    "Discreto" to TextStyle(sizePct = 4.5f, strokeWidth = 0f, shadow = true),
)

@UnstableApi
@Composable
private fun TextStylePanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    val o = ui.project.overlays.firstOrNull { it.id == (ui.sel as? Sel.Overlay)?.id } ?: return
    val fonts = (LocalContext.current.applicationContext as SoundlessApp).container.fonts
    val userFonts by fonts.user.collectAsState()
    val s = o.style
    fun set(f: (TextStyle) -> TextStyle) = vm.updateOverlay(o.id) { it.copy(style = f(it.style)) }
    fun setNow(f: (TextStyle) -> TextStyle) = vm.updateOverlay(o.id, false) { it.copy(style = f(it.style)) }
    Text("Modelos", style = Type.Overline)
    Spacer(Modifier.height(6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        textPresets.forEach { (name, st) ->
            Box(
                Modifier.size(width = 76.dp, height = 44.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF3A3F47)).clickable { setNow { st.copy(fontId = it.fontId) } },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    name, maxLines = 1, fontSize = 12.sp,
                    color = Color(st.color),
                    modifier = Modifier.then(st.bgColor?.let { Modifier.background(Color(it), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp) } ?: Modifier),
                )
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Text("Fonte", style = Type.Overline)
    Spacer(Modifier.height(6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (fonts.builtIn + userFonts).forEach { f ->
            val family = remember(f.id) { runCatching { FontFamily(fonts.typeface(f.id)) }.getOrNull() }
            Text(
                f.name, fontFamily = family, fontSize = 15.sp, maxLines = 1,
                color = if (s.fontId == f.id) Palette.Bg else Palette.Text,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (s.fontId == f.id) Palette.Signal else Palette.Raised)
                    .clickable { setNow { it.copy(fontId = f.id) } }.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    Text("Cor", style = Type.Overline)
    ColorRow(s.color, { c -> if (c != null) setNow { it.copy(color = c) } })
    Text("Contorno", style = Type.Overline)
    ColorRow(s.strokeColor, { c -> if (c != null) setNow { it.copy(strokeColor = c) } })
    ParamFader("Espessura do contorno", s.strokeWidth, 0f..24f, 0f, { "${it.roundToInt()}" }, { v -> set { it.copy(strokeWidth = v) } })
    Text("Fundo", style = Type.Overline)
    ColorRow(s.bgColor, { c -> setNow { it.copy(bgColor = c) } }, allowNone = true, noneLabel = "Sem")
    ParamFader("Tamanho", s.sizePct, 2f..20f, 6f, { String.format(Locale.US, "%.1f", it) }, { v -> set { it.copy(sizePct = v) } })
    ParamFader("Espaçamento", s.letterSpacing, -0.1f..0.5f, 0f, { String.format(Locale.US, "%.2f", it) }, { v -> set { it.copy(letterSpacing = v) } })
    Chips {
        Chip("Esquerda", s.align == 0) { setNow { it.copy(align = 0) } }
        Chip("Centro", s.align == 1) { setNow { it.copy(align = 1) } }
        Chip("Direita", s.align == 2) { setNow { it.copy(align = 2) } }
        Chip("MAIÚSCULAS", s.uppercase) { setNow { it.copy(uppercase = !it.uppercase) } }
        Chip("Sombra", s.shadow) { setNow { it.copy(shadow = !it.shadow) } }
    }
    if (o.caption) ActionText("Aplicar este estilo a todas as legendas") { vm.styleAllCaptions(o.style) }
}

@UnstableApi
@Composable
private fun OpacityPanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    val o = ui.project.overlays.firstOrNull { it.id == (ui.sel as? Sel.Overlay)?.id } ?: return
    ParamFader("Opacidade", o.opacity, 0f..1f, 1f, ::pct, { v -> vm.updateOverlay(o.id) { it.copy(opacity = v) } })
    ParamFader("Tamanho", o.scale, 0.1f..5f, 1f, ::pct, { v -> vm.updateOverlay(o.id) { it.copy(scale = v) } })
    ParamFader("Rotação", o.rotation, 0f..360f, 0f, { "${it.roundToInt()}°" }, { v -> vm.updateOverlay(o.id) { it.copy(rotation = v) } })
}

// ------------------------------------------------------------------ projeto

@UnstableApi
@Composable
private fun CanvasPanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    Chips {
        Ratio.entries.forEach { r -> Chip(r.label, ui.project.ratio == r) { vm.edit { it.copy(ratio = r) } } }
    }
    Spacer(Modifier.height(8.dp))
    Text("9:16 para TikTok, Reels e Shorts · 16:9 para YouTube · 1:1 e 4:5 para o feed.", style = Type.Small)
}

@UnstableApi
@Composable
private fun BackgroundPanel(vm: VEditorViewModel) {
    val ui by vm.ui.collectAsState()
    Chips {
        Background.entries.forEach { b -> Chip(b.label, ui.project.background == b) { vm.edit { it.copy(background = b) } } }
    }
    Spacer(Modifier.height(8.dp))
    Text("Aparece quando o vídeo não preenche o formato escolhido.", style = Type.Small)
}

@UnstableApi
@Composable
private fun CaptionsPanel(vm: VEditorViewModel, onClose: () -> Unit) {
    val ui by vm.ui.collectAsState()
    var style by remember { mutableStateOf(textPresets[1].second.copy(sizePct = 5.5f)) }
    val has = ui.project.overlays.any { it.caption }
    Text("Reconhece a fala de todos os clipes com a IA do aparelho e cria um texto por frase, sincronizado.", style = Type.Small)
    Spacer(Modifier.height(10.dp))
    Text("Estilo", style = Type.Overline)
    Spacer(Modifier.height(6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        textPresets.forEach { (name, st) -> Chip(name, style == st.copy(sizePct = 5.5f)) { style = st.copy(sizePct = 5.5f) } }
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(if (has) "Gerar de novo" else "Gerar legendas", true) { onClose(); vm.autoCaptions(style) }
        if (has) {
            Chip("Aplicar estilo", false) { vm.styleAllCaptions(style) }
            Chip("Remover", false) { vm.removeCaptions() }
        }
    }
}

private val emojis = (
    "😀 😂 🤣 😍 🥰 😎 🤩 🥳 😭 😱 🤯 😡 🤔 🙄 😴 🤫 🤭 😇 🤑 🤡 👀 👍 👎 👏 🙌 🙏 💪 🤝 ✌️ 🤞 👉 👈 👆 👇 ☝️ ✋ 👋 " +
        "🔥 💯 ✨ ⭐ 🌟 💥 💫 ⚡ 💣 🎉 🎊 🎁 🏆 🥇 💰 💸 💎 📈 📉 ✅ ❌ ⚠️ ❗ ❓ 💡 📌 📍 🔔 📢 💬 🗯️ 💭 " +
        "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 💔 💕 💖 😺 🐶 🐱 🦄 🐵 🌈 ☀️ 🌙 🌧️ ❄️ 🌊 🌸 🍀 🍕 🍔 🍟 ☕ 🍺 🎵 🎶 🎬 📸 🎮 🚀 ✈️ 🚗 ⏰ ⌛ 📱 💻"
    ).split(" ").filter { it.isNotBlank() }

@OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
private fun StickersPanel(vm: VEditorViewModel, onClose: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        emojis.forEach { e ->
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(8.dp)).clickable { vm.addSticker(e); onClose() }, contentAlignment = Alignment.Center) {
                Text(e, fontSize = 26.sp)
            }
        }
    }
}

@UnstableApi
@Composable
private fun ExportPanel(vm: VEditorViewModel, onClose: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val p = ui.project
    Text("Resolução", style = Type.Overline)
    Spacer(Modifier.height(6.dp))
    Chips {
        listOf(720, 1080, 1440, 2160).forEach { h -> Chip(if (h == 2160) "4K" else if (h == 1440) "2K" else "${h}p", p.exportHeight == h) { vm.edit { it.copy(exportHeight = h) } } }
    }
    Spacer(Modifier.height(8.dp))
    val (w, h) = p.canvasSize(p.exportHeight)
    val mb = p.durationMs / 1000.0 * (when (p.exportHeight) { 720 -> 5.0; 1080 -> 10.0; 1440 -> 16.0; else -> 35.0 }) / 8.0
    Text("$w × $h · ${com.soundless.app.ui.editor.fmtTime(p.durationMs)} · cerca de ${String.format(Locale.US, "%.0f", mb.coerceAtLeast(1.0))} MB", style = Type.Small)
    if (p.exportHeight >= 2160) Text("4K pode não funcionar em celulares mais simples.", style = Type.Small.copy(color = Palette.Raw))
    Spacer(Modifier.height(12.dp))
    Text(
        "Exportar vídeo", style = Type.Label.copy(color = Palette.Bg),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Signal)
            .clickable(enabled = p.clips.isNotEmpty()) { onClose(); vm.export(p.exportHeight) }.padding(14.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Suppress("unused")
private val unusedKind = VOverlay.Kind.Text
