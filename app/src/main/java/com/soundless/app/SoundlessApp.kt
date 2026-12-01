package com.soundless.app

import android.app.Application
import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.soundless.app.data.AppPrefs
import com.soundless.app.data.PresetStore
import com.soundless.app.data.ProjectStore
import com.soundless.app.export.ExportQueue
import com.soundless.app.subtitles.FontRegistry
import com.soundless.app.subtitles.ModelManager
import com.soundless.app.subtitles.SubtitleStore

/** Injeção de dependências manual: uma instância de cada serviço por processo. */
@UnstableApi
class AppContainer(context: Context) {
    val prefs = AppPrefs(context)
    val presets = PresetStore(context)
    val projects = ProjectStore(context)
    val montages = com.soundless.app.data.MontageStore(context)
    val fonts = FontRegistry(context)
    val subtitles = SubtitleStore(context)
    val models = ModelManager(context)
    /** Downloads de modelos que continuam com o app minimizado/fechado. */
    val downloads = com.soundless.app.data.ModelDownloads(context)
    val exportQueue = ExportQueue(context, fonts)
    /** Recorte da pessoa (texto atrás de você), compartilhado entre prévia e editor. */
    val personMasks = com.soundless.app.media.PersonMaskService(context)
}

@UnstableApi
class SoundlessApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        com.soundless.app.data.ErrorLog.init(this)
        container = AppContainer(this)
        Thread({ runCatching { com.soundless.app.data.Housekeeping.run(this) } }, "limpeza").apply { priority = Thread.MIN_PRIORITY }.start()
    }
}
