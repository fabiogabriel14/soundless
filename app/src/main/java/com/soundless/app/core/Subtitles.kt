package com.soundless.app.core

/**
 * Estilo próprio de UMA palavra. Campos null herdam o estilo geral.
 * É o que permite trocar fonte/tamanho/cor de uma palavra tocando nela.
 */
data class WordStyle(
    val fontId: String? = null,
    /** Multiplicador sobre o tamanho geral (0.5..3). */
    val scale: Float? = null,
    val color: Int? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    /** Caixa de destaque atrás desta palavra. */
    val highlight: Int? = null,
) {
    val isEmpty get() = this == WordStyle()
}

data class SubWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val style: WordStyle = WordStyle(),
    /** Força quebra de legenda depois desta palavra. */
    val breakAfter: Boolean = false,
    /** Confiança do reconhecimento (0..1); baixa = sublinhar para revisão. */
    val confidence: Float = 1f,
    /**
     * Posição própria do BLOCO que começa nesta palavra (centro, 0..1 da tela).
     * null = usa a posição geral. Só vale na primeira palavra do bloco.
     */
    val posX: Float? = null,
    val posY: Float? = null,
)

enum class SubAnimation(val label: String, val detail: String) {
    None("Nenhuma", "Bloco inteiro aparece de uma vez"),
    Karaoke("Karaokê", "Palavra falada muda de cor"),
    Pop("Pop", "Palavra falada cresce e muda de cor"),
    Fade("Fade", "Cada palavra surge suavemente quando é dita"),
    Rise("Subir", "Palavras surgem em fade subindo"),
    Zoom("Zoom", "Palavras surgem em fade crescendo"),
    Typewriter("Digitando", "Letra por letra, como digitação"),
    Reveal("Palavra a palavra", "Palavras aparecem sem efeito"),
    ;

    /** Estes efeitos escondem as palavras que ainda não foram ditas. */
    val revealsWords get() = this == Fade || this == Rise || this == Zoom || this == Typewriter || this == Reveal

    /** Estes efeitos pintam a palavra falada com a cor de destaque. */
    val highlightsActive get() = this == Karaoke || this == Pop || this == Fade || this == Rise || this == Zoom
}

enum class SubBox(val label: String) { None("Sem caixa"), Line("Caixa na linha"), Word("Caixa na palavra ativa") }

/** Estilo geral das legendas. Tamanhos relativos à altura do vídeo, para valer em qualquer resolução. */
data class SubtitleStyle(
    val fontId: String = "montserrat_black",
    /** Altura do texto em % da altura do vídeo. */
    val sizePct: Float = 5.2f,
    val color: Int = 0xFFFFFFFF.toInt(),
    /** Cor da palavra que está sendo falada (karaokê). */
    val activeColor: Int = 0xFFFFD43B.toInt(),
    val strokePct: Float = 14f, // % do tamanho da fonte
    val strokeColor: Int = 0xFF000000.toInt(),
    val shadow: Boolean = true,
    val box: SubBox = SubBox.None,
    val boxColor: Int = 0xCC000000.toInt(),
    /** Posição do centro do bloco (0..1): X = horizontal, Y = vertical (0 = topo). */
    val positionX: Float = 0.5f,
    val positionY: Float = 0.78f,
    val maxWordsPerLine: Int = 4,
    val maxLines: Int = 2,
    val uppercase: Boolean = true,
    val animation: SubAnimation = SubAnimation.Karaoke,
    val letterSpacing: Float = 0f,
)

