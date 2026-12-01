package com.soundless.app.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.soundless.app.ui.components.PrimaryButton
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlinx.coroutines.launch

private data class Page(val icons: List<ImageVector>, val title: String, val body: String)

private val pages = listOf(
    Page(
        listOf(Ph.FilmStrip, Ph.MusicNotes, Ph.Microphone),
        "Importe ou grave",
        "Abra um vídeo ou áudio do celular, ou grave na hora. A IA roda no aparelho: nada é enviado para a internet.",
    ),
    Page(
        listOf(Ph.SparkleFill, Ph.Waveform, Ph.Wind),
        "Escolha um modelo e ouça",
        "Toque num modelo e a voz limpa já toca. Em Áudio › Limpeza, alterne Antes e Depois para ouvir a diferença; Mixer de voz, Cortes e Legendas ficam nas abas logo abaixo.",
    ),
    Page(
        listOf(Ph.Subtitles, Ph.Scissors, Ph.Export),
        "Legendas, cortes e exportação",
        "Gere legendas dinâmicas, corte pausas e vícios, coloque música e exporte pronto para Reels, TikTok ou YouTube.",
    ),
)

/** Tutorial curto da primeira vez (3 telas). */
@Composable
fun Onboarding(onDone: () -> Unit) {
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(
                "Pular", style = Type.Label.copy(color = Palette.TextDim),
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onDone).padding(8.dp),
            )
        }
        HorizontalPager(pager, Modifier.weight(1f)) { i ->
            val p = pages[i]
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    p.icons.forEachIndexed { k, ic ->
                        val big = k == 1
                        Box(
                            Modifier.size(if (big) 96.dp else 64.dp).clip(RoundedCornerShape(if (big) 28.dp else 20.dp))
                                .background(if (big) Palette.SignalDeep else Palette.Panel)
                                .border(1.dp, if (big) Palette.Signal.copy(alpha = 0.6f) else Palette.Line, RoundedCornerShape(if (big) 28.dp else 20.dp)),
                            contentAlignment = Alignment.Center,
                        ) { Icon(ic, null, tint = if (big) Palette.Signal else Palette.TextDim, modifier = Modifier.size(if (big) 44.dp else 28.dp)) }
                    }
                }
                Spacer(Modifier.height(40.dp))
                Text("${i + 1} de ${pages.size}", style = Type.Overline.copy(color = Palette.Signal))
                Spacer(Modifier.height(10.dp))
                Text(p.title, style = Type.Display, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(p.body, style = Type.Body, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 8.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.Center) {
            repeat(pages.size) { k ->
                val on = pager.currentPage == k
                val w by animateDpAsState(if (on) 22.dp else 8.dp, label = "dot")
                val c by animateColorAsState(if (on) Palette.Signal else Palette.LineStrong, label = "dotc")
                Box(Modifier.padding(horizontal = 4.dp).size(width = w, height = 8.dp).clip(CircleShape).background(c))
            }
        }
        val last = pager.currentPage == pages.lastIndex
        PrimaryButton(if (last) Ph.Check else Ph.CaretRight, if (last) "Começar" else "Próximo", onClick = {
            if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
        })
    }
}
