package com.limpasom.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.limpasom.app.media.ExportState
import com.limpasom.app.ui.EditorScreen
import com.limpasom.app.ui.ExportSheet
import com.limpasom.app.ui.HomeScreen
import com.limpasom.app.ui.icons.Ph
import com.limpasom.app.ui.theme.LimpaSomTheme
import com.limpasom.app.ui.theme.Palette
import com.limpasom.app.ui.theme.Type
import kotlinx.coroutines.delay

@UnstableApi
class MainActivity : ComponentActivity() {
    private val vm: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        if (savedInstanceState == null) handleShare(intent)

        setContent {
            LimpaSomTheme {
                val screen by vm.screen.collectAsState()
                val exportState by vm.export.collectAsState()
                val error by vm.error.collectAsState()
                var showExport by remember { mutableStateOf(false) }

                val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    uri?.let(vm::open)
                }
                val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    uri?.let {
                        runCatching { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        vm.open(it)
                    }
                }

                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Palette.Bg)
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                ) {
                    Crossfade(targetState = screen, label = "screen") { sc ->
                        when (sc) {
                            is Screen.Editor -> EditorScreen(vm, sc.media, onExport = { showExport = true })
                            else -> HomeScreen(
                                onPickVideo = {
                                    pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                                },
                                onPickAudio = { pickAudio.launch(arrayOf("audio/*")) },
                                loading = sc is Screen.Loading,
                            )
                        }
                    }

                    // Aviso de erro discreto
                    AnimatedVisibility(
                        visible = error != null,
                        enter = slideInVertically { it } + fadeIn(),
                        exit = slideOutVertically { it } + fadeOut(),
                        modifier = Modifier.align(Alignment.BottomCenter),
                    ) {
                        LaunchedEffect(error) { delay(4000); vm.clearError() }
                        Row(
                            Modifier
                                .padding(16.dp)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Palette.Raised)
                                .border(1.dp, Palette.Danger.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                .clickable { vm.clearError() }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Ph.WarningCircleFill, null, tint = Palette.Danger, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(error.orEmpty(), style = Type.Body.copy(color = Palette.Text))
                        }
                    }
                }

                val current = screen
                if (showExport && current is Screen.Editor) {
                    ExportSheet(
                        media = current.media,
                        state = exportState,
                        onStart = vm::startExport,
                        onCancel = vm::cancelExport,
                        onDismiss = {
                            showExport = false
                            if (exportState !is ExportState.Running) vm.dismissExport()
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onStop() {
        super.onStop()
        vm.player.pause()
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        uri?.let(vm::open)
    }
}
