package com.soundless.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.soundless.app.engine.SpectrogramTap
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type

/** Dois espectrogramas rolando ao vivo: entrada (original) e saída (processada). */
@Composable
fun LiveSpectrogram(input: SpectrogramTap, output: SpectrogramTap, modifier: Modifier = Modifier) {
    Column(modifier) {
        SpectroStrip("ENTRADA", input, ramp = rawRamp, Modifier.fillMaxWidth().height(58.dp))
        Spacer(Modifier.height(6.dp))
        SpectroStrip("SAÍDA", output, ramp = signalRamp, Modifier.fillMaxWidth().height(58.dp))
    }
}

@Composable
private fun SpectroStrip(label: String, tap: SpectrogramTap, ramp: IntArray, modifier: Modifier) {
    val cols = tap.columns
    val bands = tap.bands
    val bitmap = remember(tap) { Bitmap.createBitmap(cols, bands, Bitmap.Config.ARGB_8888) }
    val pixels = remember(tap) { IntArray(cols * bands) }
    val snap = remember(tap) { Array(cols) { FloatArray(bands) } }
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(tap) {
        var seen = -1L
        while (true) {
            withFrameNanos { }
            if (tap.version == seen) continue
            seen = tap.version
            tap.snapshot(snap)
            for (x in 0 until cols) {
                val col = snap[x]
                for (b in 0 until bands) {
                    val v = col[b]
                    pixels[(bands - 1 - b) * cols + x] = ramp[(v * 255).toInt().coerceIn(0, 255)]
                }
            }
            bitmap.setPixels(pixels, 0, cols, 0, 0, cols, bands)
            tick++
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Type.Value.copy(fontSize = 10.5.sp, color = Palette.TextFaint), modifier = Modifier.width(56.dp).padding(end = 6.dp))
        Canvas(Modifier.weight(1f).height(58.dp).clip(RoundedCornerShape(6.dp))) {
            if (tick < 0) return@Canvas // lê o estado para redesenhar a cada coluna nova
            drawImage(
                bitmap.asImageBitmap(),
                srcOffset = IntOffset.Zero, srcSize = IntSize(cols, bands),
                dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                filterQuality = FilterQuality.Low,
            )
        }
    }
}

private fun ramp(from: Int, to: Int): IntArray = IntArray(256) { i ->
    val t = i / 255f
    // curva gamma: deixa o ruído baixo visível sem estourar a voz
    val g = t * t * (3 - 2 * t)
    fun ch(s: Int) = ((from shr s and 0xFF) * (1 - g) + (to shr s and 0xFF) * g).toInt()
    (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

private val rawRamp = ramp(0x0D0E10, 0xBFD3E6)
private val signalRamp = ramp(0x0D0E10, 0xF6CB74)
