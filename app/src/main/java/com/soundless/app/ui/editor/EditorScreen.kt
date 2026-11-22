package com.soundless.app.ui.editor

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.Monitor
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.LiveSpectrogram
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.Segmented
import com.soundless.app.ui.components.Timeline
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.subtitles.SubtitleHost
import com.soundless.app.ui.subtitles.SubtitleOverlay
import com.soundless.app.ui.subtitles.SubtitlesPanel
import com.soundless.app.ui.subtitles.SubtitlesViewModel
import androidx.compose.runtime.saveable.rememberSaveable
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import java.util.Locale

@OptIn(UnstableApi::class)
@Composable
fun EditorScreen(
    vm: EditorViewModel,
    onBack: () -> Unit,
    onExport: () -> Unit,
    onOpenQueue: () -> Unit,
    subs: SubtitlesViewModel,
    subHost: SubtitleHost,
) {
    val u by vm.ui.collectAsState()
    val su by subs.ui.collectAsState()
    val media = u.media ?: return
    var tab by rememberSaveable { mutableStateOf(0) }
    BackHandler { if (su.selected != null) subs.select(null) else onBack() }
    LaunchedEffect(media.uri) { subs.attach(media) }
    val doc = su.doc
    val stageOverlay: @Composable (Long) -> Unit = { pos ->
        if (doc != null && !doc.isEmpty) {
            SubtitleOverlay(
                subs.renderer, doc, pos, if (tab == 1) su.selected else null,
                onTapWord = if (tab == 1) { i -> subs.select(i); if (i != null) vm.player.pause() } else null,
            )
        }
    }

    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            position = vm.player.currentPosition
            playing = vm.player.isPlaying
            if (!playing) vm.live.meters.decay()
        }
    }

    val modeColor by animateColorAsState(
        when (u.monitor) { Monitor.Processed -> Palette.Signal; Monitor.Original -> Palette.Raw; Monitor.Removed -> Palette.Danger },
        label = "mode",
    )
    val removed = remember(u.analysis, u.export.silenceCut, u.trim) {
        val a = (u.analysis as? AnalysisState.Ready)?.analysis
        if (a == null || !u.export.silenceCut.enabled) emptyList() else {
            val keep = a.speechSegments(u.export.silenceCut, u.trim)
            val gaps = mutableListOf<LongRange>()
            var cursor = u.trim.startMs
            keep.forEach { if (it.first > cursor) gaps += cursor..it.first; cursor = it.last }
            val end = u.trim.end(media.durationMs)
            if (end > cursor) gaps += cursor..end
            gaps
        }
    }

    Column(Modifier.fillMaxSize()) {
        EditorTopBar(media, u.canUndo, u.canRedo, onBack, vm::undo, vm::redo, onOpenQueue, onExport)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(4.dp))
                if (media.hasVideo) {
                    VideoStage(vm, u.monitor, modeColor) { stageOverlay(position) }
                    Spacer(Modifier.height(12.dp))
                    Timeline(
                        u.peaks, media.durationMs, position, u.trim.startMs, u.trim.end(media.durationMs), modeColor,
                        vm::seekTo, vm::setTrim, Modifier.fillMaxWidth().height(56.dp), removed,
                    )
                } else {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Palette.Panel)
                            .border(1.dp, Palette.Line, RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 16.dp),
                    ) {
                        ModeBadge(u.monitor, modeColor)
                        Spacer(Modifier.height(12.dp))
                        Timeline(
                            u.peaks, media.durationMs, position, u.trim.startMs, u.trim.end(media.durationMs), modeColor,
                            vm::seekTo, vm::setTrim, Modifier.fillMaxWidth().height(128.dp), removed,
                        )
                        if (doc != null && !doc.isEmpty && tab == 1) {
                            // áudio sem vídeo: prévia da legenda num quadro 16:9
                            Spacer(Modifier.height(12.dp))
                            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.Black)) {
                                stageOverlay(position)
                            }
                        }
                    }
                }
                TimeRow(position, u.trim.startMs, u.trim.end(media.durationMs), media.durationMs)
                Spacer(Modifier.height(10.dp))
                TrimTools(
                    trimmed = !u.trim.isFull(media.durationMs),
                    loop = u.loop,
                    onIn = vm::markIn, onOut = vm::markOut, onClear = vm::clearTrim, onLoop = vm::toggleLoop,
                    onBack5 = { vm.nudge(-5000) }, onFwd5 = { vm.nudge(5000) },
                )
                Spacer(Modifier.height(14.dp))
                Transport(playing, u.monitor, vm::togglePlay, vm::setMonitor)
                Spacer(Modifier.height(14.dp))
                MeterPanel(vm, u.monitor, playing, u.spectrogram, vm::toggleSpectrogram)
            }
            TabBar(tab, doc?.isEmpty == false) { tab = it }
            if (tab == 0) AudioPanels(vm, u) else SubtitlesPanel(subs, media, subHost, position)
        }
    }
}

