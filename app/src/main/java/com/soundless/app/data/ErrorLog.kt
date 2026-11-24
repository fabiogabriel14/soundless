package com.soundless.app.data

import android.content.Context
import android.os.Build
import android.util.Log
import com.soundless.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro de erros salvo no aparelho (só local, nunca enviado). Guarda o que aconteceu,
 * onde, o código do erro e a pilha, para o usuário copiar/compartilhar nas configurações.
 * Também registra quedas do app (antes de fechar).
 */
object ErrorLog {
    private const val MAX_BYTES = 256 * 1024
    private var file: File? = null
    private val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)
    private val _count = MutableStateFlow(0)
    /** Quantos registros existem (atualiza a tela de configurações). */
    val count: StateFlow<Int> = _count.asStateFlow()

    fun init(context: Context) {
        file = File(context.filesDir, "errors.log")
        _count.value = entries().size
        // quedas do app: grava antes de o sistema fechar
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { record("Queda do app (${t.name})", e) }
            previous?.uncaughtException(t, e)
        }
    }

    /** Registra um erro. [where] = o que o usuário estava fazendo. */
    @Synchronized
    fun record(where: String, error: Throwable? = null, detail: String? = null, withSystemLog: Boolean = error != null) {
        Log.w("Soundless", where, error)
        val f = file ?: return
        val sb = StringBuilder()
        sb.append("=== ").append(fmt.format(Date())).append(" · ").append(where).append('\n')
        detail?.let { sb.append(it).append('\n') }
        var e = error
        var depth = 0
        while (e != null && depth < 5) {
            sb.append(if (depth == 0) "Erro: " else "Causa: ").append(e.javaClass.name)
            e.message?.let { sb.append(": ").append(it.take(400)) }
            sb.append('\n')
            e.stackTrace.take(if (depth == 0) 12 else 6).forEach { sb.append("    at ").append(it).append('\n') }
            e = e.cause
            depth++
        }
        if (withSystemLog) {
            val sys = systemLog()
            if (sys.isNotBlank()) sb.append("Log do sistema:\n").append(sys).append('\n')
        }
        sb.append('\n')
        runCatching {
            f.appendText(sb.toString())
            if (f.length() > MAX_BYTES) {
                // mantém só a metade mais recente
                val text = f.readText()
                f.writeText(text.substring(text.length - MAX_BYTES / 2).substringAfter("=== ").let { "=== $it" })
            }
        }
        _count.value = entries().size
    }

    fun entries(): List<String> = runCatching {
        file?.takeIf { it.exists() }?.readText()?.split("=== ")?.filter { it.isNotBlank() }?.map { "=== $it".trimEnd() }
    }.getOrNull().orEmpty()

    /** Texto completo para copiar/compartilhar, com dados do aparelho. */
    fun report(): String = buildString {
        append("Soundless ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
        append("Aparelho: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
        append(" · Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        append("Processador: ").append(soc()).append(" · ").append(Runtime.getRuntime().availableProcessors()).append(" núcleos\n")
        append('\n')
        entries().forEach { append(it).append("\n\n") }
    }

    @Synchronized
    fun clear() {
        runCatching { file?.delete() }
        _count.value = 0
    }

    private fun soc(): String =
        if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE

    /**
     * Últimas linhas do log do sistema DESTE app (o Android só deixa ler o próprio).
     * É aí que aparece o motivo exato de falhas de decodificador, áudio e GPU.
     */
    fun systemLog(lines: Int = 160): String = runCatching {
        val pid = android.os.Process.myPid()
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "-t", lines.toString(), "--pid=$pid"))
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        // só o que interessa: avisos e erros
        out.lineSequence().filter { l ->
            l.contains(" W/") || l.contains(" E/") || l.contains(" F/") ||
                l.contains("MediaCodec", true) || l.contains("CCodec", true) || l.contains("AudioTrack", true)
        }.toList().takeLast(80).joinToString("\n")
    }.getOrDefault("")
}
