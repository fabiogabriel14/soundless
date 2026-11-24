package com.soundless.app.export

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.RenderRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface JobStatus {
    data object Queued : JobStatus
    data class Running(val phase: Phase) : JobStatus
    data class Done(val outcome: ExportOutcome) : JobStatus
    data class Failed(val message: String) : JobStatus
    data object Cancelled : JobStatus

    val finished get() = this is Done || this is Failed || this is Cancelled
}

data class ExportJob(
    val id: String = UUID.randomUUID().toString(),
    val request: RenderRequest,
    val status: JobStatus = JobStatus.Queued,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val title get() = request.media.name
}

/**
 * Fila de exportação: processa um trabalho por vez, em segundo plano, dentro de
 * um serviço em primeiro plano (com notificação), então dá para sair do app.
 */
@UnstableApi
class ExportQueue(private val context: Context, fonts: com.soundless.app.subtitles.FontRegistry) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val runner = ExportRunner(context, fonts)
    private val _jobs = MutableStateFlow<List<ExportJob>>(emptyList())
    val jobs: StateFlow<List<ExportJob>> = _jobs.asStateFlow()
    private var worker: Job? = null
    private var current: Pair<String, Job>? = null

    val active get() = _jobs.value.count { !it.status.finished }

    fun enqueue(requests: List<RenderRequest>): List<String> {
        val new = requests.map { ExportJob(request = it) }
        _jobs.update { it + new }
        ensureWorker()
        return new.map { it.id }
    }

    fun cancel(id: String) {
        val cur = current
        if (cur != null && cur.first == id) cur.second.cancel()
        else set(id, JobStatus.Cancelled)
    }

    fun cancelAll() {
        _jobs.value.filter { it.status == JobStatus.Queued }.forEach { set(it.id, JobStatus.Cancelled) }
        current?.second?.cancel()
    }

    fun clearFinished() = _jobs.update { list -> list.filterNot { it.status.finished } }

    fun retry(id: String) {
        _jobs.update { list -> list.map { if (it.id == id) it.copy(status = JobStatus.Queued) else it } }
        ensureWorker()
    }

    private fun set(id: String, s: JobStatus) =
        _jobs.update { list -> list.map { if (it.id == id) it.copy(status = s) else it } }

    private fun ensureWorker() {
        if (worker?.isActive == true) return
        ContextCompat.startForegroundService(context, Intent(context, ExportService::class.java))
        worker = scope.launch {
            while (true) {
                val next = _jobs.value.firstOrNull { it.status == JobStatus.Queued } ?: break
                val job = launch {
                    set(next.id, JobStatus.Running(Phase("Preparando", 0f)))
                    try {
                        val outcome = runner.run(next.request) { p -> set(next.id, JobStatus.Running(p)) }
                        set(next.id, JobStatus.Done(outcome))
                    } catch (e: CancellationException) {
                        set(next.id, JobStatus.Cancelled)
                    } catch (e: Throwable) {
                        val r = next.request
                        com.soundless.app.data.ErrorLog.record(
                            "Exportação", e,
                            "Arquivo: ${r.media.name} · formato ${r.options.format} · ${r.media.width}x${r.media.height} rot ${r.media.rotation}" +
                                " · cortes ${(r.keep?.size ?: 1) - 1} · legendas queimadas ${r.burnSubtitles}" +
                                " · efeitos ${r.edit.transition}/${r.edit.frame} · música ${r.music != null}",
                        )
                        set(next.id, JobStatus.Failed(e.message ?: e.javaClass.simpleName))
                    }
                }
                current = next.id to job
                job.join()
                current = null
            }
        }
    }
}
