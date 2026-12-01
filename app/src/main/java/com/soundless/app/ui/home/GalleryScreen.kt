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
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.navigationBarsPadding
import com.soundless.app.ui.theme.glass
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
    /** Vídeos escolhidos, na ordem em que foram tocados. */
    onPick: (List<Uri>) -> Unit,
    onOtherFiles: () -> Unit,
    /** Acesso só a alguns vídeos (Android 14): pedir para escolher mais. */
    partial: Boolean,
    onAskMore: () -> Unit,
    reloadKey: Int,
    /** Adicionando clipes a um vídeo aberto (em vez de abrir um novo). */
    adding: Boolean = false,
) {
    val ctx = LocalContext.current
    var chosen by remember(reloadKey) { mutableStateOf(listOf<Uri>()) }
    val videos by produceState<List<LocalVideo>?>(null, reloadKey) { value = withContext(Dispatchers.IO) { LocalGallery.videos(ctx) } }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Box(Modifier.fillMaxSize().background(Palette.Bg)) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ph.ArrowLeft, "Voltar", onBack)
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(if (adding) "Adicionar clipes" else "Escolha seus vídeos", style = Type.Title)
                Text(
                    when {
                        chosen.isNotEmpty() -> "Na ordem em que você tocar"
                        else -> videos?.let { "Toque em um ou mais · ${it.size} no celular" } ?: "Carregando…"
                    },
                    style = Type.Small,
                )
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
                items(list, key = { it.uri.toString() }) { v ->
                    val n = chosen.indexOf(v.uri)
                    Tile(v, if (n >= 0) n + 1 else null) { chosen = if (n >= 0) chosen - v.uri else chosen + v.uri }
                }
                item(span = { GridItemSpan(3) }) { Spacer(Modifier.height(96.dp)) }
            }
        }
    }
    // escolha feita: botão de seguir, com quantos e quanto tempo
    androidx.compose.animation.AnimatedVisibility(
        chosen.isNotEmpty(),
        enter = androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        val total = chosen.sumOf { u -> videos?.firstOrNull { it.uri == u }?.durationMs ?: 0L }
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)
                .glass(RoundedCornerShape(20.dp)).padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (chosen.size == 1) "1 vídeo" else "${chosen.size} vídeos", style = Type.Label)
                Text(fmtTime(total), style = Type.Small)
            }
            com.soundless.app.ui.components.PrimaryButton(
                if (adding) Ph.Plus else Ph.ArrowLineRight,
                when {
                    adding -> "Adicionar"
                    chosen.size == 1 -> "Abrir"
                    else -> "Juntar e editar"
                },
                Modifier,
            ) { onPick(chosen) }
        }
    }
    }
}

@Composable
private fun Tile(v: LocalVideo, number: Int?, onClick: () -> Unit) {
    val ctx = LocalContext.current
    var bmp by remember(v.uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(v.uri) { bmp = withContext(Dispatchers.IO) { LocalGallery.thumb(ctx, v.uri) } }
    Box(Modifier.aspectRatio(1f).background(Palette.PanelSolid).clickable(onClick = onClick)) {
        bmp?.let { Image(it.asImageBitmap(), v.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        if (number != null) Box(Modifier.fillMaxSize().border(3.dp, Palette.Signal).background(Palette.Signal.copy(alpha = 0.18f)))
        Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(if (number != null) Palette.Signal else androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f))
                .border(1.5.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = if (number != null) 0f else 0.85f), androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (number != null) Text("$number", style = Type.Label.copy(color = Palette.Bg)) }
        Text(
            fmtTime(v.durationMs), style = Type.Small.copy(color = androidx.compose.ui.graphics.Color.White),
            modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(RoundedCornerShape(5.dp))
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f)).padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}
