package com.soundless.app

import android.app.Application
import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.soundless.app.data.AppPrefs
import com.soundless.app.data.PresetStore
import com.soundless.app.data.ProjectStore
import com.soundless.app.export.ExportQueue

/** Injeção de dependências manual: uma instância de cada serviço por processo. */
@UnstableApi
class AppContainer(context: Context) {
    val prefs = AppPrefs(context)
    val presets = PresetStore(context)
    val projects = ProjectStore(context)
    val exportQueue = ExportQueue(context)
}

@UnstableApi
class SoundlessApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
