package com.soundless.app.subtitles

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.CleanSettings
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.Monitor
import com.soundless.app.core.SubWord
import com.soundless.app.core.TrimRange
import com.soundless.app.engine.LiveState
import com.soundless.app.media.OfflineRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Ponte JNI para o whisper.cpp. */
object Whisper {
    init {
        System.loadLibrary("soundless_whisper")
    }

    fun interface ProgressListener {
        fun onProgress(percent: Int)
    }

    @JvmStatic external fun nativeInit(modelPath: String): Long
    @JvmStatic external fun nativeFree(ctx: Long)
    @JvmStatic external fun nativeAbort(ctx: Long)
    @JvmStatic external fun nativeTranscribe(
        ctx: Long, pcm16k: FloatArray, language: String, threads: Int, prompt: String?, listener: ProgressListener?,
    ): ByteArray?
}

/** Modelos de reconhecimento disponíveis (baixados sob demanda, uma única vez). */
enum class WhisperModel(val file: String, val label: String, val detail: String, val sizeMb: Int) {
    Base("ggml-base-q5_1.bin", "Rápido", "Bom para fala clara · 57 MB", 57),
    Small("ggml-small-q5_1.bin", "Preciso", "Melhor em sotaques e ruído · 181 MB", 181),
    ;

    val url get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$file"
}

val Languages = listOf(
    "auto" to "Detectar", "pt" to "Português", "en" to "Inglês", "es" to "Espanhol",
    "fr" to "Francês", "it" to "Italiano", "de" to "Alemão", "ja" to "Japonês",
)

class ModelManager(private val context: Context) {
    private val dir = File(context.filesDir, "models").apply { mkdirs() }
    fun file(m: WhisperModel) = File(dir, m.file)
    fun isReady(m: WhisperModel) = file(m).let { it.exists() && it.length() > m.sizeMb * 900_000L }
    fun delete(m: WhisperModel) = file(m).delete()

    /** Baixa o modelo com progresso (0..1). Retoma de onde parou se já houver parte baixada. */
    suspend fun download(m: WhisperModel, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val part = File(dir, m.file + ".part")
        var url = URL(m.url)
        var conn: HttpURLConnection
        var redirects = 0
        while (true) {
            conn = url.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            if (part.exists()) conn.setRequestProperty("Range", "bytes=${part.length()}-")
            val code = conn.responseCode
            if (code in 300..399 && redirects++ < 6) {
                url = URL(url, conn.getHeaderField("Location"))
                conn.disconnect()
                continue
            }
            break
        }
        try {
            val code = conn.responseCode
            if (code !in listOf(200, 206)) error("Falha ao baixar o modelo (HTTP $code). Verifique a internet.")
            val append = code == 206
            if (!append) part.delete()
            val already = if (append) part.length() else 0L
            val total = already + conn.contentLengthLong.coerceAtLeast(0)
            conn.inputStream.use { input ->
                java.io.FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var done = already
                    var last = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - last > 512 * 1024) { last = done; if (total > 0) onProgress(done.toFloat() / total) }
                    }
                }
            }
            if (!part.renameTo(file(m))) error("Não consegui salvar o modelo.")
            onProgress(1f)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Transcreve o áudio JÁ LIMPO (o reconhecimento erra muito menos sem ruído),
 * com tempo por palavra. Áudios longos são processados em blocos de 10 min.
 */
@UnstableApi
class Transcriber(private val context: Context) {
    data class Result(val words: List<SubWord>, val language: String)

    @Volatile private var ctx = 0L

