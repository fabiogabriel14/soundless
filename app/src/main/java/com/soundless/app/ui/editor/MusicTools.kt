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
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.ParamFader
import com.soundless.app.ui.components.PrimaryButton
import com.soundless.app.ui.components.SecondaryButton
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.card
import com.soundless.app.ui.theme.Type
import java.util.Locale

/** Aba Música: trilha de fundo que abaixa sozinha quando alguém fala. */
@kotlin.OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@OptIn(UnstableApi::class)
@Composable
fun MusicTools(vm: EditorViewModel, u: EditorUi, onPick: () -> Unit, modifier: Modifier = Modifier) {
    val m = u.music
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        if (!m.enabled) {
            Column(
                Modifier.fillMaxWidth().card(RoundedCornerShape(14.dp))
                    .border(1.dp, Palette.Line, RoundedCornerShape(14.dp)).padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Ph.MusicNotes, null, tint = Palette.Signal, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Música de fundo", style = Type.Title)
                }
                Text(
                    "Abaixa sozinha quando alguém fala.",
                    style = Type.Small, modifier = Modifier.padding(vertical = 8.dp),
                )
                PrimaryButton(Ph.MusicNotes, "Escolher música", onClick = onPick)
                Text("Use músicas que você tem direito de usar.", style = Type.Small, modifier = Modifier.padding(top = 8.dp))
            }
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().card(RoundedCornerShape(12.dp))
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
        val total = u.cuts.finalMs.takeIf { it > 0 } ?: (u.trim.end(u.media?.durationMs ?: 0) - u.trim.startMs)
        val end = m.endIn(total)

        Overline("Na linha do tempo", Modifier.padding(top = 14.dp))
        Text(
            "Entra em ${fmtTime(m.inMs, tenths = true)} e sai em ${fmtTime(end, tenths = true)}" +
                if (m.outMs < 0 && (m.loop || m.lengthMs == 0L)) " (fim do vídeo)." else ".",
            style = Type.Small, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
        )
        Text("A faixa verde na linha do tempo mostra onde ela toca. Leve o cursor até o ponto e toque:", style = Type.Small)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Entrar aqui", false, vm::musicInHere, icon = Ph.ArrowLineRight)
            Chip("Sair aqui", false, vm::musicOutHere, icon = Ph.ArrowLineLeft)
        }
        if (m.inMs > 0 || m.outMs >= 0) {
            Chip("Tocar o vídeo inteiro", false, { vm.updateMusic { it.copy(inMs = 0, outMs = -1) } }, Modifier.padding(top = 8.dp), icon = Ph.ArrowCounterClockwise)
        }
        Toggle("Repetir quando acabar", m.loop, { on -> vm.updateMusic { it.copy(loop = on) } },
            hint = if (m.loop) "Recomeça do mesmo ponto até sair." else "Para quando a música acabar.")

        Overline("Trecho da música", Modifier.padding(top = 14.dp))
        val maxStart = ((m.lengthMs.takeIf { it > 0 } ?: 300_000L) / 1000f - 1f).coerceAtLeast(1f)
        ParamFader("Começar a música em", m.startMs / 1000f, 0f..maxStart, 0f, { fmtTime((it * 1000).toLong()) },
            { v -> vm.updateMusic { it.copy(startMs = (v * 1000).toLong()) } }, step = 0.5f, hint = "Pula a introdução ou escolhe o refrão.")

        Overline("Volume", Modifier.padding(top = 14.dp))
        ParamFader("Volume da música", m.volumeDb, -36f..0f, -14f, { String.format(Locale.US, "%.0f dB", it) },
            { v -> vm.updateMusic { it.copy(volumeDb = v) } }, step = 1f, hint = "Volume quando ninguém está falando.")
        ParamFader("Abaixar durante a fala", -m.duckDb, 0f..30f, 12f, { if (it < 0.5f) "não abaixa" else String.format(Locale.US, "−%.0f dB", it) },
            { v -> vm.updateMusic { it.copy(duckDb = -v) } }, step = 1f, hint = "Quanto a música some para a voz aparecer.")
        ParamFader("Entrada suave", m.fadeInMs / 1000f, 0f..5f, 0.8f, { String.format(Locale.US, "%.1f s", it).replace('.', ',') },
            { v -> vm.updateMusic { it.copy(fadeInMs = (v * 1000).toInt()) } }, step = 0.1f, hint = "Sobe aos poucos ao entrar.")
        ParamFader("Saída suave", m.fadeOutMs / 1000f, 0f..8f, 1.8f, { String.format(Locale.US, "%.1f s", it).replace('.', ',') },
            { v -> vm.updateMusic { it.copy(fadeOutMs = (v * 1000).toInt()) } }, step = 0.1f, hint = "Desce aos poucos antes de sair.")

        Overline("Efeito", Modifier.padding(top = 14.dp))
        androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            com.soundless.app.core.MusicFx.entries.forEach { fx -> Chip(fx.label, m.effect == fx, { vm.updateMusic { it.copy(effect = fx) } }) }
        }
        Text(m.effect.detail, style = Type.Small, modifier = Modifier.padding(top = 6.dp, bottom = 6.dp))
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Ph.Info, null, tint = Palette.TextFaint, modifier = Modifier.size(14.dp))
            Text("Entra na exportação em vídeo MP4 e áudio M4A. Toque o vídeo para ouvir a mistura.", style = Type.Small)
        }
    }
}
