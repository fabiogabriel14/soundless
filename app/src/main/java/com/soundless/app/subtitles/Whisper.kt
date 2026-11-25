package com.soundless.app.subtitles

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.CleanSettings
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.Monitor
import com.soundless.app.core.SubLine
import com.soundless.app.core.SubWord
import com.soundless.app.core.TrimRange
import com.soundless.app.engine.LiveState
import com.soundless.app.media.OfflineRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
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

    /**
     * [alignmentHeads] = preset de alinhamento DTW do whisper.cpp (0 = desligado).
     * [libDir] = pasta das .so: dali é carregada a variante de CPU mais rápida do aparelho.
     */
    @JvmStatic external fun nativeInit(modelPath: String, alignmentHeads: Int, libDir: String): Long
    @JvmStatic external fun nativeSystemInfo(libDir: String): String
    @JvmStatic external fun nativeFree(ctx: Long)
    @JvmStatic external fun nativeAbort(ctx: Long)
    @JvmStatic external fun nativeTranscribe(
        ctx: Long, pcm16k: FloatArray, language: String, threads: Int, prompt: String?,
        translate: Boolean, words: Boolean, beam: Int, listener: ProgressListener?,
    ): ByteArray?

    /** Resumo legível da aceleração em uso (ex.: "ARMv8.2 · dotprod · fp16 · 4 núcleos rápidos"). */
    fun acceleration(context: Context): String = runCatching {
        val info = nativeSystemInfo(context.applicationInfo.nativeLibraryDir)
        val feats = mutableListOf<String>()
        fun has(k: String) = Regex("\\b$k = 1\\b").containsMatchIn(info)
        if (has("SME")) feats += "SME"
        if (has("SVE2") || has("SVE")) feats += "SVE"
        if (has("MATMUL_INT8")) feats += "i8mm"
        if (has("DOTPROD")) feats += "dotprod"
        if (has("FP16_VA")) feats += "fp16"
        if (has("NEON")) feats += "NEON"
        val cores = Cpu.fastCores()
        (if (feats.isEmpty()) "CPU" else feats.joinToString(" · ")) + " · $cores núcleos rápidos"
    }.getOrDefault("CPU")
}

/** Informações do processador para escolher quantas threads usar. */
object Cpu {
    /**
     * Núcleos "rápidos" (performance/prime): os que chegam a pelo menos 75% da maior
     * frequência do aparelho. Usar os núcleos econômicos junto costuma deixar o
     * reconhecimento MAIS lento (as threads rápidas ficam esperando as lentas).
     */
    fun fastCores(): Int {
        val n = Runtime.getRuntime().availableProcessors()
        val freqs = (0 until n).mapNotNull { i ->
            runCatching { File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
        }
        if (freqs.size < 2) return if (n >= 8) 4 else n.coerceIn(1, 4)
        val max = freqs.max()
        return freqs.count { it >= max * 0.75 }.coerceAtLeast(2)
    }

    fun whisperThreads(): Int = fastCores().coerceIn(2, 6)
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
    /** NVIDIA Parakeet TDT v3 (ONNX): várias vezes mais rápido que o Whisper; 25 línguas europeias. */
    Parakeet("parakeet-tdt-0.6b-v3", "Recomendado", "Rápido, preciso e esquenta pouco · português, inglês, espanhol e mais 22 línguas · 670 MB", 670, 0),
    Base("ggml-base-q5_1.bin", "Rápido", "Bom para fala clara · 57 MB", 57, 6),
    Small("ggml-small-q5_1.bin", "Preciso", "Melhor em sotaques e ruído · 181 MB", 181, 8),
    /** whisper large-v3-turbo: o mais preciso; mais lento em aparelhos simples. */
    Turbo("ggml-large-v3-turbo-q5_0.bin", "Máximo", "O mais preciso, ideal para gírias e fala rápida · 547 MB", 547, 14),
    ;

    val url get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$file"
    val isParakeet get() = this == Parakeet
}

/** O que fazer com a língua das legendas. Whisper só traduz para o inglês. */
enum class Translation(val label: String, val detail: String) {
    None("Original", "Legenda na língua falada"),
    English("Inglês", "Legenda traduzida para o inglês"),
    Bilingual("Bilíngue", "Original + tradução em inglês embaixo"),
}

val Languages = listOf(
    "auto" to "Detectar", "pt" to "Português", "en" to "Inglês", "es" to "Espanhol",
    "fr" to "Francês", "it" to "Italiano", "de" to "Alemão", "ja" to "Japonês",
)

class ModelManager(private val context: Context) {
    private val dir = File(context.filesDir, "models").apply { mkdirs() }
    fun file(m: WhisperModel) = File(dir, m.file)
    fun isReady(m: WhisperModel): Boolean {
        if (m.isParakeet) {
            val d = file(m)
            return ParakeetAsr.files.all { File(d, it).exists() } && File(d, "encoder.int8.onnx").length() > 600_000_000L
        }
        return file(m).let { it.exists() && it.length() > m.sizeMb * 900_000L }
    }
    fun delete(m: WhisperModel) = file(m).deleteRecursively()

