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
            val gap = words.getOrNull(i + 1)?.let { it.startMs - w.endMs > 900 } ?: true
            if (end || gap || cur.size >= 24) {
                out += Sentence(cur, cur.joinToString(" ") { words[it].text.trim() })
                cur = mutableListOf()
            }
        }
        if (cur.isNotEmpty()) out += Sentence(cur, cur.joinToString(" ") { words[it].text.trim() })
        return out
    }

    suspend fun translate(
        doc: SubtitleDoc,
        target: String,
        mode: Mode,
        onPhase: (String, Float) -> Unit,
    ): SubtitleDoc = withContext(Dispatchers.IO) {
        val src = TranslateLanguage.fromLanguageTag(doc.language.takeIf { it != "auto" } ?: "pt") ?: TranslateLanguage.PORTUGUESE
        val dst = TranslateLanguage.fromLanguageTag(target) ?: error("Idioma não suportado")
        if (src == dst) error("A legenda já está nesse idioma.")
        val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
        try {
            onPhase("Baixando o idioma (só na primeira vez)", 0f)
            Tasks.await(translator.downloadModelIfNeeded(DownloadConditions.Builder().build()))
            val words = doc.words
            val sents = sentences(words)
            val translated = ArrayList<String>(sents.size)
            for ((k, s) in sents.withIndex()) {
                currentCoroutineContext().ensureActive()
                translated += runCatching { Tasks.await(translator.translate(s.text)) }.getOrDefault(s.text)
                onPhase("Traduzindo", (k + 1f) / sents.size)
            }
            when (mode) {
                Mode.Bilingual -> doc.copy(
                    translation = sents.mapIndexed { k, s ->
                        SubLine(translated[k], words[s.idx.first()].startMs, words[s.idx.last()].endMs)
                    },
                )
                Mode.Replace -> {
                    val out = mutableListOf<SubWord>()
                    sents.forEachIndexed { k, s -> out += retime(s.idx.map { words[it] }, translated[k]) }
                    doc.copy(words = out, language = target, translation = emptyList())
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
