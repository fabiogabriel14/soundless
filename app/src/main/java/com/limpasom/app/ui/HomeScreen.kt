package com.limpasom.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.limpasom.app.ui.icons.Ph
import com.limpasom.app.ui.theme.Palette
import com.limpasom.app.ui.theme.Type
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

@Composable
fun HomeScreen(onPickVideo: () -> Unit, onPickAudio: () -> Unit, loading: Boolean) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("LIMPASOM", style = Type.Overline.copy(color = Palette.Text))
            Spacer(Modifier.weight(1f))
            Text("v1.0 · OFFLINE", style = Type.Overline)
        }
        Spacer(Modifier.height(36.dp))
        Text("Voz limpa,\nsem sair do celular.", style = Type.Display)
        Spacer(Modifier.height(12.dp))
        Text(
            "Remove ruído de fundo, eco de ambiente, vento e chiado de vídeos e áudios. " +
                "A rede neural roda no próprio aparelho: nada é enviado para a internet.",
            style = Type.Body,
        )
        Spacer(Modifier.height(28.dp))
        HeroWave(Modifier.fillMaxWidth().height(92.dp))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("ANTES", style = Type.Overline)
            Spacer(Modifier.weight(1f))
            Text("DEPOIS", style = Type.Overline.copy(color = Palette.Signal))
        }
        Spacer(Modifier.height(28.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SourceTile(Ph.FilmStrip, "Vídeo", "MP4 · MOV · WebM", onPickVideo, Modifier.weight(1f))
            SourceTile(Ph.MusicNotes, "Áudio", "MP3 · WAV · M4A · OGG", onPickAudio, Modifier.weight(1f))
        }
        if (loading) {
            Text("Abrindo arquivo…", style = Type.Small, modifier = Modifier.padding(top = 12.dp))
        }

        Spacer(Modifier.height(30.dp))
        SpecPlate()
    }
}

@Composable
private fun SourceTile(icon: ImageVector, title: String, formats: String, onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(Palette.Raised),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = Palette.Signal, modifier = Modifier.size(22.dp)) }
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Type.Title, modifier = Modifier.weight(1f))
            Icon(Ph.Plus, null, tint = Palette.TextFaint, modifier = Modifier.size(16.dp))
        }
        Text(formats, style = Type.Small)
    }
}

/** Plaqueta de especificações, como a etiqueta traseira de um equipamento. */
@Composable
private fun SpecPlate() {
    val rows = listOf(
        "MOTOR" to "DeepFilterNet 3 · RNNoise",
        "TAXA" to "48 kHz · tempo real",
        "PROCESSAMENTO" to "100% no aparelho",
        "SAÍDA" to "MP4 (vídeo intacto) · M4A",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        rows.forEachIndexed { i, (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(k, style = Type.Overline, modifier = Modifier.width(118.dp))
                Text(v, style = Type.Value.copy(color = Palette.TextDim))
            }
            if (i < rows.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        }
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
            // envelope de fala: sílabas
            val speech = (abs(sin(i * 0.21f)) * abs(sin(i * 0.047f + 0.6f))).let { it * it * 0.9f }
            // ruído: pseudo-aleatório determinístico
            val noise = 0.16f + 0.10f * abs(sin(i * 12.9898f) * 43758.547f % 1f)
            val clean = 1f / (1f + exp(-(t - 0.5f) * 18f)) // transição suave no meio
            val amp = (speech + noise * (1f - clean)).coerceIn(0.03f, 1f)
            val h = amp * size.height
            val color = lerp(Palette.TextFaint, Palette.Signal, clean)
            drawRoundRect(color, Offset(i * (bar + gap), mid - h / 2), Size(bar, h), CornerRadius(bar / 2))
        }
    }
}