data class SubtitleDoc(
    val words: List<SubWord> = emptyList(),
    val style: SubtitleStyle = SubtitleStyle(),
    val language: String = "auto",
) {
    val isEmpty get() = words.isEmpty()

    /**
     * Agrupa as palavras em legendas (cues): respeita palavras por linha, linhas por
     * legenda, pausas maiores que 0,7 s, pontuação final e quebras manuais.
     */
    fun cues(): List<Cue> {
        val out = mutableListOf<Cue>()
        val max = (style.maxWordsPerLine * style.maxLines).coerceAtLeast(1)
        var cur = mutableListOf<Int>()
        fun flush() {
            if (cur.isNotEmpty()) out += Cue(cur.toList(), words[cur.first()].startMs, words[cur.last()].endMs)
            cur = mutableListOf()
        }
        words.forEachIndexed { i, w ->
            if (cur.isNotEmpty()) {
                val prev = words[cur.last()]
                val gap = w.startMs - prev.endMs
                val endsSentence = prev.text.trimEnd().lastOrNull()?.let { it in ".!?…" } == true
                if (cur.size >= max || gap > 700 || prev.breakAfter || (endsSentence && cur.size >= 2)) flush()
            }
            cur += i
        }
        flush()
        // O bloco aparece um pouco ANTES da primeira palavra (o olho lê antes do ouvido
        // ouvir: é o que dá a sensação de "sincronizado") e some no começo do próximo,
        // ou 0,6 s depois da última palavra.
        val starts = LongArray(out.size)
        for (k in out.indices) {
            val prevLastWord = out.getOrNull(k - 1)?.endMs ?: 0L
            starts[k] = maxOf(prevLastWord, out[k].startMs - CUE_LEAD_MS, 0L)
        }
        return out.mapIndexed { k, c ->
            val next = if (k + 1 < out.size) starts[k + 1] else Long.MAX_VALUE
            c.copy(startMs = starts[k], endMs = minOf(c.endMs + 600, next))
        }
    }

    companion object {
        /** Antecedência com que o bloco aparece antes da 1ª palavra. */
        const val CUE_LEAD_MS = 150L
        /** Antecedência do destaque da palavra falada (compensa a percepção visual). */
        const val WORD_LEAD_MS = 60L
    }

    fun cueAt(ms: Long, cues: List<Cue> = cues()): Cue? = cues.firstOrNull { ms >= it.startMs && ms < it.endMs }

    /** Centro efetivo (x, y) do bloco: posição própria ou a geral. */
    fun cuePosition(cue: Cue): Pair<Float, Float> {
        val w = words[cue.wordIdx.first()]
        return (w.posX ?: style.positionX) to (w.posY ?: style.positionY)
    }
}

/** Uma legenda na tela: índices das palavras em [SubtitleDoc.words]. */
data class Cue(val wordIdx: List<Int>, val startMs: Long, val endMs: Long)