    /** Baixa o modelo com progresso (0..1). Retoma de onde parou se já houver parte baixada. */
    suspend fun download(m: WhisperModel, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        if (m.isParakeet) downloadParakeet(onProgress) else fetch(URL(m.url), file(m), onProgress)
    }

    private suspend fun downloadParakeet(onProgress: (Float) -> Unit) {
        val d = file(WhisperModel.Parakeet).apply { mkdirs() }
        val repo = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main/"
        // pesos aproximados (MB) para a barra andar de forma contínua
        val sizes = mapOf("encoder.int8.onnx" to 652f, "decoder.int8.onnx" to 12f, "joiner.int8.onnx" to 6.4f, "tokens.txt" to 0.1f)
        val total = sizes.values.sum()
        try {
            var before = 0f
            for (f in ParakeetAsr.files) {
                val w = sizes.getValue(f)
                val dest = File(d, f)
                if (!dest.exists()) fetch(URL(repo + f), dest) { p -> onProgress((before + w * p) / total) }
                before += w
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // plano B: pacote oficial do sherpa-onnx no GitHub (tar.bz2)
            val tar = File(dir, "parakeet.tar.bz2")
            fetch(URL("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2"), tar) { p -> onProgress(p * 0.85f) }
            try {
                org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream(java.io.BufferedInputStream(tar.inputStream(), 1 shl 16)).use { bz ->
                    org.apache.commons.compress.archivers.tar.TarArchiveInputStream(bz).use { ti ->
                        var entry = ti.nextEntry
                        val buf = ByteArray(1 shl 16)
                        while (entry != null) {
                            currentCoroutineContext().ensureActive()
                            val name = entry.name.substringAfterLast('/')
                            if (!entry.isDirectory && name in ParakeetAsr.files) {
                                val part = File(d, "$name.part")
                                java.io.FileOutputStream(part).use { out ->
                                    while (true) { val n = ti.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                                }
                                part.renameTo(File(d, name))
                                onProgress(0.85f + 0.15f * ParakeetAsr.files.count { File(d, it).exists() } / ParakeetAsr.files.size)
                            }
                            entry = ti.nextEntry
                        }
                    }
                }
            } finally {
                tar.delete()
            }
        }
        if (!isReady(WhisperModel.Parakeet)) error("O download do modelo ficou incompleto. Tente de novo.")
        onProgress(1f)
    }

    private suspend fun fetch(start: URL, dest: File, onProgress: (Float) -> Unit) {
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
            if (!part.renameTo(dest)) error("Não consegui salvar o modelo.")
            onProgress(1f)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Transcreve o áudio JÁ LIMPO (o reconhecimento erra muito menos sem ruído), com tempo por palavra.
 *
 * Em vez de jogar o áudio inteiro no Whisper, detectamos onde há voz e montamos blocos de até
 * ~28 s cortados nas pausas. Isso: (1) pula silêncios (mais rápido), (2) evita as "alucinações"
 * típicas do Whisper em trechos sem fala e (3) não deixa o tempo das palavras escorregar em
 * vídeos longos. Cada bloco recebe as últimas palavras do anterior como contexto.
 */
@UnstableApi
class Transcriber(private val context: Context) {
    data class Result(
        val words: List<SubWord>,
        val language: String,
        /** Tradução em inglês por frase (modo bilíngue). */
        val translation: List<SubLine> = emptyList(),
        /** Trechos com voz mas sem palavra reconhecida (é…, hum…, risos). */
        val vocalizations: List<LongRange> = emptyList(),
    )

    @Volatile private var ctx = 0L

    suspend fun run(
        media: MediaInfo,
        settings: CleanSettings,
        trim: TrimRange,
        model: WhisperModel,
        modelFile: File,
        language: String,
        translation: Translation = Translation.None,
        /** Música (letra): mantém repetições, que no canto são reais. */
        music: Boolean = false,
        onPhase: (String, Float) -> Unit,
    ): Result = withContext(Dispatchers.Default) {
        // 1) áudio limpo em mono 16 kHz
        val pcm = Pcm16k()
        val state = LiveState(settings.copy(stereo = false), live = false).apply { monitor = Monitor.Processed }
        com.soundless.app.media.HeavyWork.mutex.withLock {
            OfflineRenderer.render(context, media, trim, state, { onPhase("Limpando o áudio", it) }) { buf, frames, ch, _ ->
                for (f in 0 until frames) {
                    var m = 0f
                    for (c in 0 until ch) m += buf[f * ch + c]
                    pcm.push(m / ch)
                }
            }
        }
        val audio = pcm.toArray()
        currentCoroutineContext().ensureActive()
        val aligner = SpeechAligner(audio, trim.startMs)
        val chunks = aligner.chunks(maxMs = 28_000)
        if (chunks.isEmpty()) return@withContext Result(emptyList(), language)

        // 2) reconhecimento
        if (model.isParakeet) {
            onPhase("Carregando modelo", 0f)
            val asr = ParakeetAsr(modelFile, Cpu.whisperThreads())
            val words = mutableListOf<SubWord>()
            try {
                val total = chunks.sumOf { (it.last - it.first).toDouble() }.coerceAtLeast(1.0)
                var done = 0.0
                for (r in chunks) {
                    currentCoroutineContext().ensureActive()
                    val a = ((r.first - trim.startMs) * 16).toInt().coerceIn(0, audio.size)
                    val b = ((r.last - trim.startMs) * 16).toInt().coerceIn(a, audio.size)
                    val span = (r.last - r.first).toDouble()
                    if (b - a >= 16 * 200) {
                        val job = currentCoroutineContext()
                        words += asr.transcribe(audio.copyOfRange(a, b), r.first) { !job.isActive }
                    }
                    done += span
                    onPhase("Transcrevendo", (done / total).toFloat())
                }
            } finally {
                asr.close()
            }
            currentCoroutineContext().ensureActive()
            onPhase("Sincronizando com a fala", 1f)
            val cleaned = Hallucinations.clean(tidy(words), aligner, loops = !music)
            val refined = aligner.refine(cleaned)
            return@withContext Result(refined, if (language == "auto") "auto" else language, emptyList(), aligner.unworded(refined))
        }
        onPhase("Carregando modelo", 0f)
        val handle = Whisper.nativeInit(modelFile.absolutePath, model.alignmentHeads, context.applicationInfo.nativeLibraryDir)
        if (handle == 0L) error("Não consegui carregar o modelo. Apague e baixe de novo nas configurações.")
        ctx = handle
        val threads = Cpu.whisperThreads()
        // busca gulosa no Turbo (o decodificador dele é bom o bastante) e feixe curto nos outros:
        // várias vezes mais rápido e esquenta bem menos, com perda mínima de precisão
        val beam = when (model) { WhisperModel.Turbo -> 1; WhisperModel.Small -> 2; else -> 3 }
        var lang = language
        val words = mutableListOf<SubWord>()
        val lines = mutableListOf<SubLine>()
        try {
            val passes = if (translation == Translation.Bilingual) 2 else 1
            val total = chunks.sumOf { (it.last - it.first).toDouble() }.coerceAtLeast(1.0)
            // O Whisper só avisa o progresso ao fim de cada bloco de ~30 s. Para a barra andar
            // de verdade, estimamos o tempo de cada bloco pela velocidade medida nos anteriores
            // (o primeiro usa uma estimativa pelo modelo) e avançamos suavemente até o aviso real.
            var msPerMs = when (model) { WhisperModel.Base -> 0.15; WhisperModel.Small -> 0.4; WhisperModel.Turbo -> 0.9; WhisperModel.Parakeet -> 0.2 } *
                (4.0 / threads).coerceIn(0.6, 2.0) * (if (translation == Translation.None) 1.0 else 1.1)
            var measured = false
            var shown = 0f
            fun report(label: String, v: Float) {
                if (v > shown) shown = v
                onPhase(label, shown)
            }
            for (pass in 0 until passes) {
                val translateThis = translation == Translation.English || pass == 1
                val wordLevel = pass == 0
                val label = if (pass == 1) "Traduzindo" else if (translateThis) "Transcrevendo e traduzindo" else "Transcrevendo"
                var done = 0.0
                var prevText = ""
                for (r in chunks) {
                    if (!isActive) break
                    val a = ((r.first - trim.startMs) * 16).toInt().coerceIn(0, audio.size)
                    val b = ((r.last - trim.startMs) * 16).toInt().coerceIn(a, audio.size)
                    if (b - a < 16 * 200) { done += r.last - r.first; continue }
                    val part = audio.copyOfRange(a, b)
                    val prompt = Prompts.build(lang, prevText, verbatim = !translateThis)
                    val span = (r.last - r.first).toDouble()
                    val doneBefore = done
                    fun overall(chunkFrac: Double) = (((doneBefore + span * chunkFrac) / total) / passes + pass.toDouble() / passes).toFloat()
                    val expected = (span * msPerMs).coerceAtLeast(300.0)
                    val started = android.os.SystemClock.elapsedRealtime()
                    val ticker = launch {
                        while (isActive) {
                            val el = (android.os.SystemClock.elapsedRealtime() - started).toDouble()
                            // anda proporcional ao tempo e desacelera perto do fim do bloco, sem passar de 96%
                            val f = 0.96 * (1.0 - kotlin.math.exp(-1.25 * el / expected))
                            report(label, overall(f))
                            delay(250)
                        }
                    }
                    val result: ByteArray? = try {
                        Whisper.nativeTranscribe(handle, part, lang, threads, prompt, translateThis, wordLevel, beam) { p ->
                            report(label, overall(p / 100.0))
                        }
                    } finally {
                        ticker.cancel()
                    }
                    val bytes = result ?: if (!isActive) break else error("O reconhecimento falhou.")
                    val took = (android.os.SystemClock.elapsedRealtime() - started).toDouble() / span
                    msPerMs = if (measured) 0.5 * msPerMs + 0.5 * took else took
                    measured = true
                    done += span
                    report(label, overall(1.0))
                    val parsed = parse(String(bytes, Charsets.UTF_8), r.first)
                    if (lang == "auto" && parsed.second != "auto") lang = parsed.second
                    if (wordLevel) {
                        words += parsed.first
                        prevText = words.takeLast(24).joinToString(" ") { it.text }
                    } else {
                        parsed.first.forEach { lines += SubLine(it.text.trim(), it.startMs, it.endMs) }
                        prevText = lines.takeLast(2).joinToString(" ") { it.text }
                    }
                }
            }
        } finally {
            ctx = 0L
            Whisper.nativeFree(handle)
        }
        currentCoroutineContext().ensureActive()
        onPhase("Sincronizando com a fala", 1f)
        val cleaned = Hallucinations.clean(tidy(words), aligner, loops = !music)
        val refined = aligner.refine(cleaned)
        Result(refined, lang, Hallucinations.cleanLines(lines), aligner.unworded(refined))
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
 * Prompt inicial do Whisper. Um exemplo com "é…", "tipo", "né" faz o modelo transcrever a fala
 * como ela é (com os vícios), em vez de "limpar" o texto: é isso que permite cortá-los depois.
 */
object Prompts {
    private val verbatim = mapOf(
        "pt" to "Então, é... tipo, eu acho que, hum, a gente vai começar, né? Ahn, beleza.",
        "en" to "So, um, like, I think, uh, we're gonna start, you know? Hmm, okay.",
        "es" to "Entonces, eh... o sea, yo creo que, este, vamos a empezar, ¿no? Bueno.",
    )

    fun build(lang: String, context: String, verbatim: Boolean): String? {
        val style = if (verbatim) this.verbatim[lang] ?: this.verbatim["pt"].takeIf { lang == "auto" } else null
        val parts = listOfNotNull(style, context.takeIf { it.isNotBlank() })
        return parts.joinToString(" ").takeLast(600).ifBlank { null }
    }
}

/** Limpa os erros típicos do Whisper: texto inventado no silêncio e frases repetidas em loop. */
object Hallucinations {
    private val phrases = listOf(
        "legendas pela comunidade amara.org", "legendas pela comunidade amara org", "legendado por",
        "obrigado por assistir", "obrigada por assistir", "inscreva-se no canal", "se inscreva no canal",
        "não esqueça de se inscrever", "ative o sininho", "thanks for watching", "thank you for watching",
        "subtitles by", "please subscribe", "transcrição e legendas", "tradução e legendas",
    ).map { norm(it) }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.trim()

    /** [loops] = false para músicas (refrões e "yeah yeah yeah" são de verdade). */
    fun clean(words: List<SubWord>, aligner: SpeechAligner, loops: Boolean = true): List<SubWord> {
        if (words.isEmpty()) return words
        var out = words.filter { w ->
            // palavra sem nenhuma voz embaixo e com baixa confiança: inventada
            !(aligner.speechCoverage(w.startMs, w.endMs) == 0f && w.confidence < 0.5f)
        }
        out = dropPhrases(out, aligner)
        if (loops) out = collapseLoops(out)
        return out
    }

    fun cleanLines(lines: List<SubLine>): List<SubLine> {
        val out = mutableListOf<SubLine>()
        for (l in lines) {
            val n = norm(l.text)
            if (n.isEmpty() || phrases.any { n.contains(it) }) continue
            if (out.lastOrNull()?.let { norm(it.text) == n } == true) continue
            out += l
        }
        return out
    }

    private fun dropPhrases(words: List<SubWord>, aligner: SpeechAligner): List<SubWord> {
        val keep = BooleanArray(words.size) { true }
        for (ph in phrases) {
            val n = ph.split(' ').size
            var i = 0
            while (i + n <= words.size) {
                val text = norm(words.subList(i, i + n).joinToString(" ") { it.text })
                if (text == ph) {
                    val cov = aligner.speechCoverage(words[i].startMs, words[i + n - 1].endMs)
                    val conf = words.subList(i, i + n).map { it.confidence }.average()
                    if (cov < 0.5f || conf < 0.6) for (k in i until i + n) keep[k] = false
                    i += n
                } else i++
            }
        }
        return words.filterIndexed { i, _ -> keep[i] }
    }

    /**
     * Remove repetições em loop ("e aí e aí e aí e aí…"): sequência de k palavras repetida
     * 3+ vezes seguidas (5+ vezes para uma palavra só, já que "não não não" existe).
     */
    private fun collapseLoops(words: List<SubWord>): List<SubWord> {
        val out = words.toMutableList()
        var k = 6
        while (k >= 1) {
            var i = 0
            val minReps = if (k == 1) 5 else 3
            while (i + k * minReps <= out.size) {
                val unit = (0 until k).map { norm(out[i + it].text) }
                var reps = 1
                while (i + (reps + 1) * k <= out.size && (0 until k).all { norm(out[i + reps * k + it].text) == unit[it] }) reps++
                if (reps >= minReps && unit.any { it.isNotEmpty() }) {
                    repeat((reps - 1) * k) { out.removeAt(i + k) }
                }
                i++
            }
            k--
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

    /** Fração (0..1) do intervalo que tem voz. */
    fun speechCoverage(startMs: Long, endMs: Long): Float {
        val a = frame(startMs).coerceIn(0, speech.size)
        val b = frame(endMs).coerceIn(a, speech.size)
        if (b <= a) return if (isSpeech(a)) 1f else 0f
        var n = 0
        for (f in a until b) if (speech[f]) n++
        return n.toFloat() / (b - a)
    }

    /**
     * Blocos para o reconhecimento: trechos com voz (com 250 ms de folga), unidos enquanto
     * couberem em [maxMs]; um trecho de fala maior que isso é dividido no ponto mais baixo.
     */
    fun chunks(maxMs: Long): List<LongRange> {
        if (speech.isEmpty()) return emptyList()
        val pad = 25
        val maxF = (maxMs / 10).toInt()
        // regiões de voz (ignorando "estalos" menores que 120 ms)
        val regions = mutableListOf<IntRange>()
        var f = 0
        while (f < speech.size) {
            if (speech[f]) {
                var g = f
                while (g < speech.size && speech[g]) g++
                if (g - f >= 12) regions += (f - pad).coerceAtLeast(0) until (g + pad).coerceAtMost(speech.size)
                f = g
            } else f++
        }
        if (regions.isEmpty()) return emptyList()
        // divide regiões longas demais no ponto mais silencioso perto do limite
        val split = mutableListOf<IntRange>()
        for (r in regions) {
            var s = r.first
            while (r.last + 1 - s > maxF) {
                val from = s + maxF * 2 / 3
                val to = s + maxF
                var cut = to
                var low = Float.MAX_VALUE
                for (k in from until to) if (db[k] < low) { low = db[k]; cut = k }
                split += s until cut
                s = cut
            }
            split += s..r.last
        }
        // junta regiões vizinhas enquanto couberem num bloco
        val out = mutableListOf<IntRange>()
        var cur = split.first()
        for (r in split.drop(1)) {
            if (r.last - cur.first <= maxF && r.first - cur.last < 300) cur = cur.first..maxOf(cur.last, r.last)
            else { out += cur; cur = r }
        }
        out += cur
        return out.map { ms(it.first)..ms(it.last + 1) }
    }

    /** Trechos com voz de 250 ms+ onde nenhuma palavra foi reconhecida (provável "é…", "hum…"). */
    fun unworded(words: List<SubWord>): List<LongRange> {
        if (speech.isEmpty()) return emptyList()
        val covered = BooleanArray(speech.size)
        for (w in words) {
            val a = (frame(w.startMs) - 6).coerceIn(0, speech.size)
            val b = (frame(w.endMs) + 6).coerceIn(a, speech.size)
            for (k in a until b) covered[k] = true
        }
        val out = mutableListOf<LongRange>()
        var f = 0
        while (f < speech.size) {
            if (speech[f] && !covered[f]) {
                var g = f
                while (g < speech.size && speech[g] && !covered[g]) g++
                if (g - f >= 25 && g - f <= 300) out += ms(f)..ms(g)
                f = g
            } else f++
        }
        return out
    }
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
