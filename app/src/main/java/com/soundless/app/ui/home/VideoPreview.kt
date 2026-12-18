package com.soundless.app.ui.home

import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.PrimaryButton
import com.soundless.app.ui.editor.fmtTime
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.Type
import kotlinx.coroutines.delay

/**
 * Ver o vídeo antes de abrir no editor: toca em tela cheia, com barra para avançar.
 * "Editar este vídeo" abre; voltar fecha sem abrir nada.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPreview(uri: Uri, name: String, onClose: () -> Unit, onUse: () -> Unit) {
    val ctx = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(uri)); repeatMode = Player.REPEAT_MODE_ONE; prepare(); playWhenReady = true
        }
    }
    var aspect by remember { mutableFloatStateOf(9f / 16f) }
    var playing by remember { mutableStateOf(true) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(v: VideoSize) { if (v.width > 0 && v.height > 0) aspect = v.width * v.pixelWidthHeightRatio / v.height }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    LaunchedEffect(player) { while (true) { pos = player.currentPosition; dur = player.duration.coerceAtLeast(0); delay(100) } }
    androidx.activity.compose.BackHandler(onBack = onClose)

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ph.X, "Fechar", onClose)
            Text(name, style = Type.Label, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 6.dp))
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clickable { if (player.isPlaying) player.pause() else player.play() }, contentAlignment = Alignment.Center) {
            val a = aspect.coerceIn(0.3f, 3f)
            val w = min(maxWidth, maxHeight * a)
            AndroidView(
                factory = { c -> TextureView(c).also { player.setVideoTextureView(it) } },
                onRelease = { runCatching { player.clearVideoTextureView(it) } },
                modifier = Modifier.size(w, w / a).clip(RoundedCornerShape(16.dp)),
            )
            if (!playing) Box(Modifier.size(64.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                Icon(Ph.PlayFill, "Tocar", tint = Color.White, modifier = Modifier.size(28.dp))
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Slider(
                value = if (dur > 0) pos.toFloat() / dur else 0f,
                onValueChange = { player.seekTo((it * dur).toLong()) },
                colors = SliderDefaults.colors(thumbColor = Palette.Signal, activeTrackColor = Palette.Signal, inactiveTrackColor = Palette.Line),
            )
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(fmtTime(pos), style = Type.Small)
                Text(fmtTime(dur), style = Type.Small)
            }
            PrimaryButton(Ph.Scissors, "Editar este vídeo", Modifier.fillMaxWidth().padding(top = 10.dp).height(52.dp)) { player.pause(); onUse() }
        }
    }
}