/** Estilos prontos para começar. */
object SubtitlePresets {
    val all = listOf(
        "Viral" to SubtitleStyle(),
        "Impacto" to SubtitleStyle(
            fontId = "anton", sizePct = 7f, activeColor = 0xFFA3E635.toInt(), strokePct = 16f,
            animation = SubAnimation.Pop, maxWordsPerLine = 2, maxLines = 1, positionY = 0.62f,
        ),
        "Palavra única" to SubtitleStyle(
            fontId = "montserrat_black", sizePct = 8f, maxWordsPerLine = 1, maxLines = 1, positionY = 0.5f,
            animation = SubAnimation.Pop, activeColor = 0xFFFFFFFF.toInt(), strokePct = 12f,
        ),
        "Destaque" to SubtitleStyle(
            fontId = "anton", sizePct = 6.4f, box = SubBox.Word, boxColor = 0xFFFF3B5C.toInt(),
            activeColor = 0xFFFFFFFF.toInt(), animation = SubAnimation.Pop, maxWordsPerLine = 3, strokePct = 10f,
        ),
        "Caixa rosa" to SubtitleStyle(
            fontId = "poppins_black", sizePct = 5.6f, box = SubBox.Word, boxColor = 0xFFF472B6.toInt(),
            activeColor = 0xFFFFFFFF.toInt(), animation = SubAnimation.Karaoke, uppercase = false, strokePct = 0f, shadow = false, maxWordsPerLine = 3,
        ),
        "Neon" to SubtitleStyle(
            fontId = "bebas", sizePct = 7.2f, color = 0xFF5CE1E6.toInt(), activeColor = 0xFFF472B6.toInt(),
            strokePct = 0f, shadow = true, animation = SubAnimation.Karaoke, letterSpacing = 0.06f, maxWordsPerLine = 3,
        ),
        "Notícia" to SubtitleStyle(
            fontId = "archivo_black", sizePct = 4.6f, color = 0xFF111111.toInt(), activeColor = 0xFF111111.toInt(),
            strokePct = 0f, shadow = false, box = SubBox.Line, boxColor = 0xFFFFD43B.toInt(),
            animation = SubAnimation.None, maxWordsPerLine = 5, positionY = 0.84f,
        ),
        "Clássico" to SubtitleStyle(
            fontId = "inter", sizePct = 4.2f, uppercase = false, animation = SubAnimation.None,
            strokePct = 0f, box = SubBox.Line, boxColor = 0xB3000000.toInt(), maxWordsPerLine = 7, positionY = 0.86f,
        ),
        "Cinema" to SubtitleStyle(
            fontId = "inter_regular", sizePct = 3.8f, uppercase = false, animation = SubAnimation.None,
            strokePct = 0f, shadow = true, maxWordsPerLine = 8, positionY = 0.9f, letterSpacing = 0.02f,
        ),
        "Documentário" to SubtitleStyle(
            fontId = "dm_serif", sizePct = 4.8f, uppercase = false, animation = SubAnimation.Fade,
            strokePct = 0f, shadow = true, maxWordsPerLine = 6, positionY = 0.86f, activeColor = 0xFFFFFFFF.toInt(),
        ),
        "Minimal" to SubtitleStyle(
            fontId = "poppins_bold", sizePct = 4.4f, uppercase = false, strokePct = 0f, shadow = true,
            animation = SubAnimation.Fade, maxWordsPerLine = 5, activeColor = 0xFFFFFFFF.toInt(),
        ),
        "Suave" to SubtitleStyle(
            fontId = "montserrat_bold", sizePct = 5.4f, uppercase = false, strokePct = 0f, shadow = true,
            animation = SubAnimation.Rise, maxWordsPerLine = 4, activeColor = 0xFFFFD43B.toInt(),
        ),
        "Explosão" to SubtitleStyle(
            fontId = "montserrat_black", sizePct = 6.8f, animation = SubAnimation.Zoom, maxWordsPerLine = 3,
            activeColor = 0xFFFF8A3D.toInt(), strokePct = 16f, positionY = 0.6f,
        ),
        "Digitando" to SubtitleStyle(
            fontId = "plex_mono", sizePct = 4.6f, uppercase = false, strokePct = 0f, shadow = true,
            box = SubBox.Line, boxColor = 0xCC000000.toInt(), animation = SubAnimation.Typewriter,
            maxWordsPerLine = 5, activeColor = 0xFFFFFFFF.toInt(),
        ),
        "Manuscrito" to SubtitleStyle(
            fontId = "marker", sizePct = 6f, uppercase = false, activeColor = 0xFFFF8A3D.toInt(),
            strokePct = 12f, animation = SubAnimation.Pop, maxWordsPerLine = 3,
        ),
        "Gamer" to SubtitleStyle(
            fontId = "lilita", sizePct = 6.6f, color = 0xFFFFFFFF.toInt(), activeColor = 0xFF5CE1E6.toInt(),
            strokeColor = 0xFF2E1065.toInt(), strokePct = 20f, animation = SubAnimation.Pop, maxWordsPerLine = 3,
        ),
        "Quadrinhos" to SubtitleStyle(
            fontId = "bangers", sizePct = 6.6f, color = 0xFFFFFFFF.toInt(), activeColor = 0xFFFFD43B.toInt(),
            strokePct = 18f, animation = SubAnimation.Pop, maxWordsPerLine = 3, letterSpacing = 0.04f,
        ),
        "Condensada" to SubtitleStyle(
            fontId = "oswald", sizePct = 6f, activeColor = 0xFFFF8A3D.toInt(), strokePct = 12f,
            animation = SubAnimation.Karaoke, maxWordsPerLine = 4, letterSpacing = 0.02f,
        ),
    )

    /** Frase de exemplo para as miniaturas dos estilos. */
    fun sample(style: SubtitleStyle): SubtitleDoc {
        val words = listOf("Assim", "fica", "sua", "legenda").mapIndexed { i, w -> SubWord(w, i * 400L, i * 400L + 380) }
        return SubtitleDoc(words, style.copy(positionX = 0.5f, positionY = 0.5f, maxLines = 1, maxWordsPerLine = maxOf(2, style.maxWordsPerLine)))
    }
}
