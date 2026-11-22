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

    /** [alignmentHeads] = preset de alinhamento DTW do whisper.cpp (0 = desligado). */
    @JvmStatic external fun nativeInit(modelPath: String, alignmentHeads: Int): Long
    @JvmStatic external fun nativeFree(ctx: Long)
    @JvmStatic external fun nativeAbort(ctx: Long)
    @JvmStatic external fun nativeTranscribe(
        ctx: Long, pcm16k: FloatArray, language: String, threads: Int, prompt: String?, listener: ProgressListener?,
    ): ByteArray?
}

/** Modelos de reconhecimento disponíveis (baixados sob demanda, uma única vez). */
enum class WhisperModel(
    val file: String,
    val label: String,
    val detail: String,
    val sizeMb: Int,
    /** whisper_alignment_heads_preset: WHISPER_AHEADS_BASE = 6, WHISPER_AHEADS_SMALL = 8. */
    val alignmentHeads: Int,
) {
    Base("ggml-base-q5_1.bin", "Rápido", "Bom para fala clara · 57 MB", 57, 6),
    Small("ggml-small-q5_1.bin", "Preciso", "Melhor em sotaques e ruído · 181 MB", 181, 8),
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
        model: WhisperModel,
        modelFile: File,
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
        val handle = Whisper.nativeInit(modelFile.absolutePath, model.alignmentHeads)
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
        onPhase("Sincronizando com a fala", 1f)
        Result(SpeechAligner(audio, trim.startMs).refine(tidy(words)), lang)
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
            if (p.size < 5) return@forEach
            val w = p.subList(4, p.size).joinToString("\t").trim()
            if (w.isEmpty()) return@forEach
            val t0 = p[0].toLong()
            val t1 = p[1].toLong()
            // DTW dá um início bem mais preciso; só aceitamos se for coerente com o segmento
            val dtw = p[3].toLongOrNull() ?: -1
            val start = if (dtw >= 0 && dtw in (t0 - 400)..(t1 + 100)) dtw else t0
            out += SubWord(w, start + offMs, maxOf(t1, start + 60) + offMs, confidence = p[2].toFloatOrNull() ?: 1f)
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

/**
 * Ajusta o tempo de cada palavra à energia real da voz no áudio limpo:
 * - se a palavra "começa" no silêncio, empurra o início até a voz começar;
 * - se a voz começa um pouco antes, puxa o início para trás (sem invadir a palavra anterior);
 * - corta o fim que se estende pelo silêncio.
 * Resultado: o destaque acompanha a fala, sem adiantar nem atrasar.
 */
class SpeechAligner(audio16k: FloatArray, private val offsetMs: Long) {
    private val db: FloatArray
    private val speech: BooleanArray

    init {
        val hop = 160 // 10 ms a 16 kHz
        val n = audio16k.size / hop
        db = FloatArray(n) { f ->
            var e = 0.0
            for (i in f * hop until (f + 1) * hop) e += audio16k[i] * audio16k[i]
            (10 * kotlin.math.log10(e / hop + 1e-12)).toFloat()
        }
        val sorted = db.sortedArray()
        val floor = if (n > 0) sorted[(n * 0.10).toInt().coerceIn(0, n - 1)] else -90f
        val peak = if (n > 0) sorted[(n * 0.95).toInt().coerceIn(0, n - 1)] else -20f
        val thr = floor + maxOf(8f, (peak - floor) * 0.25f)
        val raw = BooleanArray(n) { db[it] > thr }
        // fecha buracos curtos (até 40 ms) dentro da fala
        speech = raw.copyOf()
        var f = 0
        while (f < n) {
            if (!raw[f]) {
                var g = f
                while (g < n && !raw[g]) g++
                if (f > 0 && g < n && g - f <= 4) for (k in f until g) speech[k] = true
                f = g
            } else f++
        }
    }

    private fun frame(ms: Long) = ((ms - offsetMs) / 10).toInt()
    private fun ms(frame: Int) = offsetMs + frame * 10L
    private fun isSpeech(f: Int) = f in speech.indices && speech[f]

    fun refine(words: List<SubWord>): List<SubWord> {
        if (speech.isEmpty()) return words
        val out = ArrayList<SubWord>(words.size)
        for ((i, w) in words.withIndex()) {
            val prevEnd = out.lastOrNull()?.endMs ?: offsetMs
            val nextStart = words.getOrNull(i + 1)?.startMs ?: Long.MAX_VALUE
            var s = frame(w.startMs)
            var e = frame(w.endMs)
            if (!isSpeech(s)) {
                // começa no silêncio: avança até a voz (no máximo 400 ms e antes do fim da palavra)
                val limit = minOf(e, s + 40)
                var k = s
                while (k <= limit && !isSpeech(k)) k++
                if (k <= limit) s = k
            } else {
                // a voz começou um pouco antes: recua até o começo dela (até 120 ms)
                var k = s
                while (k > s - 12 && isSpeech(k - 1) && ms(k - 1) > prevEnd) k--
                s = k
            }
            if (!isSpeech(e) && e > s) {
                // fim no silêncio: recua até o último trecho com voz + 40 ms de cauda
                var k = e
                while (k > s && !isSpeech(k)) k--
                e = minOf(e, k + 4)
            }
            var start = maxOf(ms(s), prevEnd)
            var end = maxOf(ms(e), start + 80)
            if (end > nextStart && nextStart > start + 40) end = nextStart
            if (start >= end) { start = w.startMs.coerceAtLeast(prevEnd); end = maxOf(w.endMs, start + 80) }
            out += w.copy(startMs = start, endMs = end)
        }
        return withProminence(out)
    }

    /**
     * Ênfase de cada palavra na FALA (0..1): quanto mais alta que as vizinhas (±2 s)
     * e quanto mais "esticada" (tempo por letra acima da média), maior.
     * É o sinal que o modo dinâmico usa para escolher as palavras de destaque.
     */
    private fun withProminence(words: List<SubWord>): List<SubWord> {
        if (words.isEmpty()) return words
        val level = FloatArray(words.size) { i ->
            val a = frame(words[i].startMs).coerceIn(0, db.lastIndex)
            val b = frame(words[i].endMs).coerceIn(a, db.lastIndex)
            var m = -120f
            for (f in a..b) m = maxOf(m, db[f]) // pico da palavra
            m
        }
        val perChar = FloatArray(words.size) { i ->
            val letters = words[i].text.count { it.isLetterOrDigit() }.coerceAtLeast(1)
            (words[i].endMs - words[i].startMs).toFloat() / letters
        }
        val medianPerChar = perChar.sortedArray()[perChar.size / 2].coerceAtLeast(1f)
        return words.mapIndexed { i, w ->
            var sum = 0f
            var n = 0
            for (j in words.indices) {
                if (j != i && kotlin.math.abs(words[j].startMs - w.startMs) <= 2000) { sum += level[j]; n++ }
            }
            val neighbours = if (n > 0) sum / n else level[i]
            val loud = ((level[i] - neighbours) / 6f).coerceIn(0f, 1f)          // +6 dB acima = ênfase máxima
            val slow = ((perChar[i] / medianPerChar - 1f) / 1.2f).coerceIn(0f, 1f) // 2,2× mais lenta = máxima
            w.copy(prominence = (0.65f * loud + 0.35f * slow).coerceIn(0f, 1f))
        }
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