    suspend fun run(
        media: MediaInfo,
        settings: CleanSettings,
        trim: TrimRange,
        model: File,
        language: String,
        onPhase: (String, Float) -> Unit,
    ): Result = withContext(Dispatchers.Default) {
        // 1) áudio limpo em mono 16 kHz
        val pcm = Pcm16k()
        val state = LiveState(settings.copy(stereo = false), live = false).apply { monitor = Monitor.Processed }
        OfflineRenderer.render(context, media, trim, state, { onPhase("Limpando o áudio", it) }) { buf, frames, ch, _ ->
            for (f in 0 until frames) {
                var m = 0f
                for (c in 0 until ch) m += buf[f * ch + c]
                pcm.push(m / ch)
            }
        }
        val audio = pcm.toArray()
        currentCoroutineContext().ensureActive()

        // 2) reconhecimento
        onPhase("Carregando modelo", 0f)
        val handle = Whisper.nativeInit(model.absolutePath)
        if (handle == 0L) error("Modelo corrompido. Apague e baixe de novo nas configurações.")
        ctx = handle
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8).let { if (it >= 8) 6 else it.coerceAtMost(4) }
        val words = mutableListOf<SubWord>()
        var lang = language
        try {
            val chunk = 16_000 * 600
            var off = 0
            while (off < audio.size) {
                if (!isActive) break
                val end = minOf(audio.size, off + chunk)
                val part = audio.copyOfRange(off, end)
                val offMs = off / 16L + trim.startMs
                val chunkIdx = off / chunk
                val chunks = (audio.size + chunk - 1) / chunk
                val prompt = words.takeLast(20).joinToString(" ") { it.text }.ifBlank { null }
                val bytes = Whisper.nativeTranscribe(handle, part, lang, threads, prompt) { p ->
                    onPhase("Transcrevendo", (chunkIdx + p / 100f) / chunks)
                } ?: if (!isActive) break else error("O reconhecimento falhou.")
                val parsed = parse(String(bytes, Charsets.UTF_8), offMs)
                if (lang == "auto") lang = parsed.second
                words += parsed.first
                off = end
            }
        } finally {
            ctx = 0L
            Whisper.nativeFree(handle)
        }
        currentCoroutineContext().ensureActive()
        Result(tidy(words), lang)
    }

    fun abort() {
        val h = ctx
        if (h != 0L) Whisper.nativeAbort(h)
    }

    private fun parse(text: String, offMs: Long): Pair<List<SubWord>, String> {
        var lang = "auto"
        val out = mutableListOf<SubWord>()
        text.lineSequence().forEach { line ->
            if (line.isBlank()) return@forEach
            val p = line.split('\t')
            if (p[0] == "lang") { lang = p.getOrElse(1) { "auto" }; return@forEach }
            if (p.size < 4) return@forEach
            val w = p.subList(3, p.size).joinToString("\t").trim()
            if (w.isEmpty()) return@forEach
            out += SubWord(w, p[0].toLong() + offMs, p[1].toLong() + offMs, confidence = p[2].toFloatOrNull() ?: 1f)
        }
        return out to lang
    }

    /** Junta pontuação solta na palavra anterior e corrige tempos sobrepostos. */
    private fun tidy(words: List<SubWord>): List<SubWord> {
        val out = mutableListOf<SubWord>()
        for (w in words) {
            val punct = w.text.all { !it.isLetterOrDigit() }
            val prev = out.lastOrNull()
            if (punct && prev != null) {
                out[out.lastIndex] = prev.copy(text = prev.text + w.text, endMs = maxOf(prev.endMs, w.endMs))
            } else if (!punct) {
                val start = if (prev != null) maxOf(w.startMs, prev.endMs) else w.startMs
                out += w.copy(startMs = start, endMs = maxOf(w.endMs, start + 60))
            }
        }
        return out
    }
}

/** Reamostra 48 kHz → 16 kHz com filtro passa-baixa (sinc janelado) e decimação por 3. */
private class Pcm16k {
    private val taps = 63
    private val h = FloatArray(taps) { i ->
        val n = i - (taps - 1) / 2
        val fc = 7200.0 / 48_000.0
        val sinc = if (n == 0) 2 * fc else sin(2 * PI * fc * n) / (PI * n)
        val w = 0.42 - 0.5 * cos(2 * PI * i / (taps - 1)) + 0.08 * cos(4 * PI * i / (taps - 1))
        (sinc * w).toFloat()
    }
    private val hist = FloatArray(taps)
    private var pos = 0
    private var phase = 0
    private var out = FloatArray(16_000 * 60)
    private var size = 0

    fun push(x: Float) {
        hist[pos] = x
        pos = (pos + 1) % taps
        if (++phase == 3) {
            phase = 0
            var y = 0f
            for (k in 0 until taps) y += h[k] * hist[(pos + k) % taps]
            if (size == out.size) out = out.copyOf(out.size * 2)
            out[size++] = y
        }
    }

    fun toArray(): FloatArray = out.copyOf(size)
}