@Composable
private fun TabBar(tab: Int, hasSubs: Boolean, onTab: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp)) {
        listOf("Áudio" to Ph.Waveform, "Legendas" to Ph.Subtitles).forEachIndexed { i, (label, icon) ->
            val on = tab == i
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { onTab(i) }.padding(top = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = if (on) Palette.Text else Palette.TextFaint, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(label, style = Type.Label.copy(color = if (on) Palette.Text else Palette.TextFaint))
                    if (i == 1 && hasSubs) {
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.Signal))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(2.dp).background(if (on) Palette.Signal else Palette.Line))
            }
        }
    }
}

fun fmtTime(ms: Long, tenths: Boolean = false): String {
    val t = ms.coerceAtLeast(0)
    val s = t / 1000
    return if (tenths) String.format(Locale.US, "%02d:%02d.%d", s / 60, s % 60, (t % 1000) / 100)
    else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
}

@Composable
private fun EditorTopBar(
    media: MediaInfo,
    canUndo: Boolean,
    canRedo: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onQueue: () -> Unit,
    onExport: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(Ph.ArrowLeft, "Voltar", onBack)
        Column(Modifier.weight(1f).padding(start = 2.dp, end = 6.dp)) {
            Text(media.name, style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val ch = when (media.channels) { 1 -> "mono"; 2 -> "estéreo"; else -> "${media.channels} ch" }
            Text(
                "${fmtTime(media.durationMs)} · ${media.sampleRate / 1000} kHz · $ch",
                style = Type.Value.copy(color = Palette.TextFaint, fontSize = Type.Small.fontSize),
                maxLines = 1,
            )
        }
        IconBtn(Ph.ArrowUUpLeft, "Desfazer", onUndo, enabled = canUndo, size = 40.dp)
        IconBtn(Ph.ArrowUUpRight, "Refazer", onRedo, enabled = canRedo, size = 40.dp)
        IconBtn(Ph.Stack, "Fila de exportação", onQueue, size = 40.dp)
        Spacer(Modifier.width(4.dp))
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Signal)
                .clickable(onClick = onExport)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ph.Export, null, tint = Palette.Bg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Exportar", style = Type.Label.copy(color = Palette.Bg))
        }
    }
}

@Composable
fun ModeBadge(monitor: Monitor, color: Color) {
    Row(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Palette.Bg.copy(alpha = 0.75f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(monitor.label.uppercase(), style = Type.Overline.copy(color = color))
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoStage(vm: EditorViewModel, monitor: Monitor, modeColor: Color, overlay: @Composable () -> Unit) {
    var aspect by remember { mutableFloatStateOf(16f / 9f) }
    DisposableEffect(vm.player) {
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }
        }
        vm.player.addListener(l)
        val vs = vm.player.videoSize
        if (vs.width > 0 && vs.height > 0) aspect = vs.width * vs.pixelWidthHeightRatio / vs.height
        onDispose { vm.player.removeListener(l) }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .heightIn(max = 380.dp)
                .aspectRatio(aspect.coerceIn(0.5f, 2.4f))
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black),
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        player = vm.player
                    }
                },
                update = { it.player = vm.player },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
            overlay()
            Box(Modifier.padding(10.dp)) { ModeBadge(monitor, modeColor) }
        }
    }
}

@Composable
private fun TimeRow(pos: Long, start: Long, end: Long, duration: Long) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(fmtTime(pos, tenths = true), style = Type.Value.copy(color = Palette.Text))
        Spacer(Modifier.weight(1f))
        val trimmed = start > 0 || end < duration
        Text(
            if (trimmed) "${fmtTime(start)} → ${fmtTime(end)} · ${fmtTime(end - start)}" else fmtTime(duration),
            style = Type.Value.copy(color = if (trimmed) Palette.Signal else Palette.TextFaint),
        )
    }
}

