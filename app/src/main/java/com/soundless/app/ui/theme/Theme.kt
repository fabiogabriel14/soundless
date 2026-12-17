package com.soundless.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.soundless.app.R

/**
 * Grafite com cartões escuros bem separados e dois tons claros de destaque: amarelo-claro
 * (ação principal e item escolhido) e lilás (navegação). O degradê entre os dois marca só a
 * ação mais importante da tela.
 */
object Palette {
    val Bg = Color(0xFF111112)
    /** Cartão de seção (quase sólido, separa bem do fundo). */
    val Panel = Color(0xE81C1C1E)
    /** Elemento elevado (botão secundário, pílula, aba). */
    val Raised = Color(0xFF2A2A2D)
    /** Sólidos: diálogos, folhas e menus que ficam por cima de conteúdo. */
    val PanelSolid = Color(0xFF1C1C1E)
    val RaisedSolid = Color(0xFF26262A)
    val Line = Color(0xFF2C2C30)
    val LineStrong = Color(0xFF3A3A40)
    val EdgeTop = Color(0x14FFFFFF)
    val EdgeBottom = Color(0x0AFFFFFF)
    val Text = Color(0xFFF2F2EE)
    val TextDim = Color(0xFFA6A6AE)
    val TextFaint = Color(0xFF7A7A83)
    /** Amarelo-claro: ação principal e item escolhido. */
    val Signal = Color(0xFFE9E7B4)
    /** Texto sobre o amarelo-claro e o lilás. */
    val OnSignal = Color(0xFF23230F)
    /** Lilás: navegação (aba escolhida). */
    val Lilac = Color(0xFFC9CBE8)
    val OnLilac = Color(0xFF22243A)
    /** Fundo do item escolhido: amarelo-claro translúcido. */
    val SignalDeep = Color(0x26E9E7B4)
    /** Degradê da ação principal (amarelo-claro para lilás). */
    val Hero get() = Brush.linearGradient(listOf(Color(0xFFEDEBB6), Color(0xFFDADBD2), Color(0xFFC9CBE8)))
    val Raw = Color(0xFF7D93A6)         // sinal original
    val RawDeep = Color(0xFF1D252D)
    val Danger = Color(0xFFE5644E)
    val Ok = Color(0xFF8DBF7F)
}

/** Escala única de cantos e espaços (no lugar de 8 valores soltos). */
object Shapes {
    val S = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
    val M = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)
    val L = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)
    val XL = androidx.compose.foundation.shape.RoundedCornerShape(28.dp)
}

/**
 * Cartão bem definido: vidro translúcido + borda de 1 dp com luz em cima.
 * Escolhido: âmbar translúcido com borda âmbar. Barato (sem sombra nem desfoque em tempo real).
 */
fun Modifier.card(shape: Shape = Shapes.M, selected: Boolean = false): Modifier = this
    .clip(shape)
    .background(if (selected) Palette.SignalDeep else Palette.Panel)
    .then(
        if (selected) Modifier.border(1.5.dp, Palette.Signal.copy(alpha = 0.9f), shape)
        else Modifier.border(1.dp, Palette.EdgeTop, shape),
    )

/** Vidro de painel grande (folha de ferramentas, barras sobre o vídeo). */
fun Modifier.glass(shape: Shape, tint: Color = Color(0xB3121316)): Modifier = this
    .clip(shape)
    .background(tint)
    .border(1.dp, Brush.verticalGradient(listOf(Palette.EdgeTop, Color.Transparent)), shape)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun inter(w: Int) = Font(R.font.inter, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

/** Inter variável (texto). */
val PlexSans = FontFamily(inter(400), inter(500), inter(600), inter(700))

val PlexMono = FontFamily(
    Font(R.font.plex_mono_regular, FontWeight.Normal),
    Font(R.font.plex_mono_medium, FontWeight.Medium),
)

object Type {
    val Display = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.025).em, color = Palette.Text)
    val Title = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.01).em, color = Palette.Text)
    val Body = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp, color = Palette.TextDim)
    val Label = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 16.sp, color = Palette.Text)
    /** Título de seção: frase normal, discreta (sem caixa-alta mono). */
    val Overline = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp, color = Palette.Text)
    val Value = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Medium, fontSize = 12.5.sp, color = Palette.Text)
    val Small = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp, color = Palette.TextFaint)
}

@Composable
fun SoundlessTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Signal,
            onPrimary = Palette.OnSignal,
            background = Palette.Bg,
            surface = Palette.PanelSolid,
            onSurface = Palette.Text,
            surfaceVariant = Palette.RaisedSolid,
            outline = Palette.Line,
        ),
        content = content,
    )
}
