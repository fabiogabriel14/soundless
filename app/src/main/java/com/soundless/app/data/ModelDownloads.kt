package com.soundless.app.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.soundless.app.MainActivity
import com.soundless.app.R
import com.soundless.app.SoundlessApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Onde os modelos são baixados: primeiro a cópia do Soundless (Releases públicos no GitHub),
 * depois o endereço original. Os nomes dos arquivos na cópia são neutros; os créditos e
 * licenças originais ficam no próprio repositório e em Configurações → Sobre.
 */
object ModelMirror {
    const val BASE = "https://github.com/fabiogabriel14/soundless-models/releases/download/v1/"
    fun url(name: String) = BASE + name
}

/**
 * Downloads de modelos que NÃO dependem da tela: rodam no escopo do app e com um serviço em
 * primeiro plano, então continuam com o app minimizado ou fechado. Pedir o mesmo modelo de
 * novo (ex.: ao voltar para a tela) só acompanha o download que já está rodando.
 */
class ModelDownloads(private val context: Context) {
    data class Item(val label: String, val progress: Float)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Deferred<Unit>>()
    private val _active = MutableStateFlow<Map<String, Item>>(emptyMap())
    val active: StateFlow<Map<String, Item>> = _active.asStateFlow()

    /** Baixa (ou acompanha o download em andamento de) [key]; [onProgress] recebe 0..1. */
    suspend fun run(key: String, label: String, onProgress: (Float) -> Unit, work: suspend ((Float) -> Unit) -> Unit) {
        val d = synchronized(jobs) {
            jobs[key]?.takeIf { it.isActive } ?: scope.async(start = CoroutineStart.LAZY) {
                try {
                    work { p -> _active.update { m -> m + (key to Item(label, p)) } }
                } finally {
                    _active.update { m -> m - key }
                    synchronized(jobs) { if (jobs[key]?.isCompleted != false) jobs.remove(key) }
                }
            }.also {
                jobs[key] = it
                _active.update { m -> m + (key to Item(label, 0f)) }
                startService()
                it.start()
            }
        }
        coroutineScope {
            val relay = launch { active.collectLatest { m -> m[key]?.let { onProgress(it.progress) } } }
            try { d.await() } finally { relay.cancel() }
        }
    }

    private fun startService() {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)) }
    }

    companion object {
        /**
         * Baixa [urls] em ordem até um funcionar (retoma de onde parou). A cópia e a origem são
         * o mesmo arquivo, então a parte já baixada vale para as duas.
         */
        suspend fun fetchFirst(urls: List<String>, dest: File, onProgress: (Float) -> Unit) {
            var last: Throwable? = null
            for (u in urls) {
                try {
                    fetch(URL(u), dest, onProgress)
                    return
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    last = e
                }
            }
            throw last ?: IllegalStateException("Sem endereço para baixar")
        }

        suspend fun fetch(start: URL, dest: File, onProgress: (Float) -> Unit) {
            val part = File(dest.parentFile, dest.name + ".part")
            var url = start
            var conn: HttpURLConnection
            var redirects = 0
            while (true) {
                conn = url.openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 20_000
                conn.readTimeout = 30_000
                if (part.exists()) conn.setRequestProperty("Range", "bytes=${part.length()}-")
                val code = conn.responseCode
                if (code in 300..399 && redirects++ < 8) {
                    url = URL(url, conn.getHeaderField("Location"))
                    conn.disconnect()
                    continue
                }
                break
            }
            try {
                val code = conn.responseCode
                if (code == 416 && part.exists()) { part.renameTo(dest); onProgress(1f); return }
                if (code !in listOf(200, 206)) error("Falha ao baixar (HTTP $code). Verifique a internet.")
                val append = code == 206
                if (!append) part.delete()
                val already = if (append) part.length() else 0L
                val total = already + conn.contentLengthLong.coerceAtLeast(0)
                conn.inputStream.use { input ->
                    FileOutputStream(part, append).use { out ->
                        val buf = ByteArray(1 shl 16)
                        var done = already
                        var lastP = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (done - lastP > 256 * 1024) { lastP = done; if (total > 0) onProgress(done.toFloat() / total) }
                        }
                    }
                }
                if (total > 0 && part.length() < total) error("O download foi interrompido. Tente de novo.")
                if (!part.renameTo(dest)) error("Não consegui salvar o arquivo.")
                onProgress(1f)
            } finally {
                conn.disconnect()
            }
        }
    }
}

/** Mantém os downloads de modelos vivos com o app em segundo plano (notificação com progresso). */
@androidx.media3.common.util.UnstableApi
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads de modelos", NotificationManager.IMPORTANCE_LOW))
        if (!started) {
            started = true
            ServiceCompat.startForeground(this, NOTIF, note("Baixando", 0f), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            val downloads = (application as SoundlessApp).container.downloads
            scope.launch {
                downloads.active.collectLatest { m ->
                    if (m.isEmpty()) {
                        ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        val first = m.values.first()
                        val more = if (m.size > 1) " · +${m.size - 1}" else ""
                        nm.notify(NOTIF, note("Baixando ${first.label}$more", first.progress))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun note(title: String, p: Float): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(if (p > 0f) "${(p * 100).toInt()}% · continua mesmo com o app fechado" else "Continua mesmo com o app fechado")
            .setProgress(1000, (p * 1000).toInt(), p <= 0f)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(
                PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    companion object {
        const val CHANNEL = "model_downloads"
        const val NOTIF = 1101
    }
}
