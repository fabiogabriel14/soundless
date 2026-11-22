package com.soundless.app.ui.editor

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.ParamFader
import com.soundless.app.ui.components.PrimaryButton
import com.soundless.app.ui.components.SecondaryButton
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import java.util.Locale

/** Aba Música: trilha de fundo que abaixa sozinha quando alguém fala. */
@OptIn(UnstableApi::class)
@Composable
fun MusicTools(vm: EditorViewModel, u: EditorUi, onPick: () -> Unit, modifier: Modifier = Modifier) {
    val m = u.music
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        if (!m.enabled) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel)
                    .border(1.dp, Palette.Line, RoundedCornerShape(14.dp)).padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Ph.MusicNotes, null, tint = Palette.Signal, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Música de fundo", style = Type.Title)
                }
                Text(
                    "Escolha uma música do celular. Ela abaixa sozinha quando alguém fala e volta quando a fala para, " +
                        "com entrada e saída suaves. Se for mais curta que o vídeo, repete.",
                    style = Type.Small, modifier = Modifier.padding(vertical = 8.dp),
                )
                PrimaryButton(Ph.MusicNotes, "Escolher música", onClick = onPick)
                Text("Use músicas que você tem direito de usar.", style = Type.Small, modifier = Modifier.padding(top = 8.dp))
            }
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Panel)
                .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ph.MusicNotes, null, tint = Palette.Signal, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Overline("Tocando ao fundo")
                Text(m.name.ifBlank { "Música" }, style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconBtn(Ph.ArrowsClockwise, "Trocar música", onPick, size = 38.dp)
            IconBtn(Ph.Trash, "Tirar música", vm::removeMusic, size = 38.dp)
        }
        Spacer(Modifier.height(8.dp))
        ParamFader("Volume da música", m.volumeDb, -36f..0f, -14f, { String.format(Locale.US, "%.0f dB", it) },
            { v -> vm.updateMusic { it.copy(volumeDb = v) } }, step = 1f, hint = "Volume quando ninguém está falando.")
        ParamFader("Abaixar durante a fala", -m.duckDb, 0f..30f, 12f, { if (it < 0.5f) "não abaixa" else String.format(Locale.US, "−%.0f dB", it) },
            { v -> vm.updateMusic { it.copy(duckDb = -v) } }, step = 1f, hint = "Quanto a música some para a voz aparecer.")
        ParamFader("Entrada suave", m.fadeInMs / 1000f, 0f..5f, 0.8f, { String.format(Locale.US, "%.1f s", it) },
            { v -> vm.updateMusic { it.copy(fadeInMs = (v * 1000).toInt()) } }, step = 0.1f)
        ParamFader("Saída suave", m.fadeOutMs / 1000f, 0f..8f, 1.8f, { String.format(Locale.US, "%.1f s", it) },
            { v -> vm.updateMusic { it.copy(fadeOutMs = (v * 1000).toInt()) } }, step = 0.1f)
        ParamFader("Começar a música em", m.startMs / 1000f, 0f..120f, 0f, { String.format(Locale.US, "%.0f s", it) },
            { v -> vm.updateMusic { it.copy(startMs = (v * 1000).toLong()) } }, step = 1f, hint = "Pula a introdução da música.")
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Ph.Info, null, tint = Palette.TextFaint, modifier = Modifier.size(14.dp))
            Text("Entra na exportação em vídeo MP4 e áudio M4A. Toque o vídeo para ouvir a mistura.", style = Type.Small)
        }
    }
}
