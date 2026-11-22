package com.limpasom.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.limpasom.app.EditorViewModel
import com.limpasom.app.audio.CleanSettings
import com.limpasom.app.audio.Engine
import com.limpasom.app.audio.Presets
import com.limpasom.app.media.MediaInfo
import com.limpasom.app.ui.components.ParamFader
import com.limpasom.app.ui.components.Section
import com.limpasom.app.ui.components.SegmentMeter
import com.limpasom.app.ui.components.Segmented
import com.limpasom.app.ui.components.Toggle
import com.limpasom.app.ui.components.Waveform
import com.limpasom.app.ui.icons.Ph
import com.limpasom.app.ui.theme.Palette
import com.limpasom.app.ui.theme.Type
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
@Composable
fun EditorScreen(vm: EditorViewModel, media: MediaInfo, onExport: () -> Unit) {
    BackHandler { vm.close() }
    val s by vm.settings.collectAsState()
    val preset by vm.preset.collectAsState()
    val original by vm.original.collectAsState()
    val peaks by vm.peaks.collectAsState()

    // Estado de reprodução amostrado a cada quadro
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(media.durationMs) }
    var playing by remember { mutableStateOf(false) }
    var looping by remember { mutableStateOf(vm.player.repeatMode == Player.REPEAT_MODE_ONE) }
    var inDb by remember { mutableFloatStateOf(-90f) }
    var outDb by remember { mutableFloatStateOf(-90f) }
    var redDb by remember { mutableFloatStateOf(0f) }
    var grDb by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            val p = vm.player
            position = p.currentPosition
            if (p.duration > 0) duration = p.duration
            playing = p.isPlaying
            looping = p.repeatMode == Player.REPEAT_MODE_ONE
            val m = vm.meters
            if (playing) {
                inDb = m.inputDb; outDb = m.outputDb; redDb = m.reductionDb; grDb = m.gainReductionDb
            } else {
                inDb = (inDb - 1.5f).coerceAtLeast(-90f); outDb = (outDb - 1.5f).coerceAtLeast(-90f)
            }
        }
    }

    val modeColor by animateColorAsState(if (original) Palette.Raw else Palette.Signal, label = "mode")

    Column(Modifier.fillMaxSize()) {
        TopBar(media, onClose = vm::close, onExport = onExport)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(4.dp))
                if (media.hasVideo) {
                    VideoStage(vm, original, modeColor)
                    Spacer(Modifier.height(12.dp))
                    Waveform(peaks, progress(position, duration), modeColor, vm::seekFraction, Modifier.fillMaxWidth().height(48.dp))
                } else {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Palette.Panel)
                            .border(1.dp, Palette.Line, RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 18.dp),
                    ) {
                        Column {
                            ModeBadge(original, modeColor)
                            Spacer(Modifier.height(14.dp))
                            Waveform(peaks, progress(position, duration), modeColor, vm::seekFraction, Modifier.fillMaxWidth().height(120.dp))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(fmtTime(position), style = Type.Value.copy(color = Palette.TextDim))
                    Spacer(Modifier.weight(1f))
                    Text(fmtTime(duration), style = Type.Value.copy(color = Palette.TextFaint))
                }

                Spacer(Modifier.height(14.dp))
                Transport(
                    playing = playing,
                    looping = looping,
                    original = original,
                    onPlay = vm::togglePlay,
                    onLoop = vm::toggleLoop,
                    onOriginal = vm::setOriginal,
                )

                Spacer(Modifier.height(16.dp))
                MeterPanel(inDb, outDb, redDb, grDb, original)

                Spacer(Modifier.height(22.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("PRESETS", style = Type.Overline, modifier = Modifier.weight(1f))
                    Text(if (preset == null) "personalizado" else "", style = Type.Overline.copy(color = Palette.Signal))
                }
            }
            ControlPanels(s, preset, vm)
        }
    }
}

