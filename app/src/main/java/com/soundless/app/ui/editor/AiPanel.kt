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

/** IA de áudio: voz de estúdio e separação de voz e música, tudo no aparelho. */
@OptIn(UnstableApi::class)
@Composable
fun AiAudioPanel(vm: EditorViewModel, durationMs: Long) {
    val ai by vm.aiUi.collectAsState()
    val s = ai.settings
    val busy = ai.busy != null

    Text(
        "Redes neurais que rodam no próprio celular. O processamento é feito uma vez por vídeo; depois, mexer nos volumes é instantâneo.",
        style = Type.Small, modifier = Modifier.padding(vertical = 6.dp),
    )

    Overline("Voz de estúdio", Modifier.padding(top = 10.dp))
    Toggle(
        "Voz de estúdio (IA)", s.studio, { on -> vm.setAi(s.copy(studio = on)) },
        hint = "Reconstrói a voz: tira ruído, eco de sala, vento e chiado, e deixa a fala limpa e encorpada.",
    )
    if (s.studio) {
        ParamFader(
            "Intensidade", s.strengthDb, 6f..40f, 40f,
            { if (it >= 39.5f) "máx." else String.format(Locale.US, "−%.0f dB", it) },
            { v -> vm.setAi(s.copy(strengthDb = v)) },
            hint = "Menos = mais natural, mantém um pouco do ambiente.", step = 1f,
        )
    }

    Overline("Separar voz e música", Modifier.padding(top = 16.dp))
    Toggle(
        "Separar voz e música (IA)", s.separate, { on -> vm.setAi(s.copy(separate = on, voice = 1f, music = if (on) 0f else s.music)) },
        hint = "Isola a fala do fundo musical. Serve para tirar uma música com direitos autorais ou para usar só a trilha.",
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

    Spacer(Modifier.height(14.dp))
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
            Text("✓ Áudio da IA ativo na prévia e na exportação.", style = Type.Small.copy(color = Palette.Ok))
        }
    }
    ai.error?.let {
        Text(it, style = Type.Small.copy(color = Palette.Danger), modifier = Modifier.padding(top = 8.dp))
    }
}
