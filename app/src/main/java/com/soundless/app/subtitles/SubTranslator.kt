package com.soundless.app.subtitles

import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.soundless.app.core.SubLine
import com.soundless.app.core.SubWord
import com.soundless.app.core.SubtitleDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Idioma de destino da tradução. */
data class Lang(val code: String, val label: String, val flag: String)

/**
 * Tradução das legendas no aparelho (Google ML Kit). Cada par de idiomas usa um modelo
 * de ~30 MB baixado uma vez; depois funciona sem internet.
 *
 * Traduz FRASE por frase (mais contexto = tradução melhor) e redistribui as palavras
 * traduzidas no tempo da frase original, proporcional ao tamanho de cada trecho, para
 * as legendas continuarem acompanhando a fala.
 */
object SubTranslator {
    val languages = listOf(
        Lang("en", "Inglês", "🇺🇸"), Lang("es", "Espanhol", "🇪🇸"), Lang("pt", "Português", "🇧🇷"),
        Lang("fr", "Francês", "🇫🇷"), Lang("it", "Italiano", "🇮🇹"), Lang("de", "Alemão", "🇩🇪"),
        Lang("ja", "Japonês", "🇯🇵"), Lang("ko", "Coreano", "🇰🇷"), Lang("zh", "Chinês", "🇨🇳"),
        Lang("ru", "Russo", "🇷🇺"), Lang("ar", "Árabe", "🇸🇦"), Lang("hi", "Hindi", "🇮🇳"),
        Lang("tr", "Turco", "🇹🇷"), Lang("nl", "Holandês", "🇳🇱"), Lang("pl", "Polonês", "🇵🇱"),
        Lang("id", "Indonésio", "🇮🇩"),
    )

    enum class Mode(val label: String, val detail: String) {
        Replace("Trocar", "A legenda passa a ser no outro idioma"),
        Bilingual("Bilíngue", "Original em cima, tradução menor embaixo"),
    }

    /** Uma frase original: índices das palavras e texto. */
    private class Sentence(val idx: List<Int>, val text: String)

    private fun sentences(words: List<SubWord>): List<Sentence> {
        val out = mutableListOf<Sentence>()
        var cur = mutableListOf<Int>()
        for ((i, w) in words.withIndex()) {
            cur += i
            val end = w.text.trimEnd().lastOrNull()?.let { it in ".!?…" } == true
            // pausas curtas já separam (letras de música quase não têm pontuação)
            val gap = words.getOrNull(i + 1)?.let { it.startMs - w.endMs > 650 } ?: true
            if (end || gap || cur.size >= 18) {
                out += Sentence(cur, cur.joinToString(" ") { words[it].text.trim() })
                cur = mutableListOf()
            }
        }
        if (cur.isNotEmpty()) out += Sentence(cur, cur.joinToString(" ") { words[it].text.trim() })
        return out
    }

    /** Frases que não traduziram na última chamada (ficaram no original). */
    @Volatile var lastFailures = 0
        private set

    /** Descobre a língua de um texto no aparelho (ML Kit). null = não deu para saber. */
    fun detectLanguage(text: String): String? = runCatching {
        val client = com.google.mlkit.nl.languageid.LanguageIdentification.getClient()
        try {
            Tasks.await(client.identifyLanguage(text.take(2000)), 20, TimeUnit.SECONDS).takeIf { it != "und" }
        } finally {
            client.close()
        }
    }.getOrNull()

