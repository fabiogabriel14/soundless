package com.soundless.app.ui.editor

import androidx.annotation.OptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.BuiltInPresets
import com.soundless.app.core.CleanSettings
import com.soundless.app.core.Engine
import com.soundless.app.core.Preset
import com.soundless.app.ui.components.AppDialog
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.ConfirmDialog
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.ParamFader
import com.soundless.app.ui.components.Section
import com.soundless.app.ui.components.Segmented
import com.soundless.app.ui.components.TextInputDialog
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.components.ToolBar
import com.soundless.app.ui.components.ToolItem
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class AudioTool(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Presets("Modelos", Ph.Stack),
    Ai("Voz IA", Ph.Sparkle),
    Noise("Ruído", Ph.Cpu),
    Room("Sala", Ph.Spiral),
    Clean("Limpeza", Ph.FunnelSimple),
    Tone("Timbre", Ph.Equalizer),
    Dynamics("Volume", Ph.Gauge),
    Trim("Corte", Ph.Scissors),
    Meters("Medidores", Ph.ChartBar),
}

/** Ferramentas de áudio: uma por vez, abaixo da prévia fixa. */
@OptIn(UnstableApi::class)
@Composable
fun AudioTools(vm: EditorViewModel, u: EditorUi, playing: Boolean, modifier: Modifier = Modifier) {
    val s = u.settings
    val userPresets by vm.presets.user.collectAsState()
    var tool by rememberSaveable { mutableStateOf(AudioTool.Presets) }
    val media = u.media ?: return
    Column(modifier) {
        ToolBar(
            AudioTool.entries.map { ToolItem(it.label, it.icon, badge = it == AudioTool.Trim && !u.trim.isFull(media.durationMs)) },
            tool.ordinal, onSelect = { tool = AudioTool.entries[it] },
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            val ai = s.engine != Engine.Off
            val df = s.engine == Engine.DeepFilter
            when (tool) {
                AudioTool.Presets -> {
                    Text("Comece por um modelo e ajuste o resto nas outras abas.", style = Type.Small, modifier = Modifier.padding(vertical = 6.dp))
                    PresetRow(vm, u.presetId, userPresets)
                    Overline("Por tipo de ruído", Modifier.padding(top = 16.dp))
                    NoiseTypeGrid(vm, u.presetId)
                    Spacer(Modifier.height(12.dp))
                    LearnNoiseCard(vm, u)
                }
                AudioTool.Ai -> AiAudioPanel(vm, media.durationMs)
                AudioTool.Noise -> {
                    Spacer(Modifier.height(6.dp))
                    LearnNoiseCard(vm, u)
                    Spacer(Modifier.height(12.dp))
                    Overline("Motor de IA")
                    Spacer(Modifier.height(6.dp))
                    Segmented(
                        Engine.entries.toList(), s.engine, label = { it.short },
                        onSelect = { e -> vm.update { it.copy(engine = e) } }, modifier = Modifier.fillMaxWidth(),
                    )
                    Text(s.engine.caption, style = Type.Small, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                    ParamFader(
                        "Intensidade", s.reductionDb, 6f..100f, 100f, ::fmtReduction, { v -> vm.update { it.copy(reductionDb = v) } },
                        hint = "Quanto o ruído pode ser abaixado. Menos = mais natural.", enabled = ai, step = 1f,
                    )
                    ParamFader("Mistura com o original", s.mix, 0f..1f, 1f, ::pct, { v -> vm.update { it.copy(mix = v) } }, enabled = ai, step = 0.01f)
                    ParamFader(
                        "Pós-filtro", s.postFilter, 0f..0.05f, 0f, { if (it <= 0f) "desl." else pct(it / 0.05f) },
                        { v -> vm.update { it.copy(postFilter = v) } },
                        hint = "Limpa o resíduo entre palavras. Exagerado, afina a voz.", enabled = df, step = 0.0005f,
                    )
                    Overline("Ajuste fino", Modifier.padding(top = 10.dp))
                    ParamFader(
                        "Sensibilidade a ruído", s.noiseFloorDb, -25f..0f, -15f, { String.format(Locale.US, "%+.0f dB", it) },
                        { v -> vm.update { it.copy(noiseFloorDb = v) } },
                        hint = "Mais alto: trechos fracos viram silêncio.", enabled = df, step = 1f,
                    )
                    ParamFader(
                        "Preservar voz limpa", s.preserveDb, 10f..40f, 35f, { String.format(Locale.US, "%.0f dB", it) },
                        { v -> vm.update { it.copy(preserveDb = v) } },
                        hint = "Trechos acima deste SNR passam intactos. Menor = mais natural.", enabled = df, step = 1f,
                    )
                }
                AudioTool.Room -> {
                    ParamFader(
                        "Reduzir eco (experimental)", s.dereverb, 0f..1f, 0f, { if (it <= 0f) "desl." else pct(it) },
                        { v -> vm.update { it.copy(dereverb = v) } },
                        hint = "Encurta a cauda de reverberação de salas vazias. A IA já tira parte do eco; use pouco.", step = 0.01f,
                    )
                    ParamFader(
                        "Tamanho da sala (RT60)", s.roomT60, 0.3f..1.5f, 0.6f, { String.format(Locale.US, "%.1f s", it) },
                        { v -> vm.update { it.copy(roomT60 = v) } },
                        hint = "Quanto tempo o eco leva para sumir.", enabled = s.dereverb > 0f, step = 0.05f,
                    )
                    Toggle("Manter estéreo", s.stereo, { on -> vm.update { it.copy(stereo = on) } }, hint = "Desligado: voz centralizada em mono.")
                }
                AudioTool.Clean -> {
                    ParamFader(
                        "Corte de graves", s.highPassHz, 20f..300f, 60f, ::fmtHpf, { v -> vm.update { it.copy(highPassHz = v) } },
                        hint = "Tira ronco, vento e batidas no microfone. 80–120 Hz para voz.", step = 5f,
                    )
                    ParamFader(
                        "Noise gate", s.gateDb, -80f..-20f, CleanSettings.GATE_OFF, ::fmtGate, { v -> vm.update { it.copy(gateDb = v) } },
                        hint = "Silencia o que fica abaixo do limiar entre as frases.", step = 1f,
                    )
                    ParamFader(
                        "De-esser", s.deEss, 0f..100f, 0f, { if (it < 1) "desl." else "${it.roundToInt()}%" },
                        { v -> vm.update { it.copy(deEss = v) } }, hint = "Suaviza \"s\" e \"x\" estridentes.", step = 1f,
                    )
                }
                AudioTool.Tone -> {
                    ParamFader("Graves · 120 Hz", s.lowDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(lowDb = v) } }, bipolar = true, step = 0.5f)
                    ParamFader(
                        "Embolado · 300 Hz", s.mudDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(mudDb = v) } },
                        bipolar = true, step = 0.5f, hint = "Reduzir deixa a voz menos abafada.",
                    )
                    ParamFader(
                        "Presença · 3,5 kHz", s.presenceDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(presenceDb = v) } },
                        bipolar = true, step = 0.5f, hint = "Inteligibilidade: a voz \"vem para frente\".",
                    )
                    ParamFader("Brilho · 10 kHz", s.airDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(airDb = v) } }, bipolar = true, step = 0.5f)
                }
                AudioTool.Dynamics -> {
                    ParamFader(
                        "Nivelar voz", s.leveling, 0f..100f, 0f, { "${it.roundToInt()}%" }, { v -> vm.update { it.copy(leveling = v) } },
                        hint = "Compressor: aproxima falas baixas e altas.", step = 1f,
                    )
                    ParamFader("Ganho de saída", s.outputGainDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(outputGainDb = v) } }, bipolar = true, step = 0.5f)
                    Toggle("Limitador −1 dB", s.limiter, { on -> vm.update { it.copy(limiter = on) } }, hint = "Impede distorção nos picos.")
                    Text("O volume final por plataforma (LUFS) fica na exportação.", style = Type.Small, modifier = Modifier.padding(top = 6.dp))
                }
                AudioTool.Trim -> TrimTool(vm, u)
                AudioTool.Meters -> MeterPanel(vm, u.monitor, playing, u.spectrogram, vm::toggleSpectrogram)
            }
            Text(
                "Toque duplo em qualquer controle volta ao padrão",
                style = Type.Small, modifier = Modifier.padding(top = 14.dp, bottom = 24.dp).fillMaxWidth(),
            )
        }
    }
}

