package com.soundless.app.ui.recorder

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.CleanSettings
import com.soundless.app.recorder.Recorder
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.SegmentMeter
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.editor.fmtTime
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.sqrt

/**
 * Gravador: grava o sinal bruto (para poder ajustar depois) e, com fone, deixa ouvir
 * a voz já limpa ao vivo. Ao parar, abre direto no editor.
 */
@UnstableApi
@Composable
fun RecorderScreen(recorder: Recorder, settings: CleanSettings, onBack: () -> Unit, onFinished: (File) -> Unit) {
    val ui by recorder.ui.collectAsState()
    val scope = rememberCoroutineScope()
    BackHandler {
        if (ui.recording) recorder.discard()
        onBack()
    }
    val blink = rememberInfiniteTransition(label = "rec")
    val a by blink.animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ph.X, "Fechar", { if (ui.recording) recorder.discard(); onBack() })
            Spacer(Modifier.weight(1f))
            Overline(if (ui.recording) (if (ui.paused) "Pausado" else "Gravando") else "Gravador", color = if (ui.recording && !ui.paused) Palette.Danger else Palette.TextFaint)
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.size(44.dp))
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (ui.recording && !ui.paused) Box(Modifier.size(10.dp).alpha(a).clip(CircleShape).background(Palette.Danger))
            Text(
                fmtTime(ui.elapsedMs, tenths = true),
                style = Type.Display.copy(fontFamily = Type.Value.fontFamily, fontSize = Type.Display.fontSize * 1.4f),
                modifier = Modifier.padding(start = 10.dp),
            )
        }
        Spacer(Modifier.height(28.dp))
        LiveWave(ui.peaks, Modifier.fillMaxWidth().height(110.dp))
        Spacer(Modifier.height(18.dp))
        SegmentMeter(((ui.levelDb + 60f) / 60f).coerceIn(0f, 1f), if (ui.levelDb > -3f) Palette.Danger else Palette.Signal, Modifier.fillMaxWidth())
        Text(
            if (ui.levelDb > -3f) "Muito alto: afaste o microfone" else "Mire entre −18 e −6 dB nas falas",
            style = Type.Small, modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(Modifier.weight(1f))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel).border(1.dp, Palette.Line, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp),
        ) {
            Toggle("Ouvir a voz limpa no fone", ui.monitoring, recorder::setMonitoring, hint = "Use fone com fio para não realimentar o microfone.")
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconBtn(
                if (ui.paused) Ph.PlayFill else Ph.PauseFill, if (ui.paused) "Continuar" else "Pausar",
                { recorder.setPaused(!ui.paused) }, enabled = ui.recording, outlined = true, size = 56.dp,
            )
            Box(
                Modifier
                    .size(84.dp)
                    .clip(CircleShape)
                    .border(3.dp, Palette.Text, CircleShape)
                    .padding(8.dp)
                    .clip(if (ui.recording) RoundedCornerShape(12.dp) else CircleShape)
                    .background(Palette.Danger)
                    .clickable {
                        if (!ui.recording) recorder.start(settings)
                        else scope.launch { recorder.stop()?.let(onFinished) }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (ui.recording) Ph.StopFill else Ph.RecordFill, if (ui.recording) "Parar" else "Gravar", tint = Palette.Text, modifier = Modifier.size(26.dp))
            }
            Spacer(Modifier.size(56.dp))
        }
    }
}

@Composable
private fun LiveWave(peaks: FloatArray, modifier: Modifier) {
    Canvas(modifier) {
        val n = 100
        val bar = size.width / n * 0.6f
        val step = size.width / n
        val mid = size.height / 2
        for (i in 0 until n) {
            val idx = peaks.size - n + i
            val v = if (idx >= 0) sqrt(peaks[idx]) else 0f
            val h = (0.03f + 0.97f * v) * size.height
            drawRoundRect(
                if (idx >= peaks.size - 3) Palette.Danger else Palette.Signal.copy(alpha = 0.4f + 0.6f * i / n),
                Offset(i * step, mid - h / 2), Size(bar, h), CornerRadius(bar / 2),
            )
        }
    }
}
