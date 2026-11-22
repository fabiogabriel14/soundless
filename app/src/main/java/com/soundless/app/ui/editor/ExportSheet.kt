package com.soundless.app.ui.editor

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.ExportFormat
import com.soundless.app.core.LoudnessTarget
import com.soundless.app.export.ExportJob
import com.soundless.app.export.ExportRunner
import com.soundless.app.export.JobStatus
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.ParamFader
import com.soundless.app.ui.components.PrimaryButton
import com.soundless.app.ui.components.SecondaryButton
import com.soundless.app.ui.Share
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

@kotlin.OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@OptIn(UnstableApi::class)
@Composable
fun ExportSheet(
    vm: EditorViewModel,
    jobsFlow: StateFlow<List<ExportJob>>,
    onOpenQueue: () -> Unit,
    onDismiss: () -> Unit,
    subs: com.soundless.app.ui.subtitles.SubtitlesViewModel,
) {
    val su by subs.ui.collectAsState()
    val u by vm.ui.collectAsState()
    val jobs by jobsFlow.collectAsState()
    val media = u.media ?: return
    val o = u.export
    var jobId by remember { mutableStateOf<String?>(null) }
    val job = jobs.firstOrNull { it.id == jobId }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = Palette.Panel,
        contentColor = Palette.Text,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.LineStrong))
        },
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp),
        ) {
            if (job != null) {
                JobProgress(job, onOpenQueue, onDismiss)
                return@Column
            }
            Overline("Exportar")
            Spacer(Modifier.height(4.dp))
            Text("Salvar a versão limpa", style = Type.Title)
            val trimmed = !u.trim.isFull(media.durationMs)
            Text(
                if (trimmed) "Trecho ${fmtTime(u.trim.startMs)} → ${fmtTime(u.trim.end(media.durationMs))}" else "Arquivo inteiro · ${fmtTime(media.durationMs)}",
                style = Type.Small, modifier = Modifier.padding(top = 2.dp),
            )

            Spacer(Modifier.height(18.dp))
            Overline("Formato")
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportFormat.entries.filter { media.hasVideo || !it.needsVideo }.forEach { f ->
                    Chip(f.label, o.format == f, { vm.setExportOptions(o.copy(format = f)) })
                }
            }
            Text(formatHint(o.format), style = Type.Small, modifier = Modifier.padding(top = 8.dp))

            Spacer(Modifier.height(18.dp))
            Overline("Volume final (loudness)")
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LoudnessTarget.entries.forEach { t -> Chip(t.label, o.loudness == t, { vm.setExportOptions(o.copy(loudness = t)) }) }
            }
            Text(o.loudness.detail, style = Type.Small, modifier = Modifier.padding(top = 8.dp))

            Spacer(Modifier.height(14.dp))
            Toggle(
                "Remover silêncios (jump cut)", o.silenceCut.enabled,
                { vm.setExportOptions(o.copy(silenceCut = o.silenceCut.copy(enabled = it))) },
                hint = "Corta pausas longas automaticamente. Ótimo para vídeos falados.",
            )
            if (o.silenceCut.enabled) {
                val c = o.silenceCut
                ParamFader(
                    "Pausa mínima para cortar", c.minSilenceMs.toFloat(), 300f..2000f, 700f, { "${it.toInt()} ms" },
                    { v -> vm.setExportOptions(o.copy(silenceCut = c.copy(minSilenceMs = v.toInt()))) }, step = 50f,
                )
                ParamFader(
                    "Folga em volta da fala", c.paddingMs.toFloat(), 0f..500f, 150f, { "${it.toInt()} ms" },
                    { v -> vm.setExportOptions(o.copy(silenceCut = c.copy(paddingMs = v.toInt()))) }, step = 10f,
                )
                ParamFader(
                    "Limiar de silêncio", c.thresholdDb, -65f..-25f, -45f, { String.format(Locale.US, "%.0f dB", it) },
                    { v -> vm.setExportOptions(o.copy(silenceCut = c.copy(thresholdDb = v))) }, step = 1f,
                )
                AnalysisCard(vm, u)
            }
            if (o.loudness != LoudnessTarget.Off && !o.silenceCut.enabled) AnalysisCard(vm, u)

            val doc = su.doc
            if (doc != null && !doc.isEmpty) {
                Spacer(Modifier.height(10.dp))
                Overline("Legendas")
                if (media.hasVideo && o.format == ExportFormat.Mp4) {
                    Toggle("Queimar legendas no vídeo", su.burn, subs::setBurn, hint = "Com o estilo e as palavras personalizadas. O vídeo é recodificado.")
                }
                Toggle("Salvar arquivo .srt", su.saveSrt, subs::setSaveSrt, hint = "Para YouTube, Premiere, CapCut etc. Vai para Downloads/Soundless.")
            }

            Spacer(Modifier.height(16.dp))
            Info(Ph.Lightning, "Roda em segundo plano. Dá para sair do app e acompanhar pela notificação.")
            Info(Ph.FolderOpen, if (o.format == ExportFormat.Mp4 && media.hasVideo) "Salvo em Filmes/Soundless" else "Salvo em Música/Soundless")
            Spacer(Modifier.height(16.dp))
            PrimaryButton(Ph.DownloadSimple, "Exportar") { jobId = vm.export(su.doc, su.burn, su.saveSrt) }
        }
    }
}

private fun formatHint(f: ExportFormat) = when (f) {
    ExportFormat.Mp4 -> "Imagem original preservada. Com cortes, o vídeo é recodificado."
    ExportFormat.M4a -> "Leve, ideal para compartilhar e publicar."
    ExportFormat.Wav -> "Sem perdas, para Premiere, DaVinci, CapCut ou DAWs."
    ExportFormat.Stems -> "Dois arquivos sincronizados: a voz limpa e só o ambiente removido, para mixar na edição."
}