/** Presets + todos os painéis de controle. */
@Composable
fun ControlPanels(s: CleanSettings, preset: String?, vm: EditorViewModel) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(top = 10.dp),
    ) {
        items(Presets) { p ->
            val on = p.name == preset
            Column(
                Modifier
                    .width(158.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (on) Palette.SignalDeep else Palette.Panel)
                    .border(1.dp, if (on) Palette.Signal.copy(alpha = 0.55f) else Palette.Line, RoundedCornerShape(12.dp))
                    .clickable { vm.applyPreset(p) }
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text), modifier = Modifier.weight(1f))
                    if (on) Icon(Ph.Check, null, tint = Palette.Signal, modifier = Modifier.size(14.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text(p.description, style = Type.Small, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val ai = s.engine != Engine.Off
        Section(
            "Redução de ruído",
            Ph.Cpu,
            when (s.engine) {
                Engine.Off -> "IA desligada"
                else -> "${s.engine.label} · ${fmtReduction(s.reductionDb)} · mix ${pct(s.mix)}"
            },
            initiallyOpen = true,
        ) {
            Spacer(Modifier.height(8.dp))
            Segmented(
                Engine.entries.toList(), s.engine,
                label = { when (it) { Engine.DeepFilter -> "DeepFilter"; Engine.RNNoise -> "RNNoise"; Engine.Off -> "Sem IA" } },
                onSelect = { e -> vm.update { it.copy(engine = e) } },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(s.engine.caption, style = Type.Small, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
            ParamFader(
                "Intensidade", s.reductionDb, 6f..100f, 100f, ::fmtReduction,
                { v -> vm.update { it.copy(reductionDb = v) } },
                hint = "Quanto o ruído pode ser abaixado. Valores menores soam mais naturais.",
                enabled = ai, step = 1f,
            )
            ParamFader(
                "Mistura com o original", s.mix, 0f..1f, 1f, ::pct,
                { v -> vm.update { it.copy(mix = v) } }, enabled = ai, step = 0.01f,
            )
            ParamFader(
                "Pós-filtro", s.postFilter, 0f..0.05f, 0f,
                { if (it <= 0f) "desl." else pct(it / 0.05f) },
                { v -> vm.update { it.copy(postFilter = v) } },
                hint = "Remove o resíduo que sobra entre as palavras. Exagerado, afina a voz.",
                enabled = s.engine == Engine.DeepFilter, step = 0.0005f,
            )
            Spacer(Modifier.height(6.dp))
            Text("AJUSTE FINO DA IA", style = Type.Overline, modifier = Modifier.padding(top = 4.dp))
            ParamFader(
                "Sensibilidade a ruído", s.noiseFloorDb, -25f..0f, -15f,
                { String.format(Locale.US, "%+.0f dB", it) },
                { v -> vm.update { it.copy(noiseFloorDb = v) } },
                hint = "Mais alto = trechos fracos são tratados como ruído e silenciados.",
                enabled = s.engine == Engine.DeepFilter, step = 1f,
            )
            ParamFader(
                "Preservar voz limpa", s.preserveDb, 10f..40f, 35f,
                { String.format(Locale.US, "%.0f dB", it) },
                { v -> vm.update { it.copy(preserveDb = v) } },
                hint = "Trechos com SNR acima deste valor passam intactos. Mais baixo = mais natural.",
                enabled = s.engine == Engine.DeepFilter, step = 1f,
            )
        }

        Section(
            "Limpeza",
            Ph.FunnelSimple,
            "passa-alta ${fmtHpf(s.highPassHz)} · gate ${fmtGate(s.gateDb)}",
        ) {
            ParamFader(
                "Corte de graves", s.highPassHz, 20f..300f, 60f, ::fmtHpf,
                { v -> vm.update { it.copy(highPassHz = v) } },
                hint = "Tira ronco, vento e batidas no microfone. 80–120 Hz para voz.", step = 5f,
            )
            ParamFader(
                "Noise gate", s.gateDb, -80f..-20f, CleanSettings.GATE_OFF, ::fmtGate,
                { v -> vm.update { it.copy(gateDb = v) } },
                hint = "Silencia o que fica abaixo do limiar entre as frases.", step = 1f,
            )
        }

        Section(
            "Timbre",
            Ph.Equalizer,
            listOf(s.lowDb, s.mudDb, s.presenceDb, s.airDb).joinToString(" · ") { db(it) },
        ) {
            ParamFader("Graves · 120 Hz", s.lowDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(lowDb = v) } }, bipolar = true, step = 0.5f)
            ParamFader(
                "Embolado · 300 Hz", s.mudDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(mudDb = v) } },
                bipolar = true, step = 0.5f, hint = "Reduzir deixa a voz menos abafada.",
            )
            ParamFader(
                "Presença · 3,5 kHz", s.presenceDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(presenceDb = v) } },
                bipolar = true, step = 0.5f, hint = "Inteligibilidade: a voz \"chega na frente\".",
            )
            ParamFader("Brilho · 10 kHz", s.airDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(airDb = v) } }, bipolar = true, step = 0.5f)
        }

        Section(
            "Dinâmica e saída",
            Ph.Gauge,
            "nivelar ${s.leveling.roundToInt()}% · ganho ${db(s.outputGainDb)} · limitador ${if (s.limiter) "lig." else "desl."}",
        ) {
            ParamFader(
                "Nivelar voz", s.leveling, 0f..100f, 0f, { "${it.roundToInt()}%" },
                { v -> vm.update { it.copy(leveling = v) } },
                hint = "Compressor: aproxima falas baixas e altas.", step = 1f,
            )
            ParamFader(
                "Ganho de saída", s.outputGainDb, -12f..12f, 0f, ::db,
                { v -> vm.update { it.copy(outputGainDb = v) } }, bipolar = true, step = 0.5f,
            )
            Toggle("Limitador −1 dB", s.limiter, { on -> vm.update { it.copy(limiter = on) } }, hint = "Impede distorção nos picos.")
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
                .clickable { vm.applyPreset(Presets.firstOrNull { it.name == preset } ?: Presets.first()) }
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ph.ArrowCounterClockwise, null, tint = Palette.TextDim, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(10.dp))
            Text("Restaurar preset", style = Type.Label, modifier = Modifier.weight(1f))
            Text("toque duplo num controle = padrão", style = Type.Small)
        }
        Spacer(Modifier.height(24.dp))
    }
}

