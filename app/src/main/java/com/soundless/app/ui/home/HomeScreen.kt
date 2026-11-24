package com.soundless.app.ui.home

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.soundless.app.data.Project
import com.soundless.app.media.MediaProbe
import com.soundless.app.ui.components.ConfirmDialog
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.editor.fmtTime
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

data class HomeActions(
    val pickVideo: () -> Unit,
    val pickAudio: () -> Unit,
    val record: () -> Unit,
    val openProject: (Project) -> Unit,
    val removeProject: (Project) -> Unit,
    val openQueue: () -> Unit,
    val openSettings: () -> Unit,
    val newVideoProject: () -> Unit = {},
    val openVProject: (String) -> Unit = {},
    val removeVProject: (String) -> Unit = {},
)

@Composable
fun HomeScreen(recent: List<Project>, activeJobs: Int, loading: Boolean, actions: HomeActions, vprojects: List<com.soundless.app.vedit.VProject> = emptyList()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Wordmark()
                Spacer(Modifier.weight(1f))
                Box {
                    IconBtn(Ph.Stack, "Fila de exportação", actions.openQueue)
                    if (activeJobs > 0) {
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 4.dp).size(16.dp).clip(CircleShape).background(Palette.Signal),
                            contentAlignment = Alignment.Center,
                        ) { Text("$activeJobs", style = Type.Overline.copy(color = Palette.Bg)) }
                    }
                }
                IconBtn(Ph.GearSix, "Configurações", actions.openSettings)
            }
            Spacer(Modifier.height(26.dp))
            Text("Voz limpa,\nsem sair do celular.", style = Type.Display)
            Spacer(Modifier.height(10.dp))
            Text(
                "Remove ruído, vento, chiado e eco de vídeos e áudios, com IA rodando no aparelho. Nada é enviado para a internet.",
                style = Type.Body,
            )
            Spacer(Modifier.height(22.dp))
            HeroWave(Modifier.fillMaxWidth().height(70.dp))
            Spacer(Modifier.height(22.dp))
            NewVideoProject(actions.newVideoProject)
            if (vprojects.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                VProjectsRow(vprojects, actions)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile(Ph.FilmStrip, "Vídeo", "MP4 · MOV · WebM", actions.pickVideo, Modifier.weight(1f))
                Tile(Ph.MusicNotes, "Áudio", "MP3 · WAV · M4A", actions.pickAudio, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile(Ph.Microphone, "Gravar", "Voz com prévia limpa", actions.record, Modifier.weight(1f))
                Tile(Ph.Stack, "Exportações", if (activeJobs > 0) "$activeJobs em andamento" else "Fila e arquivos prontos", actions.openQueue, Modifier.weight(1f))
            }
            if (loading) Text("Abrindo arquivo…", style = Type.Small, modifier = Modifier.padding(top = 12.dp))
            Spacer(Modifier.height(28.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Overline("Projetos", Modifier.weight(1f))
                if (recent.isNotEmpty()) Text("segure para remover", style = Type.Small)
            }
            Spacer(Modifier.height(8.dp))
            if (recent.isEmpty()) {
                Text(
                    "Os arquivos que você abrir aparecem aqui, com os ajustes e o corte que você deixou.",
                    style = Type.Small, modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
        // grade de 2 colunas com miniatura grande
        items(recent.chunked(2), key = { row -> row.joinToString { it.uri.toString() } }) { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { p -> ProjectCard(p, actions, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun Wordmark() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(width = 22.dp, height = 18.dp)) {
            val bars = listOf(0.35f, 0.75f, 0.5f, 1f, 0.6f, 0.3f)
            val w = 2.5.dp.toPx(); val gap = (size.width - w * bars.size) / (bars.size - 1)
            bars.forEachIndexed { i, a ->
                val h = a * size.height
                drawRoundRect(if (i >= 3) Palette.Signal else Palette.TextFaint, Offset(i * (w + gap), (size.height - h) / 2), Size(w, h), CornerRadius(w / 2))
            }
        }
        Spacer(Modifier.width(8.dp))
        Text("SOUNDLESS", style = Type.Overline.copy(color = Palette.Text))
    }
}

@Composable
private fun Tile(icon: ImageVector, title: String, sub: String, onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(Palette.Raised), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Palette.Signal, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = Type.Title)
        Text(sub, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentRow(p: Project, actions: HomeActions) {
    var confirm by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var thumb by remember(p.uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(p.uri) {
        if (p.hasVideo) thumb = withContext(Dispatchers.IO) { MediaProbe.thumbnail(ctx, p.uri) }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = { actions.openProject(p) }, onLongClick = { confirm = true })
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 64.dp, height = 44.dp).clip(RoundedCornerShape(8.dp)).background(Palette.Raised),
            contentAlignment = Alignment.Center,
        ) {
            val t = thumb
            if (t != null) Image(t.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(if (p.hasVideo) Ph.FilmStrip else Ph.Waveform, null, tint = Palette.TextFaint, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${fmtTime(p.durationMs)} · ${DateFormat.getDateInstance(DateFormat.SHORT).format(Date(p.lastOpened))}",
                style = Type.Small,
            )
        }
        Icon(Ph.CaretRight, null, tint = Palette.TextFaint, modifier = Modifier.size(16.dp))
    }
    if (confirm) {
        ConfirmDialog(
            "Remover dos recentes?", "O arquivo original não é apagado. Só some desta lista, junto com os ajustes salvos.",
            "Remover", danger = true, onConfirm = { actions.removeProject(p); confirm = false }, onDismiss = { confirm = false },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectCard(p: Project, actions: HomeActions, modifier: Modifier) {
    var confirm by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var thumb by remember(p.uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(p.uri) {
        if (p.hasVideo) thumb = withContext(Dispatchers.IO) { runCatching { MediaProbe.thumbnail(ctx, p.uri) }.getOrNull() }
    }
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = { actions.openProject(p) }, onLongClick = { confirm = true }),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(14.dp)).background(Palette.Panel)
                .border(1.dp, Palette.Line, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val t = thumb
            if (t != null) {
                Image(t.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(if (p.hasVideo) Ph.FilmStrip else Ph.Waveform, null, tint = Palette.TextFaint, modifier = Modifier.size(28.dp))
            }
            // duração
            Text(
                fmtTime(p.durationMs), style = Type.Small.copy(color = Palette.Text),
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(6.dp))
                    .background(Palette.Bg.copy(alpha = 0.75f)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
            // o que já foi feito no projeto
            val feats = buildList {
                if (p.edit.cutsAnything) add(Ph.Scissors)
                if (p.edit.movesVideo) add(Ph.Sparkle)
                if (p.music.enabled) add(Ph.MusicNotes)
            }
            if (feats.isNotEmpty()) {
                Row(
                    Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(6.dp))
                        .background(Palette.Bg.copy(alpha = 0.75f)).padding(horizontal = 5.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) { feats.forEach { Icon(it, null, tint = Palette.Signal, modifier = Modifier.size(12.dp)) } }
            }
        }
        Text(p.name, style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, start = 2.dp))
        Text(
            DateFormat.getDateInstance(DateFormat.SHORT).format(Date(p.lastOpened)),
            style = Type.Small, modifier = Modifier.padding(start = 2.dp, bottom = 2.dp),
        )
    }
    if (confirm) {
        ConfirmDialog(
            "Remover dos projetos?", "O arquivo original não é apagado. Só some desta lista, junto com os ajustes salvos.",
            "Remover", danger = true, onConfirm = { actions.removeProject(p); confirm = false }, onDismiss = { confirm = false },
        )
    }
}

/** Ilustração procedural: a mesma fala, ruidosa à esquerda e limpa à direita. */
@Composable
private fun HeroWave(modifier: Modifier) {
    Canvas(modifier) {
        val bar = 3.dp.toPx()
        val gap = 2.5.dp.toPx()
        val n = ((size.width + gap) / (bar + gap)).toInt()
        val mid = size.height / 2
        for (i in 0 until n) {
            val t = i / n.toFloat()
            val speech = (abs(sin(i * 0.21f)) * abs(sin(i * 0.047f + 0.6f))).let { it * it * 0.9f }
            val noise = 0.16f + 0.10f * abs(sin(i * 12.9898f) * 43758.547f % 1f)
            val clean = 1f / (1f + exp(-(t - 0.5f) * 18f))
            val amp = (speech + noise * (1f - clean)).coerceIn(0.03f, 1f)
            val h = amp * size.height
            drawRoundRect(lerp(Palette.TextFaint, Palette.Signal, clean), Offset(i * (bar + gap), mid - h / 2), Size(bar, h), CornerRadius(bar / 2))
        }
    }
}

/** Entrada do editor de vídeo completo (linha do tempo estilo CapCut). */
@Composable
private fun NewVideoProject(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Palette.SignalDeep, Palette.Raised)))
            .clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(Palette.Signal), contentAlignment = Alignment.Center) {
            Icon(Ph.Plus, null, tint = Palette.Bg, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Novo projeto de vídeo", style = Type.Title)
            Text("Editor com linha do tempo: cortes, textos, música, filtros, transições e estabilização", style = Type.Small)
        }
        Icon(Ph.CaretRight, null, tint = Palette.Text, modifier = Modifier.size(18.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VProjectsRow(list: List<com.soundless.app.vedit.VProject>, actions: HomeActions) {
    var remove by remember { mutableStateOf<com.soundless.app.vedit.VProject?>(null) }
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(list, key = { it.id }) { p ->
            val ctx = LocalContext.current
            var thumb by remember(p.id) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(p.clips.firstOrNull()?.uri) {
                val c = p.clips.firstOrNull() ?: return@LaunchedEffect
                thumb = withContext(Dispatchers.IO) {
                    runCatching {
                        if (c.isImage) ctx.contentResolver.openInputStream(android.net.Uri.parse(c.uri))?.use {
                            android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 })
                        } else MediaProbe.thumbnail(ctx, android.net.Uri.parse(c.uri))
                    }.getOrNull()
                }
            }
            Column(
                Modifier.width(118.dp).clip(RoundedCornerShape(12.dp)).background(Palette.Panel)
                    .combinedClickable(onClick = { actions.openVProject(p.id) }, onLongClick = { remove = p }),
            ) {
                Box(Modifier.fillMaxWidth().height(150.dp).background(Palette.Raised)) {
                    thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    Text(
                        fmtTime(p.durationMs), style = Type.Small.copy(color = androidx.compose.ui.graphics.Color.White),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(4.dp))
                            .background(androidx.compose.ui.graphics.Color(0x99000000)).padding(horizontal = 4.dp),
                    )
                }
                Text(p.name, style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp))
            }
        }
    }
    remove?.let { p ->
        ConfirmDialog("Excluir projeto?", "\"${p.name}\" sai da lista. Os vídeos originais continuam na galeria.", "Excluir", danger = true,
            onConfirm = { actions.removeVProject(p.id); remove = null }, onDismiss = { remove = null })
    }
}
