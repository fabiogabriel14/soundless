package com.soundless.app.ui.editor

import androidx.compose.foundation.clickable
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
        containerColor = Palette.PanelSolid,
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

            // o que vai no arquivo, antes das opções
            Spacer(Modifier.height(14.dp))
            Overline("Vai no arquivo")
            Spacer(Modifier.height(8.dp))
            val lyricOn = !media.hasVideo && su.lyric.enabled && su.doc?.isEmpty == false
            val video = (media.hasVideo || lyricOn) && o.format == ExportFormat.Mp4
            val withMusic = u.music.enabled && (o.format == ExportFormat.Mp4 || o.format == ExportFormat.M4a)
            val presetName = vm.presets.all.firstOrNull { it.id == u.presetId }?.name ?: "ajustes próprios"
            val cutsN = ((u.cuts.keep?.size ?: 1) - 1).coerceAtLeast(0)
            val subsOn = su.doc?.isEmpty == false
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                IncludeChip(Ph.SparkleFill, "Som limpo · $presetName", true)
                IncludeChip(Ph.Scissors, if (cutsN > 0) "$cutsN cortes · −${ExportRunner.fmtSecs(u.cuts.removedMs)}" else "Sem cortes", cutsN > 0)
                if (media.hasVideo) IncludeChip(
                    Ph.Subtitles, if (subsOn && video && su.burn) "Legendas" else "Sem legendas", subsOn && video && su.burn,
                    onClick = if (subsOn && video) ({ subs.setBurn(!su.burn) }) else null,
                )
                if (lyricOn) IncludeChip(Ph.FilmStrip, if (video) "Vídeo com letra · ${su.lyric.aspect.label}" else "Letra (escolha Vídeo MP4)", video)
                if (video && u.edit.transition != com.soundless.app.core.Transition.None) IncludeChip(Ph.Sparkle, u.edit.transition.label, true)
                if (video && u.edit.frame != com.soundless.app.core.Frame.Original) IncludeChip(Ph.FrameCorners, "Formato ${u.edit.frame.label}", true)
                if (u.music.enabled) IncludeChip(Ph.MusicNotes, if (withMusic) "Música" else "Música (não em WAV)", withMusic)
                if (u.settings.profileReduction > 0.01f && u.noiseLearned) IncludeChip(Ph.CrosshairSimple, "Ruído aprendido", true)
            }

            Spacer(Modifier.height(18.dp))
            Overline("Formato")
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportFormat.entries.filter { media.hasVideo || lyricOn || !it.needsVideo }.forEach { f ->
                    Chip(f.label, o.format == f, { vm.setExportOptions(o.copy(format = f)) })
                }
            }
            Text(formatHint(o.format), style = Type.Small, modifier = Modifier.padding(top = 8.dp))

            // várias versões de uma vez (um arquivo por formato)
            var versions by remember { mutableStateOf(setOf(u.edit.frame)) }
            if (media.hasVideo && o.format == ExportFormat.Mp4) {
                Spacer(Modifier.height(18.dp))
                Overline("Versões")
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.soundless.app.core.Frame.entries.forEach { f ->
                        Chip(f.label, f in versions, {
                            versions = if (f in versions) (versions - f).ifEmpty { versions } else versions + f
                        })
                    }
                }
                if (versions.size > 1) Text("${versions.size} arquivos, um por formato. A legenda se ajusta a cada um.", style = Type.Small, modifier = Modifier.padding(top = 8.dp))
            }

            Spacer(Modifier.height(18.dp))
            Overline("Volume final (loudness)")
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LoudnessTarget.entries.forEach { t -> Chip(t.label, o.loudness == t, { vm.setExportOptions(o.copy(loudness = t)) }) }
            }
            Text(o.loudness.detail, style = Type.Small, modifier = Modifier.padding(top = 8.dp))

            if (o.loudness != LoudnessTarget.Off) AnalysisCard(vm, u)

            if (u.music.enabled && (o.format == ExportFormat.Wav || o.format == ExportFormat.Stems)) {
                Info(Ph.Info, "A música de fundo não entra em WAV/stems.")
            }


            val doc = su.doc
            if (doc != null && !doc.isEmpty) {
                Spacer(Modifier.height(10.dp))
                Overline("Legendas")
                Toggle("Também salvar as legendas em arquivo (.srt)", su.saveSrt, subs::setSaveSrt, hint = "Para subir no YouTube ou em outro editor. Vai para Downloads/Soundless.")
            }

            Spacer(Modifier.height(16.dp))
            Info(Ph.Lightning, "Continua mesmo se você sair do app.")
            Info(Ph.FolderOpen, if (video) "Salvo em Filmes/Soundless" else "Salvo em Música/Soundless")
            Spacer(Modifier.height(16.dp))
            PrimaryButton(Ph.DownloadSimple, if (versions.size > 1 && video) "Exportar ${versions.size} versões" else "Exportar") {
                jobId = vm.export(su.doc, su.burn, su.saveSrt, su.lyric.takeIf { lyricOn }, frames = versions.toList().sortedBy { it.ordinal }.takeIf { video })
            }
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
            val media = out.outputs.filterNot { it.name.endsWith(".srt") }
            media.forEach { o ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    SecondaryButton(Ph.ShareNetwork, "Compartilhar", Modifier.weight(1f)) { Share.send(ctx, o.uri, o.mime) }
                    PrimaryButton(Ph.PlayFill, outputLabel(o, media.size), Modifier.weight(1f)) { Share.open(ctx, o.uri, o.mime) }
                }
            }
            out.outputs.filter { it.name.endsWith(".srt") }.forEach { o ->
                SecondaryButton(Ph.Subtitles, "Compartilhar legendas (.srt)", Modifier.fillMaxWidth().padding(bottom = 8.dp)) { Share.send(ctx, o.uri, o.mime) }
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

/** Item do resumo da exportação: aceso = vai no arquivo. */
@Composable
private fun IncludeChip(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, on: Boolean, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.clip(RoundedCornerShape(9.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).background(if (on) Palette.SignalDeep else Palette.Bg)
            .border(1.dp, if (on) Palette.Signal.copy(alpha = 0.45f) else Palette.Line, RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (on) Palette.Signal else Palette.TextFaint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = Type.Small.copy(color = if (on) Palette.Text else Palette.TextFaint))
    }
}

/** Rótulo do botão de abrir: diz o que é o arquivo, nunca o carimbo de hora do nome. */
private fun outputLabel(o: com.soundless.app.export.SavedOutput, count: Int): String {
    val n = o.name.substringBeforeLast('.')
    return when {
        n.endsWith("_voz") -> "Abrir voz"
        n.endsWith("_ambiente") -> "Abrir ambiente"
        count > 1 -> Regex("(\\d+)x(\\d+)$").find(n)?.let { "Abrir ${it.groupValues[1]}:${it.groupValues[2]}" } ?: "Abrir"
        o.mime.startsWith("video") -> "Abrir vídeo"
        else -> "Abrir áudio"
    }
}
