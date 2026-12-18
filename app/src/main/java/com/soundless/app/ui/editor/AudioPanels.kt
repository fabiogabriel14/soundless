package com.soundless.app.ui.editor

import androidx.annotation.OptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import com.soundless.app.ui.theme.card
import com.soundless.app.ui.theme.Type
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class AudioTool(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Clean("Limpeza", Ph.Sparkle),
    Voice("Mixer de voz", Ph.Equalizer),
}

/** Três níveis de limpeza: cada um soa claramente diferente. */
private val Levels = listOf("leve", "studio", "forte")

/** Leve, Padrão e Forte lado a lado; vento e eco somam por cima sem trocar o nível. */
@OptIn(UnstableApi::class)
@Composable
private fun LevelPicker(vm: EditorViewModel, selected: String?, s: CleanSettings) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Levels.mapNotNull { id -> BuiltInPresets.all.firstOrNull { it.id == id } }.forEach { p ->
            val on = selected == p.id || (selected == null && s.reductionDb == p.settings.reductionDb)
            ChoiceCard(p.name, p.description, on, Modifier.weight(1f)) {
                val wind = s.highPassHz >= 140f
                val echo = s.dereverb > 0.05f
                vm.applyPreset(p, keepMix = true)
                if (wind || echo) vm.update {
                    it.copy(
                        highPassHz = if (wind) 160f else it.highPassHz, lowDb = if (wind) -3f else it.lowDb,
                        dereverb = if (echo) 0.45f else it.dereverb, roomT60 = 0.8f,
                    )
                }
            }
        }
    }
}


/**
 * Aba Áudio em 3 ferramentas, cada uma com UM objetivo:
 * - Limpeza: tirar o que atrapalha (escolha o ambiente e quanto tirar; IA para casos difíceis)
 * - Mixer de voz: deixar a voz bonita (estilo pronto + 6 controles)
 * - Duração: início e fim
 * O que é técnico fica em "Mais opções".
 */