fun fmtReduction(v: Float) = if (v >= 99.5f) "máx." else String.format(Locale.US, "−%.0f dB", v)
fun fmtHpf(v: Float) = if (v <= CleanSettings.HPF_OFF + 1) "desl." else "${v.roundToInt()} Hz"
fun fmtGate(v: Float) = if (v <= CleanSettings.GATE_OFF + 0.5f) "desl." else String.format(Locale.US, "%.0f dB", v)
fun pct(v: Float) = "${(v * 100).roundToInt()}%"
fun db(v: Float) = if (kotlin.math.abs(v) < 0.05f) "0 dB" else String.format(Locale.US, "%+.1f dB", v)

private fun progress(pos: Long, dur: Long) = if (dur > 0) pos.toFloat() / dur else 0f

fun fmtTime(ms: Long): String {
    val t = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d", t / 60, t % 60)
}

@Composable
private fun TopBar(media: MediaInfo, onClose: () -> Unit, onExport: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) { Icon(Ph.ArrowLeft, "Voltar", tint = Palette.Text, modifier = Modifier.size(20.dp)) }
        Column(Modifier.weight(1f).padding(start = 4.dp, end = 12.dp)) {
            Text(media.name, style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val ch = when (media.channels) { 1 -> "mono"; 2 -> "estéreo"; else -> "${media.channels} canais" }
            Text(
                "${fmtTime(media.durationMs)} · ${media.sampleRate / 1000} kHz · $ch · ${if (media.hasVideo) "vídeo" else "áudio"}",
                style = Type.Value.copy(color = Palette.TextFaint, fontSize = Type.Small.fontSize),
                maxLines = 1,
            )
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Signal)
                .clickable(onClick = onExport)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ph.Export, null, tint = Palette.Bg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Exportar", style = Type.Label.copy(color = Palette.Bg))
        }
    }
}

