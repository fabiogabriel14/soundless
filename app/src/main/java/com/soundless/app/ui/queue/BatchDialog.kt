package com.soundless.app.ui.queue

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.AppContainer
import com.soundless.app.core.BuiltInPresets
import com.soundless.app.core.ExportFormat
import com.soundless.app.core.ExportOptions
import com.soundless.app.core.LoudnessTarget
import com.soundless.app.core.Preset
import com.soundless.app.core.RenderRequest
import com.soundless.app.core.TrimRange
import com.soundless.app.media.MediaProbe
import com.soundless.app.ui.components.AppDialog
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.PrimaryButton
import com.soundless.app.ui.components.SecondaryButton
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.theme.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lote: mesmo preset e mesma saída para vários arquivos. */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
fun BatchDialog(c: AppContainer, count: Int, onConfirm: (Preset, ExportOptions) -> Unit, onDismiss: () -> Unit) {
    val user by c.presets.user.collectAsState()
    var preset by remember { mutableStateOf(c.presets.defaultPreset()) }
    var opts by remember { mutableStateOf(c.prefs.exportDefaults) }
    AppDialog(onDismiss) {
        Text("Processar $count arquivo(s)", style = Type.Title)
        Text("Todos recebem o mesmo preset e vão para a fila.", style = Type.Small, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(14.dp))
        Overline("Preset")
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            (BuiltInPresets.all + user).forEach { p -> Chip(p.name, preset.id == p.id, { preset = p }) }
        }
        Spacer(Modifier.height(12.dp))
        Overline("Formato")
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ExportFormat.entries.forEach { f -> Chip(f.label, opts.format == f, { opts = opts.copy(format = f) }) }
        }
        Text("Áudios sem vídeo saem em M4A quando MP4 estiver escolhido.", style = Type.Small, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(12.dp))
        Overline("Loudness")
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LoudnessTarget.entries.forEach { t -> Chip(t.label, opts.loudness == t, { opts = opts.copy(loudness = t) }) }
        }
        Toggle("Remover silêncios", opts.silenceCut.enabled, { opts = opts.copy(silenceCut = opts.silenceCut.copy(enabled = it)) })
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(null, "Cancelar", Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton(null, "Adicionar à fila", Modifier.weight(1f)) { onConfirm(preset, opts) }
        }
    }
}

object Batch {
    /** Lê os arquivos e monta os pedidos. Retorna (pedidos, quantos falharam). */
    suspend fun build(context: Context, uris: List<Uri>, preset: Preset, opts: ExportOptions): Pair<List<RenderRequest>, Int> =
        withContext(Dispatchers.IO) {
            val media = uris.map { runCatching { MediaProbe.probe(context, it) }.getOrNull() }
            val reqs = media.filterNotNull().map { m ->
                val o = if (!m.hasVideo && opts.format.needsVideo) opts.copy(format = ExportFormat.M4a) else opts
                RenderRequest(m, preset.settings, o, TrimRange(), preset.name)
            }
            reqs to (uris.size - reqs.size)
        }
}