@OptIn(UnstableApi::class)
@Composable
fun AudioTools(vm: EditorViewModel, u: EditorUi, playing: Boolean, modifier: Modifier = Modifier) {
    val s = u.settings
    val userPresets by vm.presets.user.collectAsState()
    var tool by rememberSaveable { mutableStateOf(AudioTool.Clean) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var mixAdvanced by rememberSaveable { mutableStateOf(false) }
    val media = u.media ?: return
    Column(modifier) {
        ToolBar(
            AudioTool.entries.map { ToolItem(it.label, it.icon) },
            tool.ordinal, onSelect = { tool = AudioTool.entries[it] },
        )
        // fora da Limpeza ouve-se sempre o resultado
        androidx.compose.runtime.LaunchedEffect(tool) { if (tool != AudioTool.Clean && u.monitor != com.soundless.app.core.Monitor.Processed) vm.setMonitor(com.soundless.app.core.Monitor.Processed) }
        if (tool == AudioTool.Clean) {
            // comparar: fixo no topo da limpeza (não rola)
            CompareCard(if (u.monitor == com.soundless.app.core.Monitor.Removed) com.soundless.app.core.Monitor.Processed else u.monitor, vm::setMonitor)
        }
        Column(Modifier.weight(1f).verticalScroll(remember(tool) { androidx.compose.foundation.ScrollState(0) }).padding(horizontal = 16.dp, vertical = 8.dp)) {
            val ai = s.engine != Engine.Off
            val df = s.engine == Engine.DeepFilter
            when (tool) {
                AudioTool.Clean -> {
                    StudioVoiceCard(vm, media.durationMs)
                    Overline("Quanto limpar", Modifier.padding(top = 18.dp))
                    LevelPicker(vm, u.presetId, s)

                    Overline("Corrigir também", Modifier.padding(top = 18.dp))
                    val wind = s.highPassHz >= 140f
                    Toggle("Vento ou trânsito", wind, { on ->
                        vm.update { it.copy(highPassHz = if (on) 160f else 80f, lowDb = if (on) -3f else 0f) }
                    }, hint = "Tira o ronco grave e os estouros de vento no microfone.")
                    Toggle("Eco da sala", s.dereverb > 0.05f, { on ->
                        vm.update { it.copy(dereverb = if (on) 0.45f else 0f, roomT60 = 0.8f) }
                    }, hint = "Cômodos vazios e banheiros.")
                    Text(
                        "Música atrás? Use “Separar” logo abaixo: a IA isola a sua voz.",
                        style = Type.Small, modifier = Modifier.padding(top = 8.dp),
                    )

                    Overline("Música no fundo", Modifier.padding(top = 18.dp))
                    AiAudioPanel(vm, media.durationMs)

                    Row(
                        Modifier.fillMaxWidth().padding(top = 18.dp).clip(RoundedCornerShape(10.dp)).clickable { advanced = !advanced }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Mais opções", style = Type.Label, modifier = Modifier.weight(1f))
                        Icon(if (advanced) Ph.CaretUp else Ph.CaretDown, null, tint = Palette.TextDim, modifier = Modifier.size(16.dp))
                    }
                    if (advanced) {
                        ParamFader(
                            "Intensidade (ajuste fino)", s.reductionDb, 6f..100f, 30f, ::fmtReduction,
                            { v -> vm.update { it.copy(engine = if (it.engine == Engine.Off) Engine.DeepFilter else it.engine, reductionDb = v) } },
                            hint = "Menos = mais natural.", step = 1f,
                        )
                        ParamFader(
                            "Foco na sua voz", s.focus, 0f..1f, 0.5f, { if (it < 0.01f) "desl." else pct(it) },
                            { v -> vm.update { it.copy(focus = v) } },
                            hint = "Quando você não está falando, o fundo que sobrou some.", step = 0.05f,
                        )
                        Spacer(Modifier.height(8.dp))
                        LearnNoiseCard(vm, u)
                        Overline("Meus ajustes", Modifier.padding(top = 16.dp))
                        PresetRow(vm, u.presetId, userPresets)
                        Overline("Detalhes técnicos", Modifier.padding(top = 16.dp))
                        Text("Com o vídeo tocando: quanto ruído sai, volume percebido (LUFS) e nível.", style = Type.Small, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
                        MeterStrip(vm, u.monitor, playing)
                        Spacer(Modifier.height(10.dp))
                        Segmented(
                            Engine.entries.toList(), s.engine, label = { it.short },
                            onSelect = { e -> vm.update { it.copy(engine = e) } }, modifier = Modifier.fillMaxWidth(),
                        )
                        Text(s.engine.caption, style = Type.Small, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                        ParamFader("Mistura com o original", s.mix, 0f..1f, 1f, ::pct, { v -> vm.update { it.copy(mix = v) } }, enabled = ai, step = 0.01f)
                        ParamFader(
                            "Pós-filtro", s.postFilter, 0f..0.05f, 0f, { if (it <= 0f) "desl." else pct(it / 0.05f) },
                            { v -> vm.update { it.copy(postFilter = v) } }, hint = "Exagerado, afina a voz.", enabled = df, step = 0.0005f,
                        )
                        ParamFader(
                            "Sensibilidade a ruído", s.noiseFloorDb, -25f..0f, -15f, { String.format(Locale.US, "%+.0f dB", it) },
                            { v -> vm.update { it.copy(noiseFloorDb = v) } }, enabled = df, step = 1f,
                        )
                        ParamFader(
                            "Preservar voz limpa", s.preserveDb, 10f..40f, 35f, { String.format(Locale.US, "%.0f dB", it) },
                            { v -> vm.update { it.copy(preserveDb = v) } }, enabled = df, step = 1f,
                        )
                        ParamFader(
                            "Corte de graves", s.highPassHz, 20f..300f, 60f, ::fmtHpf, { v -> vm.update { it.copy(highPassHz = v) } },
                            hint = "Tira ronco e batidas no microfone.", step = 5f,
                        )
                        ParamFader(
                            "Noise gate", s.gateDb, -80f..-20f, CleanSettings.GATE_OFF, ::fmtGate, { v -> vm.update { it.copy(gateDb = v) } },
                            hint = "Silencia o fundo entre as frases.", step = 1f,
                        )
                        ParamFader(
                            "Tamanho da sala (eco)", s.roomT60, 0.3f..1.5f, 0.6f, { String.format(Locale.US, "%.1f s", it) },
                            { v -> vm.update { it.copy(roomT60 = v) } }, enabled = s.dereverb > 0f, step = 0.05f,
                        )
                        Toggle("Manter estéreo", s.stereo, { on -> vm.update { it.copy(stereo = on) } }, hint = "Desligado: voz centralizada em mono.")
                    }
                }
                AudioTool.Voice -> {
                    // o som da voz só se ouve em "Depois": troca sozinho se estiver em "Antes"
                    androidx.compose.runtime.LaunchedEffect(Unit) { if (u.monitor != com.soundless.app.core.Monitor.Processed) vm.setMonitor(com.soundless.app.core.Monitor.Processed) }
                    MixerPanel(vm, s, mixAdvanced) { mixAdvanced = it }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Mixer de voz: estilo pronto + 6 controles que todo mundo entende; o resto em "Mais ajustes". */
@OptIn(UnstableApi::class)
@Composable
private fun MixerPanel(vm: EditorViewModel, s: CleanSettings, advanced: Boolean, setAdvanced: (Boolean) -> Unit) {
    Overline("Estilo", Modifier.padding(top = 6.dp))
    com.soundless.app.core.MixPresets.all.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { m ->
                val on = if (m.id == "natural") com.soundless.app.core.MixPresets.isNatural(s) else m.apply(s) == s
                ChoiceCard(m.name, m.description, on, Modifier.weight(1f)) { vm.update { m.apply(it) } }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }

    Overline("Ajuste", Modifier.padding(top = 18.dp))
    ParamFader("Encorpar", s.fullness, 0f..100f, 0f, { if (it < 1) "desl." else "${it.roundToInt()}%" }, { v -> vm.update { it.copy(fullness = v) } }, step = 1f, hint = "Voz cheia e presente, até no alto-falante do celular.")
    ParamFader("Graves", s.lowDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(lowDb = v) } }, bipolar = true, step = 0.5f)
    ParamFader("Corpo", s.bodyDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(bodyDb = v) } }, bipolar = true, step = 0.5f, hint = "O \"peso\" de um microfone condensador.")
    ParamFader("Presença", s.presenceDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(presenceDb = v) } }, bipolar = true, step = 0.5f, hint = "A voz vem para frente.")
    ParamFader("Brilho", s.airDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(airDb = v) } }, bipolar = true, step = 0.5f)
    ParamFader("Calor", s.warmth, 0f..100f, 0f, { "${it.roundToInt()}%" }, { v -> vm.update { it.copy(warmth = v) } }, step = 1f, hint = "Som mais cheio e analógico.")
    ParamFader("Adicionar ambiente", s.reverb, 0f..100f, 0f, { if (it < 1) "desl." else "${it.roundToInt()}%" }, { v -> vm.update { it.copy(reverb = v) } }, step = 1f)

    Row(
        Modifier.fillMaxWidth().padding(top = 14.dp).clip(RoundedCornerShape(10.dp)).clickable { setAdvanced(!advanced) }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Mais ajustes", style = Type.Label, modifier = Modifier.weight(1f))
        Icon(if (advanced) Ph.CaretUp else Ph.CaretDown, null, tint = Palette.TextDim, modifier = Modifier.size(16.dp))
    }
    if (advanced) {
        ParamFader("Embolado · 300 Hz", s.mudDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(mudDb = v) } }, bipolar = true, step = 0.5f, hint = "Reduzir tira o som de caixa.")
        ParamFader("Brilho harmônico", s.exciter, 0f..100f, 0f, { "${it.roundToInt()}%" }, { v -> vm.update { it.copy(exciter = v) } }, step = 1f)
        ParamFader("Compressão", s.leveling, 0f..100f, 0f, { "${it.roundToInt()}%" }, { v -> vm.update { it.copy(leveling = v) } }, step = 1f, hint = "Falas baixas e altas ficam parecidas.")
        ParamFader("Tamanho do ambiente", s.reverbSize, 0f..1f, 0.5f, { if (it < 0.34f) "sala" else if (it < 0.67f) "estúdio" else "salão" }, { v -> vm.update { it.copy(reverbSize = v) } }, step = 0.01f, enabled = s.reverb > 0f)
        ParamFader(
            "Corte de agudos", s.lowPassHz, 2000f..20000f, CleanSettings.LPF_OFF,
            { if (it >= CleanSettings.LPF_OFF - 50) "desl." else String.format(Locale.US, "%.1f kHz", it / 1000) },
            { v -> vm.update { it.copy(lowPassHz = v) } }, step = 100f, hint = "Abafa o som (rádio antigo, lo-fi).",
        )
        ParamFader("Largura estéreo", s.width, 0f..200f, 100f, { "${it.roundToInt()}%" }, { v -> vm.update { it.copy(width = v) } }, step = 1f)
        ParamFader("De-esser", s.deEss, 0f..100f, 0f, { if (it < 1) "desl." else "${it.roundToInt()}%" }, { v -> vm.update { it.copy(deEss = v) } }, hint = "Suaviza \"s\" e \"x\" estridentes.", step = 1f)
        ParamFader("Ganho de saída", s.outputGainDb, -12f..12f, 0f, ::db, { v -> vm.update { it.copy(outputGainDb = v) } }, bipolar = true, step = 0.5f)
        Toggle("Evitar som estourado", s.limiter, { on -> vm.update { it.copy(limiter = on) } }, hint = "Impede distorção nos picos.")
    }
}

