package com.soundless.app.ui.queue

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.export.ExportJob
import com.soundless.app.export.ExportQueue
import com.soundless.app.export.JobStatus
import com.soundless.app.ui.Share
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type

@UnstableApi
@Composable
fun QueueScreen(jobs: List<ExportJob>, queue: ExportQueue, onBack: () -> Unit) {
    BackHandler { onBack() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ph.ArrowLeft, "Voltar", onBack)
            Column(Modifier.weight(1f)) {
                Text("Fila de exportação", style = Type.Title)
                val active = jobs.count { !it.status.finished }
                Text(if (active == 0) "Nada processando" else "$active em andamento", style = Type.Small)
            }
            if (jobs.any { it.status.finished }) {
                Text(
                    "Limpar concluídos", style = Type.Label.copy(color = Palette.TextDim),
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { queue.clearFinished() }.padding(8.dp),
                )
            }
        }
        if (jobs.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Ph.Stack, null, tint = Palette.TextFaint, modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(12.dp))
                Text("Nenhuma exportação ainda", style = Type.Label)
                Text("Exportações e lotes aparecem aqui e continuam mesmo com o app fechado.", style = Type.Small, modifier = Modifier.padding(top = 4.dp))
            }
            return
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(jobs.reversed(), key = { it.id }) { JobCard(it, queue) }
        }
    }
}

@UnstableApi
@Composable
private fun JobCard(job: ExportJob, queue: ExportQueue) {
    val ctx = LocalContext.current
    val r = job.request
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (icon, tint) = when (job.status) {
                is JobStatus.Done -> Ph.CheckCircleFill to Palette.Ok
                is JobStatus.Failed -> Ph.WarningCircleFill to Palette.Danger
                JobStatus.Cancelled -> Ph.XCircleFill to Palette.TextFaint
                is JobStatus.Running -> Ph.CircleFill to Palette.Signal
                JobStatus.Queued -> Ph.Hourglass to Palette.TextFaint
            }
            Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(job.title, style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(r.options.format.label, r.presetName, r.options.loudness.lufs?.let { "${it.toInt()} LUFS" },
                        if (r.options.silenceCut.enabled) "sem silêncios" else null).joinToString(" · "),
                    style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!job.status.finished) IconBtn(Ph.X, "Cancelar", { queue.cancel(job.id) }, size = 36.dp, tint = Palette.TextDim)
        }
        when (val s = job.status) {
            is JobStatus.Running -> {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Overline(s.phase.label, Modifier.weight(1f), color = Palette.Signal)
                    Text("${(s.phase.progress * 100).toInt()}%", style = Type.Value)
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Line)) {
                    Box(Modifier.fillMaxWidth(s.phase.progress.coerceIn(0.01f, 1f)).fillMaxHeight().background(Palette.Signal))
                }
            }
            is JobStatus.Done -> {
                if (s.outcome.summary.isNotBlank()) Text(s.outcome.summary, style = Type.Small.copy(color = Palette.TextDim), modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    s.outcome.outputs.forEach { o ->
                        Action(Ph.PlayFill, if (s.outcome.outputs.size > 1) o.name.substringAfterLast('_').substringBefore('.') else "Abrir") { Share.open(ctx, o.uri, o.mime) }
                    }
                    Action(Ph.ShareNetwork, "Compartilhar") {
                        val outs = s.outcome.outputs
                        if (outs.size == 1) Share.send(ctx, outs[0].uri, outs[0].mime) else Share.sendMany(ctx, outs.map { it.uri }, "audio/*")
                    }
                }
            }
            is JobStatus.Failed -> {
                Text(s.message, style = Type.Small.copy(color = Palette.TextDim), modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.padding(top = 8.dp)) { Action(Ph.ArrowsClockwise, "Tentar de novo") { queue.retry(job.id) } }
            }
            else -> Unit
        }
    }
}

@Composable
private fun Action(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, Palette.LineStrong, RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Palette.Text, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = Type.Label)
    }
}
