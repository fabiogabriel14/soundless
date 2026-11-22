package com.soundless.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import com.soundless.app.export.ExportService
import com.soundless.app.recorder.Recorder
import com.soundless.app.ui.editor.EditorScreen
import com.soundless.app.ui.editor.EditorViewModel
import com.soundless.app.ui.editor.ExportSheet
import com.soundless.app.ui.home.HomeActions
import com.soundless.app.ui.home.HomeScreen
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.queue.Batch
import com.soundless.app.ui.queue.BatchDialog
import com.soundless.app.ui.queue.QueueScreen
import com.soundless.app.ui.recorder.RecorderScreen
import com.soundless.app.ui.settings.SettingsScreen
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.SoundlessTheme
import com.soundless.app.ui.theme.Type
import com.soundless.app.ui.subtitles.SubtitleHost
import com.soundless.app.ui.subtitles.SubtitlesViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

enum class Route { Home, Editor, Queue, Recorder, Settings }

@UnstableApi
class MainActivity : ComponentActivity() {
    private val vm: EditorViewModel by viewModels()
    private val subs: SubtitlesViewModel by viewModels()
    private val container get() = (application as SoundlessApp).container
    private val recorder by lazy { Recorder(applicationContext) }

    /** Arquivos que chegaram por "Compartilhar" de outro app. */
    private val incoming = MutableStateFlow<List<Uri>>(emptyList())
    private val openQueueRequest = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        ExportService.ensureChannels(this)
        if (savedInstanceState == null) handleIntent(intent)

        setContent { SoundlessTheme { App() } }
    }

    @Composable
    private fun App() {
        val ui by vm.ui.collectAsState()
        val jobs by container.exportQueue.jobs.collectAsState()
        val recent by container.projects.recent.collectAsState()
        val error by vm.error.collectAsState()
        val shared by incoming.collectAsState()
        val wantQueue by openQueueRequest.collectAsState()
        val scope = rememberCoroutineScope()

        var route by remember { mutableStateOf(if (ui.media != null) Route.Editor else Route.Home) }
        var showExport by remember { mutableStateOf(false) }
        var batch by remember { mutableStateOf<List<Uri>>(emptyList()) }
        var toast by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(wantQueue) { if (wantQueue) { route = Route.Queue; openQueueRequest.value = false } }

        fun open(uri: Uri) = vm.open(uri, onOpened = { route = Route.Editor }, onError = { toast = it })

        LaunchedEffect(shared) {
            when (shared.size) {
                0 -> Unit
                1 -> open(shared.first())
                else -> batch = shared
            }
            if (shared.isNotEmpty()) incoming.value = emptyList()
        }
        LaunchedEffect(error) { error?.let { toast = it; vm.clearError() } }

        // tela ligada enquanto edita
        DisposableEffect(route) {
            if (route == Route.Editor && container.prefs.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { }
        }

        val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        fun askNotifications() {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) route = Route.Recorder else toast = "Sem acesso ao microfone. Libere nas configurações do Android."
        }

        val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            uri?.let { persist(it); open(it) }
        }
        val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { persist(it); open(it) }
        }
        val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { subs.importFont(it) { f, err -> toast = if (f != null) "Fonte \"${f.name}\" adicionada" else err } }
        }
        val subHost = remember {
            SubtitleHost(
                pickFont = { pickFont.launch(arrayOf("font/ttf", "font/otf", "font/sfnt", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "*/*")) },
                seek = { vm.seekTo(it) },
                pause = { vm.player.pause() },
                generate = {
                    val m = vm.ui.value.media
                    if (m != null) subs.generate(m, vm.ui.value.settings, vm.ui.value.trim)
                },
            )
        }
        val pickBatch = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            uris.forEach(::persist)
            if (uris.isNotEmpty()) batch = uris
        }

        Box(Modifier.fillMaxSize().background(Palette.Bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
            AnimatedContent(targetState = route, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "route") { r ->
                when (r) {
                    Route.Home -> HomeScreen(
                        recent = recent,
                        activeJobs = jobs.count { !it.status.finished },
                        loading = ui.loading,
                        actions = HomeActions(
                            pickVideo = { pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                            pickAudio = { pickAudio.launch(arrayOf("audio/*")) },
                            record = {
                                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) route = Route.Recorder
                                else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            batch = { pickBatch.launch(arrayOf("video/*", "audio/*")) },
                            openProject = { open(it.uri) },
                            removeProject = { container.projects.remove(it.uri) },
                            openQueue = { route = Route.Queue },
                            openSettings = { route = Route.Settings },
                        ),
                    )
                    Route.Editor -> if (ui.media != null) {
                        EditorScreen(
                            vm,
                            onBack = { vm.close(); route = Route.Home },
                            onExport = { askNotifications(); showExport = true },
                            onOpenQueue = { route = Route.Queue },
                            subs = subs,
                            subHost = subHost,
                        )
                    }
                    Route.Queue -> QueueScreen(jobs, container.exportQueue) { route = if (ui.media != null) Route.Editor else Route.Home }
                    Route.Recorder -> RecorderScreen(
                        recorder, vm.ui.value.settings,
                        onBack = { route = Route.Home },
                        onFinished = { f -> open(Uri.fromFile(f)) },
                    )
                    Route.Settings -> SettingsScreen(container, onBack = { route = Route.Home })
                }
            }

            AnimatedVisibility(
                visible = toast != null,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                LaunchedEffect(toast) { delay(4000); toast = null }
                Row(
                    Modifier
                        .padding(16.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Palette.Raised)
                        .border(1.dp, Palette.LineStrong, RoundedCornerShape(12.dp))
                        .clickable { toast = null }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Ph.Info, null, tint = Palette.Signal, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(toast.orEmpty(), style = Type.Body.copy(color = Palette.Text))
                }
            }
        }

        if (showExport && ui.media != null) {
            ExportSheet(vm, container.exportQueue.jobs, onOpenQueue = { showExport = false; route = Route.Queue }, onDismiss = { showExport = false }, subs = subs)
        }
        if (batch.isNotEmpty()) {
            BatchDialog(container, batch.size, onConfirm = { preset, opts ->
                val uris = batch
                batch = emptyList()
                askNotifications()
                scope.launch {
                    val (reqs, failed) = Batch.build(this@MainActivity, uris, preset, opts)
                    if (reqs.isNotEmpty()) container.exportQueue.enqueue(reqs)
                    toast = buildString {
                        append("${reqs.size} arquivo(s) na fila")
                        if (failed > 0) append(" · $failed não puderam ser lidos")
                    }
                    route = Route.Queue
                }
            }, onDismiss = { batch = emptyList() })
        }
    }

    private fun persist(uri: Uri) {
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        vm.player.pause()
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            ExportService.ACTION_OPEN_QUEUE -> openQueueRequest.value = true
            Intent.ACTION_SEND -> {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
                uri?.let { incoming.value = listOf(it) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list: List<Uri>? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                list?.let { incoming.value = it }
            }
            Intent.ACTION_VIEW -> intent.data?.let { incoming.value = listOf(it) }
        }
    }
}