/** Comparar antes e depois: em destaque, é o jeito de ouvir o que a limpeza fez. */
@Composable
private fun CompareCard(monitor: com.soundless.app.core.Monitor, onSelect: (com.soundless.app.core.Monitor) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp)
            .clip(RoundedCornerShape(14.dp)).background(Palette.SignalDeep)
            .border(1.5.dp, Palette.Signal, RoundedCornerShape(14.dp)).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Ph.Headphones, null, tint = Palette.Signal, modifier = Modifier.padding(start = 8.dp, end = 10.dp).size(18.dp))
        Text("Ouvir", style = Type.Label.copy(color = Palette.Signal), modifier = Modifier.padding(end = 10.dp))
        listOf(com.soundless.app.core.Monitor.Original, com.soundless.app.core.Monitor.Processed).forEach { m ->
            val on = monitor == m
            Box(
                Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (on) Palette.Signal else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { onSelect(m) },
                contentAlignment = Alignment.Center,
            ) {
                Text(m.label, style = Type.Label.copy(color = if (on) Palette.Bg else Palette.Text, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
            }
        }
    }
}

/** Cartão de escolha: título, uma linha de descrição, marca quando escolhido. */
@Composable
private fun ChoiceCard(title: String, note: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.card(RoundedCornerShape(12.dp), selected = on)
            .border(if (on) 1.5.dp else 1.dp, if (on) Palette.Signal else Palette.Line, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (on) Icon(Ph.Check, null, tint = Palette.Signal, modifier = Modifier.size(14.dp))
        }
        Text(note, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        Modifier.fillMaxWidth().card(RoundedCornerShape(14.dp))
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
            else "Pare o vídeo num trecho de 2 a 3 s só com o barulho (furadeira, ventilador, zumbido…), sem fala, e toque em Aprender.",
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
                hint = "Alto demais deixa a voz metálica.",
            )
            Toggle(
                "Só este ruído (manter o ambiente)", s.engine == Engine.Off,
                { only -> vm.update { it.copy(engine = if (only) Engine.Off else Engine.DeepFilter) } },
                hint = "Remove só o barulho aprendido.",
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

    if (selected == null) Text("Ajustes personalizados, ainda não salvos.", style = Type.Small.copy(color = Palette.Signal))
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(top = 10.dp),
    ) {
        // só os ajustes salvos por você (os níveis prontos já estão em "Quanto limpar")
        items(user, key = { it.id }) { p ->
            val on = p.id == selected
            Column(
                Modifier
                    .width(156.dp)
                    .card(RoundedCornerShape(12.dp), selected = on)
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
