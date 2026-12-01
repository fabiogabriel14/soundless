package com.soundless.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.AppContainer
import com.soundless.app.BuildConfig
import com.soundless.app.core.BuiltInPresets
import com.soundless.app.core.ExportFormat
import com.soundless.app.core.LoudnessTarget
import com.soundless.app.export.Publisher
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.ConfirmDialog
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.editor.MenuItem
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.card
import com.soundless.app.ui.theme.Type

@kotlin.OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
fun SettingsScreen(c: AppContainer, onBack: () -> Unit, extra: @Composable () -> Unit = {}) {
    BackHandler { onBack() }
    val ctx = LocalContext.current
    var defaults by remember { mutableStateOf(c.prefs.exportDefaults) }
    var defaultPreset by remember { mutableStateOf(c.presets.defaultId) }
    var screenOn by remember { mutableStateOf(c.prefs.keepScreenOn) }
    var haptics by remember { mutableStateOf(c.prefs.haptics) }
    var confirmClear by remember { mutableStateOf(false) }
    var cleared by remember { mutableStateOf<String?>(null) }
    val user by c.presets.user.collectAsState()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ph.ArrowLeft, "Voltar", onBack)
            Text("Configurações", style = Type.Title)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card("Exportação padrão") {
                Overline("Formato")
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportFormat.entries.forEach { f ->
                        Chip(f.label, defaults.format == f, { defaults = defaults.copy(format = f); c.prefs.exportDefaults = defaults })
                    }
                }
                Spacer(Modifier.height(14.dp))
                Overline("Loudness")
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LoudnessTarget.entries.forEach { t ->
                        Chip(t.label, defaults.loudness == t, { defaults = defaults.copy(loudness = t); c.prefs.exportDefaults = defaults })
                    }
                }
            }

            Card("Preset ao abrir arquivos novos") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (BuiltInPresets.all + user).forEach { p ->
                        Chip(p.name, defaultPreset == p.id, { c.presets.defaultId = p.id; defaultPreset = p.id })
                    }
                }
            }

            Card("Geral") {
                Toggle("Manter a tela ligada no editor", screenOn, { screenOn = it; c.prefs.keepScreenOn = it })
                Toggle("Vibração nos controles", haptics, { haptics = it; c.prefs.haptics = it })
            }

            extra()

            Card("Legendas") {
                var tick by remember { mutableStateOf(0) }
                // o Recomendado sempre; os antigos só aparecem se ainda ocupam espaço (para apagar)
                com.soundless.app.subtitles.WhisperModel.entries.filter { it == com.soundless.app.subtitles.WhisperModel.Parakeet || c.models.isReady(it) }.forEach { m ->
                    val ready = remember(tick) { c.models.isReady(m) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Modelo ${m.label}", style = Type.Label)
                            Text(if (ready) "Baixado · ${m.sizeMb} MB" else "Não baixado", style = Type.Small)
                        }
                        if (ready) {
                            Text(
                                "Apagar", style = Type.Label.copy(color = Palette.Danger),
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { c.models.delete(m); tick++ }.padding(8.dp),
                            )
                        }
                    }
                }
                val fonts by c.fonts.user.collectAsState()
                Text("${fonts.size} fonte(s) enviada(s) por você", style = Type.Small, modifier = Modifier.padding(top = 6.dp))
            }

            Card("Armazenamento") {
                MenuItem(Ph.ClockCounterClockwise, "Limpar lista de recentes") { confirmClear = true }
                MenuItem(Ph.Trash, "Apagar arquivos temporários") {
                    val dir = Publisher.workDir(ctx)
                    val n = dir.listFiles()?.count { it.delete() } ?: 0
                    cleared = if (n == 0) "Nada para apagar." else "$n arquivo(s) apagado(s)."
                }
                cleared?.let { Text(it, style = Type.Small, modifier = Modifier.padding(bottom = 6.dp)) }
            }

            Card("Registro de erros") {
                val count by com.soundless.app.data.ErrorLog.count.collectAsState()
                var expanded by remember { mutableStateOf(false) }
                var confirmLog by remember { mutableStateOf(false) }
                val ctx = LocalContext.current
                Text(
                    if (count == 0) "Nenhum erro registrado. Quando algo falhar (prévia, legendas, exportação), o motivo exato fica salvo aqui — só no seu aparelho."
                    else "$count ${if (count == 1) "erro registrado" else "erros registrados"}. Copie ou compartilhe para mandar para o suporte.",
                    style = Type.Small,
                )
                if (count > 0) {
                    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip(if (expanded) "Esconder" else "Ver", expanded, { expanded = !expanded }, icon = Ph.Info)
                        Chip("Copiar", false, {
                            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Soundless · erros", com.soundless.app.data.ErrorLog.report()))
                            android.widget.Toast.makeText(ctx, "Registro copiado", android.widget.Toast.LENGTH_SHORT).show()
                        }, icon = Ph.Copy)
                        Chip("Enviar", false, {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_SUBJECT, "Soundless · registro de erros")
                                putExtra(android.content.Intent.EXTRA_TEXT, com.soundless.app.data.ErrorLog.report())
                            }
                            ctx.startActivity(android.content.Intent.createChooser(send, "Enviar registro"))
                        }, icon = Ph.ShareNetwork)
                        Chip("Limpar", false, { confirmLog = true }, icon = Ph.Trash)
                    }
                    if (expanded) {
                        val entries = remember(count) { com.soundless.app.data.ErrorLog.entries().takeLast(15).reversed() }
                        entries.forEach { e ->
                            Text(
                                e, style = Type.Small.copy(fontFamily = Type.Value.fontFamily),
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(8.dp))
                                    .background(Palette.Bg).padding(10.dp),
                            )
                        }
                    }
                }
                if (confirmLog) {
                    ConfirmDialog(
                        title = "Limpar registro de erros?",
                        body = "Os detalhes dos erros serão apagados.",
                        confirm = "Limpar",
                        danger = true,
                        onConfirm = { com.soundless.app.data.ErrorLog.clear(); confirmLog = false; expanded = false },
                        onDismiss = { confirmLog = false },
                    )
                }
            }

            Card("Privacidade") {
                Row(verticalAlignment = Alignment.Top) {
                    androidx.compose.material3.Icon(Ph.ShieldCheck, null, tint = Palette.Ok, modifier = Modifier.padding(top = 2.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Todo o processamento de áudio acontece no seu aparelho. O Soundless não envia seus arquivos, gravações ou " +
                            "dados de uso para nenhum servidor e não contém anúncios nem rastreadores. A internet só é usada se você " +
                            "pedir para baixar o modelo de legendas.",
                        style = Type.Body,
                    )
                }
            }

            Card("Sobre") {
                Text("Soundless ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = Type.Label)
                Spacer(Modifier.height(10.dp))
                Licenses.all.forEach { (name, detail) ->
                    Column(Modifier.padding(vertical = 5.dp)) {
                        Text(name, style = Type.Label)
                        Text(detail, style = Type.Small)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmClear) {
        ConfirmDialog(
            "Limpar recentes?", "Os ajustes salvos de cada arquivo serão esquecidos. Os arquivos não são apagados.", "Limpar", danger = true,
            onConfirm = { c.projects.clear(); confirmClear = false }, onDismiss = { confirmClear = false },
        )
    }
}

@Composable
fun Card(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .card(RoundedCornerShape(14.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(14.dp))
            .padding(16.dp),
    ) {
        Overline(title, color = Palette.TextDim)
        Spacer(Modifier.height(10.dp))
        Box { Column { content() } }
    }
}

object Licenses {
    val all = listOf(
        "DeepFilterNet 3 (limpeza · IA máxima)" to "MIT / Apache-2.0 · Hendrik Schröter",
        "RNNoise (limpeza · IA leve)" to "BSD-3-Clause · Xiph.Org, Jean-Marc Valin",
        "DPDFNet (voz de estúdio)" to "Apache-2.0 · Ceva Inc.",
        "UVR MDX-Net (separação de voz)" to "MIT · Ultimate Vocal Remover (Anjok07, aufr33)",
        "Parakeet TDT v3 (legendas · Recomendado)" to "CC-BY-4.0 · NVIDIA",
        "sherpa-onnx" to "Apache-2.0 · k2-fsa",
        "ONNX Runtime" to "MIT · Microsoft",
        "tract" to "MIT / Apache-2.0 · Sonos",
        "whisper.cpp" to "MIT · Georgi Gerganov",
        "Whisper (legendas · Rápido, Preciso, Máximo)" to "MIT · OpenAI",
        "AndroidX Media3" to "Apache-2.0 · Google",
        "ML Kit (rosto, recorte da pessoa, tradução)" to "Termos das APIs do Google · roda no aparelho",
        "Jetpack Compose" to "Apache-2.0 · Google",
        "Phosphor Icons" to "MIT · Helena Zhang, Tobias Fried",
        "IBM Plex" to "SIL OFL 1.1 · IBM",
        "Fontes de legenda" to "SIL OFL 1.1 · autores no Google Fonts",
    )
}
