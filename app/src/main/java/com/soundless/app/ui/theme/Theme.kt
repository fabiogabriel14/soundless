package com.soundless.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.soundless.app.R

/** Paleta de mesa de som: grafite quente, um único acento âmbar para o sinal limpo. */
object Palette {
    val Bg = Color(0xFF0D0E10)
    val Panel = Color(0xFF15171A)
    val Raised = Color(0xFF1C1F23)
    val Line = Color(0xFF272A2F)
    val LineStrong = Color(0xFF34383E)
    val Text = Color(0xFFECEAE4)
    val TextDim = Color(0xFF9A9EA5)
    val TextFaint = Color(0xFF5E636A)
    val Signal = Color(0xFFF2B84B)      // sinal processado
    val SignalDeep = Color(0xFF3A2D14)
    val Raw = Color(0xFF7D93A6)         // sinal original
    val RawDeep = Color(0xFF1D252D)
    val Danger = Color(0xFFE5644E)
    val Ok = Color(0xFF8DBF7F)
}

val PlexSans = FontFamily(
    Font(R.font.plex_sans_regular, FontWeight.Normal),
    Font(R.font.plex_sans_medium, FontWeight.Medium),
    Font(R.font.plex_sans_semibold, FontWeight.SemiBold),
)

val PlexMono = FontFamily(
    Font(R.font.plex_mono_regular, FontWeight.Normal),
    Font(R.font.plex_mono_medium, FontWeight.Medium),
)

object Type {
    val Display = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.02).em, color = Palette.Text)
    val Title = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, color = Palette.Text)
    val Body = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp, color = Palette.TextDim)
    val Label = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 16.sp, color = Palette.Text)
    /** Rótulo de seção em caixa-alta espaçada, estilo painel de equipamento. */
    val Overline = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Medium, fontSize = 10.5.sp, letterSpacing = 0.14.em, color = Palette.TextFaint)
    val Value = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Medium, fontSize = 12.5.sp, color = Palette.Text)
    val Small = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp, color = Palette.TextFaint)
}

@Composable
fun SoundlessTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Signal,
            onPrimary = Palette.Bg,
            background = Palette.Bg,
            surface = Palette.Panel,
            onSurface = Palette.Text,
            surfaceVariant = Palette.Raised,
            outline = Palette.Line,
        ),
        content = content,
    )
}