    suspend fun translate(
        doc: SubtitleDoc,
        target: String,
        mode: Mode,
        onPhase: (String, Float) -> Unit,
    ): SubtitleDoc = withContext(Dispatchers.IO) {
        lastFailures = 0
        // "Trocar" sempre parte do original (nunca traduz a tradução)
        val fromSource = mode == Mode.Replace && doc.sourceWords.isNotEmpty()
        val words = if (fromSource) doc.sourceWords else doc.words
        val declared = (if (fromSource) doc.sourceLanguage else doc.language)?.takeIf { it != "auto" }
        onPhase("Identificando o idioma", 0f)
        val srcCode = declared ?: detectLanguage(words.joinToString(" ") { it.text.trim() }) ?: "pt"
        if (mode == Mode.Replace && srcCode.substringBefore('-') == target) {
            // voltar para o idioma original
            return@withContext doc.copy(words = words, language = srcCode, translation = emptyList(), sourceWords = emptyList(), sourceLanguage = null)
        }
        val src = TranslateLanguage.fromLanguageTag(srcCode) ?: error("Não sei traduzir do idioma \"$srcCode\".")
        val dst = TranslateLanguage.fromLanguageTag(target) ?: error("Idioma não suportado")
        if (src == dst) error("A legenda já está nesse idioma.")
        val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
        try {
            onPhase("Baixando o idioma (~30 MB, só na primeira vez)", 0f)
            try {
                Tasks.await(translator.downloadModelIfNeeded(DownloadConditions.Builder().build()), 4, TimeUnit.MINUTES)
            } catch (e: java.util.concurrent.TimeoutException) {
                error("O download do idioma demorou demais. Verifique a internet e tente de novo.")
            }
            val sents = sentences(words)
            val translated = ArrayList<String>(sents.size)
            var fails = 0
            for ((k, s) in sents.withIndex()) {
                currentCoroutineContext().ensureActive()
                var t: String? = null
                for (attempt in 0 until 2) {
                    t = runCatching { Tasks.await(translator.translate(s.text), 30, TimeUnit.SECONDS) }.getOrNull()?.takeIf { it.isNotBlank() }
                    if (t != null) break
                }
                if (t == null) fails++
                translated += t ?: s.text
                onPhase("Traduzindo", (k + 1f) / sents.size)
            }
            lastFailures = fails
            when (mode) {
                Mode.Bilingual -> doc.copy(
                    language = if (doc.language == "auto") srcCode else doc.language,
                    translation = sents.mapIndexed { k, s ->
                        SubLine(translated[k], words[s.idx.first()].startMs, words[s.idx.last()].endMs)
                    },
                )
                Mode.Replace -> {
                    val out = mutableListOf<SubWord>()
                    sents.forEachIndexed { k, s ->
                        val orig = s.idx.map { words[it] }
                        // se algo der errado na redistribuição, fica a frase original (a legenda nunca some)
                        out += retime(orig, translated[k]).ifEmpty { orig }
                    }
                    doc.copy(words = out, language = target, translation = emptyList(), sourceWords = words, sourceLanguage = srcCode)
                }
            }
        } finally {
            translator.close()
        }
    }

    /**
     * Espalha as palavras traduzidas no tempo das palavras originais: a posição de cada
     * palavra no texto traduzido (em % de caracteres) vira a mesma posição na fala original.
     */
    private fun retime(orig: List<SubWord>, text: String): List<SubWord> {
        val tokens = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty() || orig.isEmpty()) return emptyList()
        // linha do tempo da fala original por caractere
        val origChars = orig.sumOf { it.text.trim().length + 1 }.toFloat()
        fun timeAt(frac: Float): Long {
            var acc = 0f
            for (w in orig) {
                val len = (w.text.trim().length + 1) / origChars
                if (frac <= acc + len) {
                    val k = ((frac - acc) / len).coerceIn(0f, 1f)
                    return w.startMs + ((w.endMs - w.startMs) * k).toLong()
                }
                acc += len
            }
            return orig.last().endMs
        }
        val total = tokens.sumOf { it.length + 1 }.toFloat()
        var pos = 0f
        val out = ArrayList<SubWord>(tokens.size)
        for (t in tokens) {
            val a = pos / total
            pos += t.length + 1
            val b = pos / total
            val start = timeAt(a)
            val end = maxOf(timeAt(b), start + 80)
            out += SubWord(t, start, end, confidence = 1f)
        }
        // sem sobreposição
        for (i in 1 until out.size) if (out[i].startMs < out[i - 1].endMs) out[i - 1] = out[i - 1].copy(endMs = out[i].startMs)
        return out
    }
}