@Composable
private fun TrimTools(
    trimmed: Boolean,
    loop: Boolean,
    onIn: () -> Unit,
    onOut: () -> Unit,
    onClear: () -> Unit,
    onLoop: () -> Unit,
    onBack5: () -> Unit,
    onFwd5: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolBtn("−5s", null, onBack5)
        ToolBtn("Início", Ph.ArrowLineLeft, onIn)
        ToolBtn("Fim", Ph.ArrowLineRight, onOut)
        ToolBtn("+5s", null, onFwd5)
        Spacer(Modifier.weight(1f))
        if (trimmed) IconBtn(Ph.X, "Remover corte", onClear, size = 38.dp, tint = Palette.TextDim)
        IconBtn(Ph.Repeat, "Repetir trecho", onLoop, active = loop, size = 38.dp)
    }
}

@Composable
private fun ToolBtn(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = Palette.TextDim, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(label, style = Type.Label.copy(color = Palette.TextDim))
    }
}

@Composable
private fun Transport(playing: Boolean, monitor: Monitor, onPlay: () -> Unit, onMonitor: (Monitor) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(Palette.Text).clickable(onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) Ph.PauseFill else Ph.PlayFill, if (playing) "Pausar" else "Tocar", tint = Palette.Bg, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Overline("Ouvir", Modifier.padding(start = 2.dp, bottom = 4.dp))
            Segmented(
                Monitor.entries.toList(), monitor,
                label = { it.label },
                onSelect = onMonitor,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun MeterPanel(vm: EditorViewModel, monitor: Monitor, playing: Boolean, spectro: Boolean, onSpectro: () -> Unit) {
    val m = vm.live.meters
    var inDb by remember { mutableFloatStateOf(-90f) }
    var outDb by remember { mutableFloatStateOf(-90f) }
    var red by remember { mutableFloatStateOf(0f) }
    var gr by remember { mutableFloatStateOf(0f) }
    var lufs by remember { mutableFloatStateOf(-70f) }
    var engineError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            inDb = m.inputDb; outDb = m.outputDb; red = m.reductionDb; gr = m.gainReductionDb; lufs = m.shortTermLufs
            engineError = vm.live.engineError
        }
    }
    fun lvl(db: Float) = ((db + 60f) / 60f).coerceIn(0f, 1f)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        engineError?.let {
            Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Ph.WarningCircleFill, null, tint = Palette.Danger, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(it, style = Type.Small.copy(color = Palette.Text))
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Stat("Ruído removido", if (monitor != Monitor.Processed) "—" else String.format(Locale.US, "%.1f", red), "dB", Palette.Signal, Modifier.weight(1f))
            Stat("Loudness (3 s)", if (lufs <= -69f || !playing) "—" else String.format(Locale.US, "%.1f", lufs), "LUFS", Palette.Text, Modifier.weight(1f))
            Stat("Nivelador", String.format(Locale.US, "−%.1f", gr.coerceAtLeast(0f)), "dB", Palette.TextDim, Modifier.weight(0.8f))
        }
        Spacer(Modifier.height(14.dp))
        MeterRow("IN", lvl(inDb), Palette.Raw, inDb)
        Spacer(Modifier.height(8.dp))
        MeterRow("OUT", lvl(outDb), if (monitor == Monitor.Processed) Palette.Signal else if (monitor == Monitor.Removed) Palette.Danger else Palette.Raw, outDb)
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onSpectro).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ph.ChartBar, null, tint = if (spectro) Palette.Signal else Palette.TextFaint, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (spectro) "Ocultar espectrograma" else "Mostrar espectrograma", style = Type.Small.copy(color = Palette.TextDim))
        }
        if (spectro) {
            Spacer(Modifier.height(6.dp))
            LiveSpectrogram(vm.live.specIn, vm.live.specOut, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Stat(label: String, value: String, unit: String, color: Color, modifier: Modifier) {
    Column(modifier) {
        Overline(label)
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = Type.Title.copy(fontFamily = Type.Value.fontFamily, color = color))
            Text(" $unit", style = Type.Small, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}

@Composable
private fun MeterRow(label: String, level: Float, color: Color, db: Float) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Type.Overline, modifier = Modifier.width(34.dp))
        com.soundless.app.ui.components.SegmentMeter(level, color, Modifier.weight(1f))
        Text(
            if (db <= -89f) "  −∞" else String.format(Locale.US, "%4.0f", db),
            style = Type.Value.copy(color = Palette.TextFaint),
            modifier = Modifier.width(44.dp).padding(start = 8.dp),
        )
    }
}
