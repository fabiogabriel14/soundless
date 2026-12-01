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

enum class Route { Home, Editor, Queue, Recorder, Settings, Gallery }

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
        var onboarded by remember { mutableStateOf(container.prefs.onboarded) }
        var showExport by remember { mutableStateOf(false) }
        var toast by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(wantQueue) { if (wantQueue) { route = Route.Queue; openQueueRequest.value = false } }

        fun open(uri: Uri) = vm.open(uri, onOpened = { route = Route.Editor }, onError = { toast = it })

        LaunchedEffect(shared) {
            if (shared.size > 1) vm.openMontage(shared, onOpened = { route = Route.Editor }, onError = { toast = it })
            else shared.firstOrNull()?.let { open(it) }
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

        // galeria do app: acesso aos vídeos do aparelho (total ou só os escolhidos, no Android 14+)
        var galleryKey by remember { mutableStateOf(0) }
        /** A galeria foi aberta pelo editor para acrescentar clipes. */
        var addingClips by remember { mutableStateOf(false) }
        fun videoAccess(): Int = when {
            Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED -> 2
            Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(this, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED") == PackageManager.PERMISSION_GRANTED -> 1
            Build.VERSION.SDK_INT < 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED -> 2
            else -> 0
        }
        // arquivos fora da galeria: seletor do sistema só com o que está no aparelho
        val pickLocalVideo = rememberLauncherForActivityResult(object : ActivityResultContracts.OpenDocument() {
            override fun createIntent(context: android.content.Context, input: Array<String>) =
                super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }) { uri ->
            if (addingClips) { addingClips = false; route = Route.Editor; uri?.let { persist(it); vm.addClips(listOf(it)) }; return@rememberLauncherForActivityResult }
            uri?.let { if (persist(it)) open(it) else vm.importAndOpen(it, onOpened = { route = Route.Editor }, onError = { e -> toast = e }) }
        }
        val videoPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (videoAccess() > 0) { galleryKey++; route = Route.Gallery } else pickLocalVideo.launch(arrayOf("video/*"))
        }
        fun openGallery() {
            if (videoAccess() == 2) { galleryKey++; route = Route.Gallery; return }
            videoPermission.launch(
                when {
                    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
                    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                },
            )
        }
        val pickAudio = rememberLauncherForActivityResult(object : ActivityResultContracts.OpenDocument() {
            override fun createIntent(context: android.content.Context, input: Array<String>) =
                super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }) { uri ->
            uri?.let {
                if (persist(it)) open(it) else vm.importAndOpen(it, onOpened = { route = Route.Editor }, onError = { e -> toast = e })
            }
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

        Box(Modifier.fillMaxSize().background(Palette.Bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
            if (!onboarded && ui.media == null) {
                com.soundless.app.ui.home.Onboarding { container.prefs.onboarded = true; onboarded = true }
                return@Box
            }
            AnimatedContent(targetState = route, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "route") { r ->
                when (r) {
                    Route.Home -> HomeScreen(
                        recent = recent,
                        activeJobs = jobs.count { !it.status.finished },
                        loading = ui.loading,
                        loadingLabel = ui.loadingLabel,
                        actions = HomeActions(
                            pickVideo = { addingClips = false; openGallery() },
                            pickAudio = { pickAudio.launch(arrayOf("audio/*")) },
                            record = {
                                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) route = Route.Recorder
                                else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            openProject = { open(it.uri) },
                            removeProject = { container.projects.remove(it.uri); com.soundless.app.data.Imports.forget(this@MainActivity, it.uri) },
                            renameProject = { p, n -> container.projects.rename(p.uri, n) },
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
                            onAddClips = { addingClips = true; openGallery() },
                        )
                    }
                    Route.Queue -> QueueScreen(jobs, container.exportQueue) { route = if (ui.media != null) Route.Editor else Route.Home }
                    Route.Recorder -> RecorderScreen(
                        recorder, vm.ui.value.settings,
                        onBack = { route = Route.Home },
                        onFinished = { f -> open(Uri.fromFile(f)) },
                    )
                    Route.Settings -> SettingsScreen(container, onBack = { route = Route.Home })
                    Route.Gallery -> com.soundless.app.ui.home.GalleryScreen(
                        onBack = { route = if (addingClips && ui.media != null) Route.Editor else Route.Home; addingClips = false },
                        // vídeo da galeria: o acesso vem da permissão (não precisa copiar)
                        onPick = { uris ->
                            if (addingClips && ui.media != null) {
                                addingClips = false
                                route = Route.Editor
                                vm.addClips(uris)
                            } else {
                                route = Route.Home
                                vm.openMontage(uris, onOpened = { route = Route.Editor }, onError = { toast = it })
                            }
                        },
                        adding = addingClips && ui.media != null,
                        onOtherFiles = { pickLocalVideo.launch(arrayOf("video/*")) },
                        partial = videoAccess() == 1,
                        onAskMore = { videoPermission.launch(arrayOf(Manifest.permission.READ_MEDIA_VIDEO, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")) },
                        reloadKey = galleryKey,
                    )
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
                        .clip(RoundedCornerShape(14.dp))
                        .background(Palette.RaisedSolid)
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
    }

    /** Guarda o acesso ao arquivo para reabrir depois. Retorna se ficou guardado de fato. */
    private fun persist(uri: Uri): Boolean {
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        return contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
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