/** Modelos por tipo de barulho (furadeira, ventilador, trânsito…). */
@OptIn(UnstableApi::class)
@Composable
private fun NoiseTypeGrid(vm: EditorViewModel, selected: String?) {
    BuiltInPresets.noiseTypes.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { p ->
                val on = p.id == selected
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .background(if (on) Palette.SignalDeep else Palette.Panel)
                        .border(1.dp, if (on) Palette.Signal.copy(alpha = 0.55f) else Palette.Line, RoundedCornerShape(12.dp))
                        .clickable { vm.applyPreset(p) }.padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (on) Icon(Ph.Check, null, tint = Palette.Signal, modifier = Modifier.size(14.dp))
                    }
                    Text(p.description, style = Type.Small, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/**
 * Remove UM barulho específico: o usuário põe o cursor num trecho só com o barulho
 * e o app aprende o som dele. Com "Só este ruído", a IA geral fica desligada e o
 * resto do ambiente continua.
 */
@OptIn(UnstableApi::class)
@Composable
private fun LearnNoiseCard(vm: EditorViewModel, u: EditorUi) {
    val s = u.settings
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel)
            .border(1.dp, if (u.noiseLearned) Palette.Signal.copy(alpha = 0.5f) else Palette.Line, RoundedCornerShape(14.dp)).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Ph.CrosshairSimple, null, tint = Palette.Signal, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Tirar um barulho específico", style = Type.Label, modifier = Modifier.weight(1f))
            if (u.noiseLearned) Text("aprendido", style = Type.Small.copy(color = Palette.Signal))
        }
        Text(
            if (u.noiseLearned) "O app tira só o que soa igual ao barulho aprendido. Funciona melhor com barulhos constantes (furadeira, ventilador, motor, zumbido)."
            else "Pare o vídeo num trecho de 2–3 s só com o barulho (furadeira, ventilador, zumbido…), sem fala, e toque em Aprender.",
            style = Type.Small, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(
                if (u.learningNoise) "Aprendendo…" else if (u.noiseLearned) "Aprender de novo aqui" else "Aprender este ruído",
                false, { if (!u.learningNoise) vm.learnNoise() }, icon = Ph.CrosshairSimple,
            )
            if (u.noiseLearned) Chip("Esquecer", false, { vm.forgetNoise() }, icon = Ph.Trash)
        }
        if (u.noiseLearned) {
            ParamFader(
                "Quanto tirar", s.profileReduction, 0f..1f, 0.7f, { if (it < 0.02f) "desligado" else "${(it * 100).toInt()}%" },
                { v -> vm.update { it.copy(profileReduction = v) } }, step = 0.01f,
                hint = "Muito alto pode deixar a voz metálica nas frequências do barulho.",
            )
            Toggle(
                "Só este ruído (manter o ambiente)", s.engine == Engine.Off,
                { only -> vm.update { it.copy(engine = if (only) Engine.Off else Engine.DeepFilter) } },
                hint = "Desliga a IA geral: sai só o barulho aprendido e o resto do som continua.",
            )
        }
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@OptIn(UnstableApi::class)
@Composable
private fun PresetRow(vm: EditorViewModel, selected: String?, user: List<Preset>) {
    var saving by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Preset?>(null) }
    var renaming by remember { mutableStateOf<Preset?>(null) }
    var deleting by remember { mutableStateOf<Preset?>(null) }

    if (selected == null) Overline("Ajustes personalizados (não salvos)", color = Palette.Signal)
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(top = 10.dp),
    ) {
        items(BuiltInPresets.all + user, key = { it.id }) { p ->
            val on = p.id == selected
            Column(
                Modifier
                    .width(156.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (on) Palette.SignalDeep else Palette.Panel)
                    .border(1.dp, if (on) Palette.Signal.copy(alpha = 0.55f) else Palette.Line, RoundedCornerShape(12.dp))
                    .combinedClickable(onClick = { vm.applyPreset(p) }, onLongClick = { menuFor = p })
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!p.builtIn) Icon(Ph.FloppyDisk, null, tint = Palette.TextFaint, modifier = Modifier.size(12.dp).padding(end = 2.dp))
                    Text(p.name, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (on) Icon(Ph.Check, null, tint = Palette.Signal, modifier = Modifier.size(14.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text(p.description, style = Type.Small, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        item {
            Column(
                Modifier
                    .width(120.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, Palette.LineStrong, RoundedCornerShape(12.dp))
                    .clickable { saving = true }
                    .padding(12.dp),
            ) {
                Icon(Ph.Plus, null, tint = Palette.Signal, modifier = Modifier.size(16.dp))
                Spacer(Modifier.height(6.dp))
                Text("Salvar atual", style = Type.Label)
                Text("como preset", style = Type.Small)
            }
        }
    }

    if (saving) {
        TextInputDialog("Salvar preset", "", "Salvar", { name -> vm.savePreset(name); saving = false }, { saving = false }, hint = "Os ajustes atuais ficam salvos com este nome.")
    }
    menuFor?.let { p ->
        AppDialog({ menuFor = null }) {
            Text(p.name, style = Type.Title)
            Spacer(Modifier.height(12.dp))
            MenuItem(Ph.Check, "Abrir com este preset por padrão") { vm.setDefaultPreset(p.id); menuFor = null }
            if (!p.builtIn) {
                MenuItem(Ph.FloppyDisk, "Substituir pelos ajustes atuais") { vm.overwritePreset(p.id); menuFor = null }
                MenuItem(Ph.PencilSimple, "Renomear") { renaming = p; menuFor = null }
                MenuItem(Ph.Trash, "Excluir", danger = true) { deleting = p; menuFor = null }
            }
        }
    }
    renaming?.let { p ->
        TextInputDialog("Renomear preset", p.name, "Salvar", { vm.renamePreset(p.id, it); renaming = null }, { renaming = null })
    }
    deleting?.let { p ->
        ConfirmDialog("Excluir \"${p.name}\"?", "Essa ação não pode ser desfeita.", "Excluir", danger = true,
            onConfirm = { vm.deletePreset(p.id); deleting = null }, onDismiss = { deleting = null })
    }
}

@Composable
fun MenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, danger: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (danger) Palette.Danger else Palette.TextDim, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, style = Type.Label.copy(color = if (danger) Palette.Danger else Palette.Text))
    }
}

fun fmtReduction(v: Float) = if (v >= 99.5f) "máx." else String.format(Locale.US, "−%.0f dB", v)
fun fmtHpf(v: Float) = if (v <= CleanSettings.HPF_OFF + 1) "desl." else "${v.roundToInt()} Hz"
fun fmtGate(v: Float) = if (v <= CleanSettings.GATE_OFF + 0.5f) "desl." else String.format(Locale.US, "%.0f dB", v)
fun pct(v: Float) = "${(v * 100).roundToInt()}%"
fun db(v: Float) = if (abs(v) < 0.05f) "0 dB" else String.format(Locale.US, "%+.1f dB", v)
