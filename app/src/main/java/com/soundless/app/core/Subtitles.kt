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
)

enum class SubAnimation(val label: String) {
    None("Nenhuma"),
    Karaoke("Karaokê"),
    Pop("Pop"),
    Reveal("Palavra a palavra"),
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
    /** Posição vertical do centro do bloco (0 = topo, 1 = base). */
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
        // a legenda some no começo da próxima, ou 0,6 s depois da última palavra
        return out.mapIndexed { k, c ->
            val next = out.getOrNull(k + 1)?.startMs ?: Long.MAX_VALUE
            c.copy(endMs = minOf(c.endMs + 600, next))
        }
    }

    fun cueAt(ms: Long, cues: List<Cue> = cues()): Cue? = cues.firstOrNull { ms >= it.startMs && ms < it.endMs }
}

/** Uma legenda na tela: índices das palavras em [SubtitleDoc.words]. */
data class Cue(val wordIdx: List<Int>, val startMs: Long, val endMs: Long)

/** Estilos prontos para começar. */
object SubtitlePresets {
    val all = listOf(
        "Viral" to SubtitleStyle(),
        "Clássico" to SubtitleStyle(
            fontId = "inter", sizePct = 4.2f, uppercase = false, animation = SubAnimation.None,
            strokePct = 0f, box = SubBox.Line, boxColor = 0xB3000000.toInt(), maxWordsPerLine = 7, positionY = 0.86f,
        ),
        "Destaque" to SubtitleStyle(
            fontId = "anton", sizePct = 6.4f, box = SubBox.Word, boxColor = 0xFFFF3B5C.toInt(),
            activeColor = 0xFFFFFFFF.toInt(), animation = SubAnimation.Pop, maxWordsPerLine = 3, strokePct = 10f,
        ),
        "Minimal" to SubtitleStyle(
            fontId = "poppins_bold", sizePct = 4.4f, uppercase = false, strokePct = 0f, shadow = true,
            animation = SubAnimation.Reveal, maxWordsPerLine = 5, activeColor = 0xFFFFFFFF.toInt(),
        ),
        "Quadrinhos" to SubtitleStyle(
            fontId = "bangers", sizePct = 6.6f, color = 0xFFFFFFFF.toInt(), activeColor = 0xFF5CE1E6.toInt(),
            strokePct = 18f, animation = SubAnimation.Pop, maxWordsPerLine = 3, letterSpacing = 0.04f,
        ),
    )
}
