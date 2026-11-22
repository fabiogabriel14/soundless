package com.soundless.app.export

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
import androidx.media3.common.util.UnstableApi
import com.soundless.app.MainActivity
import com.soundless.app.R
import com.soundless.app.SoundlessApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Mantém a fila rodando com o app em segundo plano e mostra o progresso na notificação. */
@UnstableApi
class ExportService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannels(this)
        if (!started) {
            started = true
            ServiceCompat.startForeground(
                this, NOTIF_PROGRESS, progress("Preparando exportação", null, 0f),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            val queue = (application as SoundlessApp).container.exportQueue
            scope.launch {
                var seenDone = emptySet<String>()
                queue.jobs.collectLatest { jobs ->
                    val running = jobs.firstOrNull { it.status is JobStatus.Running }
                    val pending = jobs.count { it.status == JobStatus.Queued }
                    // avisa cada trabalho concluído uma única vez
                    jobs.filter { it.status is JobStatus.Done && it.id !in seenDone }.forEach { notifyDone(it) }
                    seenDone = jobs.filter { it.status.finished }.map { it.id }.toSet()
                    if (running != null) {
                        val st = running.status as JobStatus.Running
                        val sub = if (pending > 0) "${st.phase.label} · +$pending na fila" else st.phase.label
                        nm().notify(NOTIF_PROGRESS, progress(running.title, sub, st.phase.progress))
                    } else if (pending == 0) {
                        ServiceCompat.stopForeground(this@ExportService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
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

    private fun nm() = getSystemService(NotificationManager::class.java)

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).setAction(ACTION_OPEN_QUEUE).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun progress(title: String, text: String?, p: Float): Notification =
        NotificationCompat.Builder(this, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text ?: "Exportando")
            .setProgress(1000, (p * 1000).toInt(), p <= 0f)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    private fun notifyDone(job: ExportJob) {
        val done = job.status as JobStatus.Done
        val n = NotificationCompat.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Pronto: ${job.title}")
            .setContentText(done.outcome.summary.ifBlank { "Salvo em ${done.outcome.outputs.firstOrNull()?.folder.orEmpty()}" })
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        nm().notify(job.id.hashCode(), n)
    }

    companion object {
        const val CH_PROGRESS = "export_progress"
        const val CH_DONE = "export_done"
        const val NOTIF_PROGRESS = 1001
        const val ACTION_OPEN_QUEUE = "com.soundless.app.OPEN_QUEUE"

        fun ensureChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CH_PROGRESS, "Progresso da exportação", NotificationManager.IMPORTANCE_LOW),
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_DONE, "Exportações concluídas", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }
}
