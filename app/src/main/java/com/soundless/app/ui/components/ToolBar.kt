package com.soundless.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import com.soundless.app.ui.icons.Ph
import androidx.compose.ui.unit.dp
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.card
import com.soundless.app.ui.theme.Type

data class ToolItem(val label: String, val icon: ImageVector, val badge: Boolean = false)

/**
 * Faixa de ferramentas (ícone + nome), uma ativa por vez, no estilo dos editores de vídeo.
 * Se todas cabem, dividem a largura; se não, a faixa rola e um degradê com seta na borda
 * mostra que há mais ferramentas.
 */
@Composable
fun ToolBar(items: List<ToolItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val state = rememberLazyListState()
    LaunchedEffect(selected) { state.animateScrollToItem((selected - 1).coerceAtLeast(0)) }
    Column(modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val pad = 10.dp
            val gap = 4.dp
            val fitW = (maxWidth - pad * 2 - gap * (items.size - 1)) / items.size
            val fits = fitW >= 58.dp
            val itemW = if (fits) fitW else 64.dp
            LazyRow(
                state = state,
                contentPadding = PaddingValues(horizontal = pad, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
                userScrollEnabled = !fits,
            ) {
                itemsIndexed(items) { i, it ->
                    val on = i == selected
                    Column(
                        Modifier
                            .width(itemW)
                            .then(if (on) Modifier.card(RoundedCornerShape(12.dp)) else Modifier.clip(RoundedCornerShape(12.dp)))
                            .clickable { onSelect(i) }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box {
                            Icon(it.icon, it.label, tint = if (on) Palette.Signal else Palette.TextDim, modifier = Modifier.size(18.dp))
                            if (it.badge) Box(Modifier.align(Alignment.TopEnd).size(6.dp).clip(RoundedCornerShape(3.dp)).background(Palette.Signal))
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            it.label, style = Type.Small.copy(color = if (on) Palette.Text else Palette.TextFaint),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // bordas: indicam que dá para rolar
            if (!fits && state.canScrollForward) {
                Box(
                    Modifier.align(Alignment.CenterEnd).width(36.dp).height(64.dp)
                        .background(Brush.horizontalGradient(listOf(Color.Transparent, Palette.Bg))),
                    contentAlignment = Alignment.CenterEnd,
                ) { Icon(Ph.CaretRight, null, tint = Palette.TextFaint, modifier = Modifier.padding(end = 2.dp).size(14.dp)) }
            }
            if (!fits && state.canScrollBackward) {
                Box(
                    Modifier.align(Alignment.CenterStart).width(28.dp).height(64.dp)
                        .background(Brush.horizontalGradient(listOf(Palette.Bg, Color.Transparent))),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
    }
}
