package com.soundless.app.ui.home

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.editor.fmtTime
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.card
import com.soundless.app.ui.theme.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Um vídeo guardado no aparelho. */
data class LocalVideo(val uri: Uri, val name: String, val durationMs: Long, val dateAdded: Long)

/**
 * Galeria do próprio app: mostra só vídeos que ESTÃO no celular (a lista do sistema de
 * arquivos de mídia). Vídeos só na nuvem (Google Fotos não baixado) não aparecem, então
 * nunca se escolhe algo que ainda precisaria ser baixado.
 */
object LocalGallery {
    fun videos(context: Context): List<LocalVideo> {
        val out = mutableListOf<LocalVideo>()
        val proj = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.SIZE,
        )
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj,
            "${MediaStore.Video.Media.IS_PENDING} = 0 AND ${MediaStore.Video.Media.SIZE} > 0", null,
            "${MediaStore.Video.Media.DATE_ADDED} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out += LocalVideo(
                    ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id),
                    c.getString(1) ?: "vídeo", c.getLong(2), c.getLong(3),
                )
            }
        }
        return out
    }

    private val thumbs = LruCache<Uri, Bitmap>(120)

    fun thumb(context: Context, uri: Uri): Bitmap? {
        thumbs.get(uri)?.let { return it }
        return runCatching { context.contentResolver.loadThumbnail(uri, Size(320, 320), null) }.getOrNull()?.also { thumbs.put(uri, it) }
    }
}

@Composable
fun GalleryScreen(
    onBack: () -> Unit,
    onPick: (Uri) -> Unit,
    onOtherFiles: () -> Unit,
    /** Acesso só a alguns vídeos (Android 14): pedir para escolher mais. */
    partial: Boolean,
    onAskMore: () -> Unit,
    reloadKey: Int,
) {
    val ctx = LocalContext.current
    var preview by remember { mutableStateOf<LocalVideo?>(null) }
    preview?.let { v -> VideoPreview(v.uri, v.name, onClose = { preview = null }, onUse = { preview = null; onPick(v.uri) }); return }
    val videos by produceState<List<LocalVideo>?>(null, reloadKey) { value = withContext(Dispatchers.IO) { LocalGallery.videos(ctx) } }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(Palette.Bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ph.ArrowLeft, "Voltar", onBack)
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text("Escolha um vídeo", style = Type.Title)
                Text(videos?.let { "${it.size} vídeos no celular" } ?: "Carregando…", style = Type.Small)
            }
            Text(
                "Outros arquivos", style = Type.Label.copy(color = Palette.Signal),
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onOtherFiles).padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        if (partial) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).card(RoundedCornerShape(10.dp)).clickable(onClick = onAskMore).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Ph.Info, null, tint = Palette.Signal, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(8.dp))
                Text("Você liberou só alguns vídeos. Toque para escolher mais.", style = Type.Small, modifier = Modifier.weight(1f))
            }
        }
        val list = videos
        when {
            list == null -> Unit
            list.isEmpty() -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("Nenhum vídeo salvo no celular", style = Type.Title)
                Text("Vídeos que estão só na nuvem precisam ser baixados antes.", style = Type.Small, modifier = Modifier.padding(top = 6.dp))
            }
            else -> LazyVerticalGrid(
                GridCells.Fixed(3),
                contentPadding = PaddingValues(start = 2.dp, end = 2.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                item(span = { GridItemSpan(3) }) { Spacer(Modifier.height(4.dp)) }
                items(list, key = { it.uri.toString() }) { v -> Tile(v, onPreview = { preview = v }) { onPick(v.uri) } }
            }
        }
    }
}

@Composable
@kotlin.OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Tile(v: LocalVideo, onPreview: () -> Unit, onClick: () -> Unit) {
    val ctx = LocalContext.current
    var bmp by remember(v.uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(v.uri) { bmp = withContext(Dispatchers.IO) { LocalGallery.thumb(ctx, v.uri) } }
    // tocar abre; segurar (ou o olho no canto) mostra o vídeo antes
    Box(Modifier.aspectRatio(1f).background(Palette.PanelSolid).combinedClickable(onLongClick = onPreview, onClick = onClick)) {
        bmp?.let { Image(it.asImageBitmap(), v.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Box(
            Modifier.align(Alignment.TopEnd).padding(4.dp).size(30.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f)).clickable(onClick = onPreview),
            contentAlignment = Alignment.Center,
        ) { Icon(Ph.Eye, "Ver antes", tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(16.dp)) }
        Text(
            fmtTime(v.durationMs), style = Type.Small.copy(color = androidx.compose.ui.graphics.Color.White),
            modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(RoundedCornerShape(5.dp))
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f)).padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}