@OptIn(UnstableApi::class)
@Composable
fun AnalysisCard(vm: EditorViewModel, u: EditorUi) {
    if (u.media == null) return
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Bg)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .padding(12.dp),
    ) {
        when (val a = u.analysis) {
            AnalysisState.None, is AnalysisState.Failed -> {
                Text("Analise para ver o resultado antes de exportar (a exportação analisa sozinha).", style = Type.Small)
                if (a is AnalysisState.Failed) Text(a.message, style = Type.Small.copy(color = Palette.Danger))
                Spacer(Modifier.height(8.dp))
                SecondaryButton(Ph.MagnifyingGlass, "Analisar agora", onClick = vm::analyze)
            }
            is AnalysisState.Running -> {
                Text("Analisando… ${(a.progress * 100).toInt()}%", style = Type.Label)
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Line)) {
                    Box(Modifier.fillMaxWidth(a.progress.coerceIn(0.01f, 1f)).fillMaxHeight().background(Palette.Signal))
                }
            }
            is AnalysisState.Ready -> {
                val an = a.analysis
                Row {
                    Column(Modifier.weight(1f)) {
                        Overline("Loudness")
                        Text(String.format(Locale.US, "%.1f LUFS", an.integratedLufs), style = Type.Value)
                    }
                    Column(Modifier.weight(1f)) {
                        Overline("True peak")
                        Text(String.format(Locale.US, "%.1f dBTP", an.truePeakDb), style = Type.Value)
                    }
                    if (u.export.silenceCut.enabled) {
                        Column(Modifier.weight(1f)) {
                            Overline("Cortes")
                            val segs = an.speechSegments(u.export.silenceCut, u.trim)
                            Text("${(segs.size - 1).coerceAtLeast(0)} · −${ExportRunner.fmtSecs(an.removedMs(u.export.silenceCut, u.trim))}", style = Type.Value)
                        }
                    }
                }
                u.export.loudness.lufs?.let { t ->
                    Text(String.format(Locale.US, "Ganho para atingir %.0f LUFS: %+.1f dB", t, t - an.integratedLufs), style = Type.Small, modifier = Modifier.padding(top = 6.dp))
                }
                if (a.stale) {
                    Text("Os ajustes mudaram desde a análise.", style = Type.Small.copy(color = Palette.Signal), modifier = Modifier.padding(top = 8.dp))
                    SecondaryButton(Ph.ArrowsClockwise, "Analisar de novo", Modifier.fillMaxWidth().padding(top = 6.dp), onClick = vm::analyze)
                }
            }
        }
    }
}

@Composable
private fun Info(icon: ImageVector, text: String) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Palette.TextFaint, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = Type.Small.copy(color = Palette.TextDim))
    }
}

@Composable
fun JobProgress(job: ExportJob, onOpenQueue: () -> Unit, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    when (val s = job.status) {
        JobStatus.Queued, is JobStatus.Running -> {
            val ph = (s as? JobStatus.Running)?.phase
            Overline(ph?.label ?: "Na fila", color = Palette.Signal)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${((ph?.progress ?: 0f) * 100).toInt()}", style = Type.Display.copy(fontFamily = Type.Value.fontFamily))
                Text(" %", style = Type.Value.copy(color = Palette.TextFaint), modifier = Modifier.padding(bottom = 5.dp))
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Line)) {
                Box(Modifier.fillMaxWidth((ph?.progress ?: 0f).coerceIn(0.01f, 1f)).fillMaxHeight().background(Palette.Signal))
            }
            Spacer(Modifier.height(10.dp))
            Text("Pode fechar esta janela ou sair do app: a exportação continua.", style = Type.Small)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(Ph.Stack, "Ver fila", Modifier.weight(1f), onClick = onOpenQueue)
                PrimaryButton(Ph.Check, "Continuar editando", Modifier.weight(1f), onClick = onClose)
            }
        }
        is JobStatus.Done -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Ph.CheckCircleFill, null, tint = Palette.Ok, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text("Pronto", style = Type.Title)
            }
            val out = s.outcome
            Text(
                listOfNotNull(out.outputs.firstOrNull()?.let { "Salvo em ${it.folder}" }, out.summary.ifBlank { null }).joinToString(" · "),
                style = Type.Body, modifier = Modifier.padding(top = 6.dp),
            )
            Spacer(Modifier.height(16.dp))
            out.outputs.forEach { o ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    SecondaryButton(Ph.ShareNetwork, "Compartilhar", Modifier.weight(1f)) { Share.send(ctx, o.uri, o.mime) }
                    PrimaryButton(Ph.PlayFill, if (out.outputs.size > 1) o.name.substringAfterLast('_').substringBefore('.').ifBlank { "Abrir" } else "Abrir", Modifier.weight(1f)) { Share.open(ctx, o.uri, o.mime) }
                }
            }
            SecondaryButton(null, "Fechar", onClick = onClose)
        }
        is JobStatus.Failed -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Ph.WarningCircleFill, null, tint = Palette.Danger, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text("A exportação falhou", style = Type.Title)
            }
            Text(s.message, style = Type.Small.copy(color = Palette.TextDim), modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(16.dp))
            SecondaryButton(Ph.Stack, "Abrir fila (tentar de novo)", onClick = onOpenQueue)
        }
        JobStatus.Cancelled -> {
            Text("Exportação cancelada.", style = Type.Body)
            Spacer(Modifier.height(12.dp))
            SecondaryButton(null, "Fechar", onClick = onClose)
        }
    }
}
