package com.limpasom.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.limpasom.app.media.ExportState
import com.limpasom.app.media.MediaInfo
import com.limpasom.app.ui.components.Segmented
import com.limpasom.app.ui.icons.Ph
import com.limpasom.app.ui.theme.Palette
import com.limpasom.app.ui.theme.Type

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    media: MediaInfo,
    state: ExportState,
    onStart: (audioOnly: Boolean) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { if (state !is ExportState.Running) onDismiss() },
        sheetState = sheet,
        containerColor = Palette.Panel,
        contentColor = Palette.Text,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.LineStrong))
        },
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            AnimatedContent(
                targetState = state::class,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "export",
            ) { kind ->
                when (kind) {
                    ExportState.Running::class -> Running((state as? ExportState.Running)?.progress ?: 0f, onCancel)
                    ExportState.Done::class -> (state as? ExportState.Done)?.let { Done(it, onDismiss) }
                    ExportState.Failed::class -> Failed((state as? ExportState.Failed)?.message.orEmpty()) { onStart(false) }
                    else -> Setup(media, onStart)
                }
            }
        }
    }
}

@Composable
private fun Setup(media: MediaInfo, onStart: (Boolean) -> Unit) {
    var audioOnly by remember { mutableStateOf(!media.hasVideo) }
    Column {
        Text("EXPORTAR", style = Type.Overline)
        Spacer(Modifier.height(6.dp))
        Text("Salvar a versão limpa", style = Type.Title)
        Spacer(Modifier.height(16.dp))
        if (media.hasVideo) {
            Segmented(
                listOf(false, true), audioOnly,
                label = { if (it) "Só áudio · M4A" else "Vídeo · MP4" },
                onSelect = { audioOnly = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
        }
        InfoLine(Ph.Lightning, if (!audioOnly) "A imagem é copiada sem recompressão: só o áudio é refeito." else "Áudio AAC em contêiner MP4 (.m4a).")
        InfoLine(Ph.Cpu, "Processado no aparelho com as configurações atuais.")
        InfoLine(Ph.FolderOpen, if (!audioOnly) "Salvo em Filmes/LimpaSom" else "Salvo em Música/LimpaSom")
        Spacer(Modifier.height(18.dp))
        PrimaryButton(Ph.DownloadSimple, "Exportar agora") { onStart(audioOnly) }
    }
}

@Composable
private fun Running(progress: Float, onCancel: () -> Unit) {
    val p by animateFloatAsState(progress, label = "p")
    Column {
        Text("PROCESSANDO", style = Type.Overline.copy(color = Palette.Signal))
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${(p * 100).toInt()}", style = Type.Display.copy(fontFamily = Type.Value.fontFamily))
            Text(" %", style = Type.Value.copy(color = Palette.TextFaint), modifier = Modifier.padding(bottom = 5.dp))
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Line)) {
            Box(Modifier.fillMaxWidth(p.coerceIn(0.01f, 1f)).fillMaxHeight().background(Palette.Signal))
        }
        Spacer(Modifier.height(10.dp))
        Text("Mantenha o app aberto. A IA processa mais rápido que o tempo real.", style = Type.Small)
        Spacer(Modifier.height(18.dp))
        SecondaryButton(Ph.X, "Cancelar", onClick = onCancel)
    }
}

@Composable
private fun Done(done: ExportState.Done, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Ph.CheckCircleFill, null, tint = Palette.Ok, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text("Pronto", style = Type.Title)
        }
        Spacer(Modifier.height(6.dp))
        Text("Salvo em ${done.label}", style = Type.Body)
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(Ph.ShareNetwork, "Compartilhar", Modifier.weight(1f)) { share(ctx, done.uri, done.mime) }
            PrimaryButton(Ph.PlayFill, "Abrir", Modifier.weight(1f)) { open(ctx, done.uri, done.mime) }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "Fechar",
            style = Type.Label.copy(color = Palette.TextDim),
            modifier = Modifier.align(Alignment.CenterHorizontally).clickable(onClick = onDismiss).padding(10.dp),
        )
    }
}

@Composable
private fun Failed(message: String, onRetry: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Ph.WarningCircleFill, null, tint = Palette.Danger, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text("A exportação falhou", style = Type.Title)
        }
        Spacer(Modifier.height(8.dp))
        Text(message, style = Type.Value.copy(color = Palette.TextDim, fontSize = Type.Small.fontSize))
        Spacer(Modifier.height(18.dp))
        PrimaryButton(Ph.ArrowCounterClockwise, "Tentar de novo", onClick = onRetry)
    }
}

@Composable
private fun InfoLine(icon: ImageVector, text: String) {
    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Palette.TextFaint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = Type.Body)
    }
}

@Composable
fun PrimaryButton(icon: ImageVector, text: String, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) =
    ButtonBase(icon, text, onClick, modifier, Palette.Signal, Palette.Bg, null)

@Composable
fun SecondaryButton(icon: ImageVector, text: String, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) =
    ButtonBase(icon, text, onClick, modifier, Color.Transparent, Palette.Text, Palette.LineStrong)

@Composable
private fun ButtonBase(icon: ImageVector, text: String, onClick: () -> Unit, modifier: Modifier, bg: Color, fg: Color, border: Color?) {
    Row(
        modifier
            .height(50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .then(if (border != null) Modifier.border(1.dp, border, RoundedCornerShape(12.dp)) else Modifier)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = Type.Label.copy(color = fg))
    }
}

private fun share(ctx: Context, uri: Uri, mime: String) {
    val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(i, "Compartilhar"))
}

private fun open(ctx: Context, uri: Uri, mime: String) {
    runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}
