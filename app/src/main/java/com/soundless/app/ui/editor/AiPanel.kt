package com.soundless.app.ui.editor

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.ParamFader
import com.soundless.app.ui.components.PrimaryButton
import com.soundless.app.ui.components.SecondaryButton
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Voz de estúdio em destaque, no topo da Limpeza: é o resultado mais forte do app.
 * Um toque liga; o processamento (e o progresso) aparece dentro do próprio cartão.
 */
@OptIn(UnstableApi::class)
@Composable
fun StudioVoiceCard(vm: EditorViewModel, durationMs: Long) {
    val ai by vm.aiUi.collectAsState()
    val s = ai.settings
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().padding(top = 6.dp).clip(shape)
            .border(1.5.dp, Palette.Hero, shape)
            .background(Palette.SignalDeep).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(Palette.Hero), contentAlignment = Alignment.Center) {
                Icon(Ph.Sparkle, null, tint = Palette.Bg, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Voz de estúdio", style = Type.Title)
                Text("A IA refaz a sua voz limpa e encorpada, como gravada em estúdio.", style = Type.Small)
            }
            androidx.compose.material3.Switch(
                checked = s.studio, onCheckedChange = { on -> vm.setAi(s.copy(studio = on)) },
                colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = Palette.Signal, checkedThumbColor = Palette.Bg),
            )
        }
        if (s.studio) {
            ParamFader(
                "Intensidade", s.strengthDb, 6f..40f, 40f,
                { if (it >= 39.5f) "máx." else String.format(Locale.US, "−%.0f dB", it) },
                { v -> vm.setAi(s.copy(strengthDb = v)) },
                hint = "Menos = mais natural.", step = 1f,
            )
            AiProcessStatus(vm, durationMs)
        }
    }
}

/** Separar a voz da música de fundo (IA). */
@OptIn(UnstableApi::class)
@Composable
fun AiAudioPanel(vm: EditorViewModel, durationMs: Long) {
    val ai by vm.aiUi.collectAsState()
    val s = ai.settings

    Toggle(
        "Separar a voz da música", s.separate, { on -> vm.setAi(s.copy(separate = on, voice = 1f, music = if (on) 0f else s.music)) },
        hint = "Isola a voz da música (ou fica só com a música).",
    )
    if (s.separate) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            Chip("Só a voz", s.voice > 0.01f && s.music <= 0.01f, { vm.setAi(s.copy(voice = 1f, music = 0f)) })
            Chip("Só a música", s.voice <= 0.01f && s.music > 0.01f, { vm.setAi(s.copy(voice = 0f, music = 1f)) })
            Chip("Mistura", s.voice > 0.01f && s.music > 0.01f, { vm.setAi(s.copy(voice = 1f, music = 0.35f)) })
        }
        ParamFader("Volume da voz", s.voice, 0f..1.5f, 1f, ::pct, { v -> vm.setAi(s.copy(voice = v)) }, step = 0.01f)
        ParamFader("Volume da música", s.music, 0f..1.5f, 0f, ::pct, { v -> vm.setAi(s.copy(music = v)) }, step = 0.01f)
        if (s.bypassCleaner) {
            Text(
                "Com música na mistura, a limpeza de ruído das outras abas fica desligada para não apagar a música.",
                style = Type.Small.copy(color = Palette.Raw), modifier = Modifier.padding(top = 4.dp),
            )
        }
    }

    // com a voz de estúdio ligada, o botão fica no cartão dela
    if (!s.studio) AiProcessStatus(vm, durationMs)
}

/** Processar, progresso e resultado da IA de áudio. */
@OptIn(UnstableApi::class)
@Composable
private fun AiProcessStatus(vm: EditorViewModel, durationMs: Long) {
    val ai by vm.aiUi.collectAsState()
    val s = ai.settings
    val busy = ai.busy != null
    Spacer(Modifier.height(12.dp))
    when {
        busy -> {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Raised).padding(14.dp)) {
                Text(ai.busy ?: "", style = Type.Label)
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { ai.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(),
                    color = Palette.Signal, trackColor = Palette.Line,
                )
                Spacer(Modifier.height(6.dp))
                Text("${(ai.progress * 100).roundToInt()}% · pode continuar editando", style = Type.Small)
                Spacer(Modifier.height(10.dp))
                SecondaryButton(Ph.X, "Cancelar", onClick = vm::cancelAi)
            }
        }
        s.active && ai.pending -> {
            val mb = vm.aiDownloadMb()
            val minutes = durationMs / 60_000.0
            val est = when {
                s.separate -> "cerca de ${String.format(Locale.US, "%.0f", (minutes * 0.8).coerceAtLeast(1.0))} min"
                else -> "menos de ${String.format(Locale.US, "%.0f", (minutes * 0.5).coerceAtLeast(1.0))} min"
            }
            PrimaryButton(Ph.Sparkle, "Processar com IA", onClick = vm::processAi)
            Text(
                buildString {
                    append("Tempo estimado: ").append(est).append(" (depende do celular).")
                    if (mb > 0) append(" Baixa uma vez o modelo de IA ($mb MB).")
                },
                style = Type.Small, modifier = Modifier.padding(top = 6.dp),
            )
        }
        s.active && ai.file != null -> {
            Text("Voz refeita pela IA ligada na prévia e no vídeo final.", style = Type.Small.copy(color = Palette.Ok))
        }
    }
    ai.error?.let {
        Text(it, style = Type.Small.copy(color = Palette.Danger), modifier = Modifier.padding(top = 8.dp))
    }
}