@Composable
private fun ModeBadge(original: Boolean, color: Color) {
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
        Text(if (original) "ORIGINAL" else "LIMPO", style = Type.Overline.copy(color = color))
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoStage(vm: EditorViewModel, original: Boolean, modeColor: Color) {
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
        onDispose { vm.player.removeListener(l) }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .heightIn(max = 340.dp)
                .aspectRatio(aspect.coerceIn(0.5f, 2.4f))
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black)
                .clickable { vm.togglePlay() },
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
            Box(Modifier.padding(10.dp)) { ModeBadge(original, modeColor) }
        }
    }
}

@Composable
private fun Transport(
    playing: Boolean,
    looping: Boolean,
    original: Boolean,
    onPlay: () -> Unit,
    onLoop: () -> Unit,
    onOriginal: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(58.dp)
                .clip(CircleShape)
                .background(Palette.Text)
                .clickable(onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) Ph.PauseFill else Ph.PlayFill, if (playing) "Pausar" else "Tocar", tint = Palette.Bg, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .border(1.dp, if (looping) Palette.Signal.copy(alpha = 0.6f) else Palette.Line, CircleShape)
                .clickable(onClick = onLoop),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Ph.Repeat, "Repetir", tint = if (looping) Palette.Signal else Palette.TextFaint, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(14.dp))
        ABSwitch(original, onOriginal, Modifier.weight(1f))
    }
}

/** Chave A/B: compara o original e o limpo, perfeitamente alinhados no tempo. */
@Composable
private fun ABSwitch(original: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier) {
    val x by animateFloatAsState(if (original) 0f else 1f, label = "ab")
    Box(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .clickable { onChange(!original) }
            .padding(3.dp),
    ) {
        Row(Modifier.fillMaxSize()) {
            Spacer(Modifier.weight(0.0001f + x))
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (original) Palette.RawDeep else Palette.SignalDeep),
            )
            Spacer(Modifier.weight(1.0001f - x))
        }
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(Ph.Ear, null, tint = if (original) Palette.Raw else Palette.TextFaint, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("Original", style = Type.Label.copy(color = if (original) Palette.Raw else Palette.TextFaint))
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(Ph.Waveform, null, tint = if (!original) Palette.Signal else Palette.TextFaint, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("Limpo", style = Type.Label.copy(color = if (!original) Palette.Signal else Palette.TextFaint))
            }
        }
    }
}

@Composable
private fun MeterPanel(inDb: Float, outDb: Float, redDb: Float, grDb: Float, original: Boolean) {
    fun lvl(db: Float) = ((db + 60f) / 60f).coerceIn(0f, 1f)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("RUÍDO REMOVIDO", style = Type.Overline)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        if (original) "—" else String.format(Locale.US, "%.1f", redDb),
                        style = Type.Display.copy(fontFamily = Type.Value.fontFamily, fontSize = Type.Display.fontSize, color = if (original) Palette.TextFaint else Palette.Signal),
                    )
                    Text(" dB", style = Type.Value.copy(color = Palette.TextFaint), modifier = Modifier.padding(bottom = 5.dp))
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("NIVELADOR", style = Type.Overline)
                Spacer(Modifier.height(4.dp))
                Text(String.format(Locale.US, "−%.1f dB", grDb.coerceAtLeast(0f)), style = Type.Value.copy(color = Palette.TextDim))
            }
        }
        Spacer(Modifier.height(14.dp))
        MeterRow("IN", lvl(inDb), Palette.Raw, inDb)
        Spacer(Modifier.height(8.dp))
        MeterRow("OUT", lvl(outDb), if (original) Palette.Raw else Palette.Signal, outDb)
    }
}

@Composable
private fun MeterRow(label: String, level: Float, color: Color, db: Float) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Type.Overline, modifier = Modifier.width(34.dp))
        SegmentMeter(level, color, Modifier.weight(1f))
        Text(
            if (db <= -89f) "  −∞" else String.format(Locale.US, "%4.0f", db),
            style = Type.Value.copy(color = Palette.TextFaint),
            modifier = Modifier.width(44.dp).padding(start = 8.dp),
        )
    }
}
