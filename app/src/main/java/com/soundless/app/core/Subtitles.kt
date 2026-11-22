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
    /** Efeito próprio desta palavra (null = efeito geral). */
    val anim: SubAnimation? = null,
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
    /** Pula para uma nova linha depois desta palavra (dentro do mesmo bloco). */
    val lineBreak: Boolean = false,
    /** Alinhamento do bloco que começa nesta palavra: 0 esquerda, 1 centro, 2 direita (null = geral). */
    val align: Int? = null,
    /** Inclinação do bloco que começa nesta palavra, em graus (null = 0). */
    val rotation: Float? = null,
    /** Ênfase medida na fala (volume e duração em relação às vizinhas), 0..1. */
    val prominence: Float = 0f,
)

enum class SubAnimation(val label: String, val detail: String, val group: String) {
    None("Nenhuma", "Bloco inteiro aparece de uma vez", "Básico"),
    Karaoke("Karaokê", "Palavra falada muda de cor", "Destaque"),
    Pop("Pop", "Palavra falada cresce e muda de cor", "Destaque"),
    Flash("Flash", "Palavra falada pisca com a cor de destaque", "Destaque"),
    Highlighter("Marca-texto", "Uma faixa colorida passa atrás das palavras ditas", "Destaque"),
    Underline("Sublinhado", "Linha cresce embaixo da palavra falada", "Destaque"),
    Wave("Onda", "Palavras balançam suavemente", "Destaque"),
    Fade("Fade", "Cada palavra surge suavemente quando é dita", "Entrada"),
    Rise("Subir", "Palavras surgem em fade subindo", "Entrada"),
    Drop("Cair", "Palavras caem de cima para o lugar", "Entrada"),
    Slide("Deslizar", "Palavras entram deslizando da esquerda", "Entrada"),
    Zoom("Zoom", "Palavras surgem crescendo, com mola", "Entrada"),
    Slam("Impacto", "Palavra entra enorme e bate no lugar", "Entrada"),
    Bounce("Quicar", "Palavra cai e quica", "Entrada"),
    Spin("Girar", "Palavra entra girando", "Entrada"),
    Glitch("Glitch", "Palavra entra com tremor digital colorido", "Entrada"),
    Typewriter("Digitando", "Letra por letra, como digitação", "Entrada"),
    Reveal("Palavra a palavra", "Palavras aparecem sem efeito", "Entrada"),
    ;

    /** Estes efeitos escondem as palavras que ainda não foram ditas. */
    val revealsWords get() = group == "Entrada"

    /** Estes efeitos pintam a palavra falada com a cor de destaque. */
    val highlightsActive get() = this in setOf(Karaoke, Pop, Flash, Wave, Fade, Rise, Drop, Slide, Zoom, Slam, Bounce, Spin)
}

enum class SubBox(val label: String, val detail: String) {
    None("Sem", "Só o texto"),
    Line("Linha", "Faixa atrás de cada linha"),
    Pill("Pílula", "Faixa arredondada atrás de cada linha"),
    Word("Palavra", "Caixa colorida só na palavra falada"),
}

/** Maiúsculas/minúsculas do texto exibido. */
enum class TextCase(val label: String) { Normal("Normal"), Upper("MAIÚSCULAS"), Lower("minúsculas") }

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
    /** Texto todo em minúsculas (estilo "quiet"). Tem prioridade sobre [uppercase]. */
    val lowercase: Boolean = false,
    /** Destaca sozinho as palavras-chave (números, valores, palavras de peso). */
    val emphasis: Boolean = false,
    val emphasisColor: Int = 0xFFFFD43B.toInt(),
    val emphasisScale: Float = 1.25f,
    /** Brilho em volta das letras, na cor do texto (estilo neon). */
    val glow: Boolean = false,
    /** Alterna a cor das palavras entre a cor do texto e a cor de destaque. */
    val alternateColors: Boolean = false,
    /** Alinhamento geral das linhas: 0 esquerda, 1 centro, 2 direita. */
    val align: Int = 1,
) {
    val textCase get() = when { lowercase -> TextCase.Lower; uppercase -> TextCase.Upper; else -> TextCase.Normal }
    fun withCase(c: TextCase) = copy(uppercase = c == TextCase.Upper, lowercase = c == TextCase.Lower)
    fun display(text: String) = when (textCase) { TextCase.Upper -> text.uppercase(); TextCase.Lower -> text.lowercase(); TextCase.Normal -> text }
}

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

    fun cueAlign(cue: Cue): Int = words[cue.wordIdx.first()].align ?: style.align
    fun cueRotation(cue: Cue): Float = words[cue.wordIdx.first()].rotation ?: 0f
}

/**
 * Escolhe as palavras-chave de cada bloco para o destaque automático: números e valores
 * primeiro, depois as palavras mais "pesadas" (longas e que não são conectivos).
 */
object Keywords {
    private val stop = setOf(
        // português
        "a", "o", "as", "os", "um", "uma", "uns", "umas", "de", "do", "da", "dos", "das", "em", "no", "na", "nos", "nas",
        "por", "pra", "para", "com", "sem", "que", "e", "ou", "mas", "se", "eu", "tu", "ele", "ela", "nós", "eles", "elas",
        "você", "vocês", "me", "te", "lhe", "nos", "isso", "isto", "aquilo", "esse", "essa", "este", "esta", "aquele",
        "aquela", "meu", "minha", "seu", "sua", "nosso", "nossa", "é", "foi", "ser", "ter", "tem", "está", "estava",
        "então", "quando", "como", "muito", "mais", "menos", "também", "porque", "porquê", "onde", "aqui", "ali", "lá",
        "já", "ainda", "só", "bem", "tipo", "assim", "vai", "vou", "estou", "tá", "né", "sobre", "entre", "depois", "antes",
        "agora", "sempre", "nunca", "todo", "toda", "todos", "todas", "cada", "qual", "quais", "quem", "fazer", "faz",
        // inglês
        "the", "a", "an", "and", "or", "but", "of", "to", "in", "on", "at", "for", "with", "is", "are", "was", "were",
        "be", "it", "this", "that", "you", "your", "we", "they", "i", "my", "so", "just", "like", "really", "very",
        "have", "has", "had", "do", "does", "did", "what", "when", "where", "which", "who", "about", "there", "their",
    )

    fun isStop(raw: String): Boolean {
        val w = raw.lowercase().trim().trim { !it.isLetterOrDigit() }
        return w.isEmpty() || w in stop
    }

    fun score(raw: String): Int {
        val w = raw.lowercase().trim().trim { !it.isLetterOrDigit() && it != '%' && it != '$' }
        if (w.isEmpty() || w in stop) return 0
        if (w.any { it.isDigit() } || "%" in w || "$" in w || w.startsWith("r$")) return 100
        val letters = w.count { it.isLetter() }
        return if (letters >= 6) letters else 0
    }

    /** Índices (em doc.words) destacados em cada bloco: 1 palavra, ou 2 em blocos com 6+ palavras. */
    fun pick(doc: SubtitleDoc, cues: List<Cue>): Set<Int> {
        val out = HashSet<Int>()
        for (c in cues) {
            val n = if (c.wordIdx.size >= 6) 2 else 1
            c.wordIdx.map { it to score(doc.words[it].text) }.filter { it.second > 0 }
                .sortedByDescending { it.second }.take(n).forEach { out += it.first }
        }
        return out
    }
}

/** Uma legenda na tela: índices das palavras em [SubtitleDoc.words]. */
data class Cue(val wordIdx: List<Int>, val startMs: Long, val endMs: Long)

/** Um modelo pronto de legenda. */
data class SubPreset(val name: String, val category: String, val note: String, val style: SubtitleStyle)

/**
 * Modelos prontos, organizados pelo que está em uso em Reels, TikTok e Shorts:
 * palavra a palavra com destaque, minimalismo dinâmico, pílulas/caixas e o estilo
 * "quiet" em minúsculas. Nomes genéricos (sem marcas ou pessoas).
 */
object SubtitlePresets {
    private val white = 0xFFFFFFFF.toInt()
    private val yellow = 0xFFFFD43B.toInt()
    private val butter = 0xFFFFF1B5.toInt()

    val all = listOf(
        // ---- Em alta
        SubPreset("Minimal bold", "Em alta", "Branco, contorno fino, cada palavra surge suave. Sem cores piscando.",
            SubtitleStyle(fontId = "montserrat_bold", sizePct = 5.4f, strokePct = 9f, shadow = true, activeColor = white,
                animation = SubAnimation.Fade, maxWordsPerLine = 3, maxLines = 1, positionY = 0.64f)),
        SubPreset("Palavra-chave", "Em alta", "Palavra a palavra; números e palavras de peso ganham cor e tamanho.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 5.6f, strokePct = 12f, activeColor = white,
                animation = SubAnimation.Reveal, emphasis = true, emphasisColor = yellow, emphasisScale = 1.3f,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f)),
        SubPreset("Pílula", "Em alta", "Frase curta numa pílula branca, palavra falada em vermelho.",
            SubtitleStyle(fontId = "tiktok_sans", sizePct = 4.8f, uppercase = false, color = 0xFF111111.toInt(),
                activeColor = 0xFFE11D48.toInt(), strokePct = 0f, shadow = false, box = SubBox.Pill, boxColor = white,
                animation = SubAnimation.Karaoke, maxWordsPerLine = 4, maxLines = 1, positionY = 0.7f)),
        SubPreset("Nativo", "Em alta", "Fonte TikTok Sans, visual da própria plataforma.",
            SubtitleStyle(fontId = "tiktok_sans", sizePct = 5.2f, uppercase = false, strokePct = 10f, activeColor = yellow,
                animation = SubAnimation.Karaoke, maxWordsPerLine = 4, positionY = 0.68f)),
        SubPreset("Quiet", "Em alta", "Minúsculas, uma linha, amarelo-manteiga. Lifestyle e estética.",
            SubtitleStyle(fontId = "tiktok_sans_medium", sizePct = 4.2f, lowercase = true, uppercase = false, color = butter,
                activeColor = butter, strokePct = 0f, shadow = true, animation = SubAnimation.Fade, maxWordsPerLine = 6, maxLines = 1, positionY = 0.6f)),
        SubPreset("Quiet serif", "Em alta", "Minúsculas em serifa, elegante e calmo.",
            SubtitleStyle(fontId = "garamond", sizePct = 5f, lowercase = true, uppercase = false, color = white, activeColor = white,
                strokePct = 0f, shadow = true, animation = SubAnimation.Fade, maxWordsPerLine = 6, maxLines = 1, positionY = 0.6f)),

        // ---- Destaque
        SubPreset("Karaokê", "Destaque", "Clássico palavra a palavra: a palavra falada fica amarela.",
            SubtitleStyle()),
        SubPreset("Pulo", "Destaque", "Palavras-chave crescem quando são ditas. Motivação e fitness.",
            SubtitleStyle(fontId = "anton", sizePct = 6.4f, strokePct = 14f, activeColor = white, animation = SubAnimation.Pop,
                emphasis = true, emphasisColor = 0xFFA3E635.toInt(), emphasisScale = 1.35f, maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f)),
        SubPreset("Caixa ativa", "Destaque", "Caixa colorida corre pela palavra falada.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 5.6f, box = SubBox.Word, boxColor = 0xFF7C3AED.toInt(),
                activeColor = white, animation = SubAnimation.Pop, maxWordsPerLine = 3, strokePct = 10f)),
        SubPreset("Opinião", "Destaque", "Archivo Black, palavra-chave em vermelho. Hype e opinião.",
            SubtitleStyle(fontId = "archivo_black", sizePct = 5.6f, strokePct = 12f, activeColor = white, animation = SubAnimation.Zoom,
                emphasis = true, emphasisColor = 0xFFEF4444.toInt(), maxWordsPerLine = 3)),
        SubPreset("Palavra única", "Destaque", "Uma palavra por vez, grande, no centro.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 8f, maxWordsPerLine = 1, maxLines = 1, positionY = 0.5f,
                animation = SubAnimation.Pop, activeColor = white, strokePct = 12f, emphasis = true, emphasisColor = yellow, emphasisScale = 1.15f)),
        SubPreset("Esporte", "Destaque", "Bebas Neue condensada, caixa-alta, laranja.",
            SubtitleStyle(fontId = "bebas", sizePct = 7.4f, strokePct = 10f, activeColor = 0xFFFF8A3D.toInt(),
                animation = SubAnimation.Rise, maxWordsPerLine = 3, letterSpacing = 0.04f)),

        // ---- Discreto
        SubPreset("Clássico", "Discreto", "Faixa escura atrás do texto. Entrevistas e tutoriais.",
            SubtitleStyle(fontId = "inter", sizePct = 4.2f, uppercase = false, animation = SubAnimation.None,
                strokePct = 0f, box = SubBox.Line, boxColor = 0xB3000000.toInt(), maxWordsPerLine = 7, positionY = 0.86f)),
        SubPreset("Cinema", "Discreto", "Pequena, embaixo, sem efeitos.",
            SubtitleStyle(fontId = "inter_regular", sizePct = 3.8f, uppercase = false, animation = SubAnimation.None,
                strokePct = 0f, shadow = true, maxWordsPerLine = 8, positionY = 0.9f, letterSpacing = 0.02f)),
        SubPreset("Documentário", "Discreto", "Serifa, palavras surgem em fade.",
            SubtitleStyle(fontId = "dm_serif", sizePct = 4.8f, uppercase = false, animation = SubAnimation.Fade,
                strokePct = 0f, shadow = true, maxWordsPerLine = 6, positionY = 0.86f, activeColor = white)),
        SubPreset("Notícia", "Discreto", "Texto preto em faixa amarela.",
            SubtitleStyle(fontId = "archivo_black", sizePct = 4.6f, color = 0xFF111111.toInt(), activeColor = 0xFF111111.toInt(),
                strokePct = 0f, shadow = false, box = SubBox.Line, boxColor = yellow, animation = SubAnimation.None, maxWordsPerLine = 5, positionY = 0.84f)),
        SubPreset("Digitando", "Discreto", "Letra por letra, para narração calma.",
            SubtitleStyle(fontId = "plex_mono", sizePct = 4.6f, uppercase = false, strokePct = 0f, shadow = true,
                box = SubBox.Line, boxColor = 0xCC000000.toInt(), animation = SubAnimation.Typewriter, maxWordsPerLine = 5, activeColor = white)),

        // ---- Divertido
        SubPreset("Alternado", "Divertido", "Cores alternando palavra a palavra. Clipes curtos e música.",
            SubtitleStyle(fontId = "poppins_black", sizePct = 5.8f, strokePct = 12f, alternateColors = true, activeColor = 0xFF5CE1E6.toInt(),
                animation = SubAnimation.Pop, maxWordsPerLine = 3)),
        SubPreset("Neon", "Divertido", "Brilho na cor do texto. Games e tecnologia.",
            SubtitleStyle(fontId = "bebas", sizePct = 7.2f, color = 0xFF5CE1E6.toInt(), activeColor = 0xFFF472B6.toInt(),
                strokePct = 0f, shadow = false, glow = true, animation = SubAnimation.Karaoke, letterSpacing = 0.06f, maxWordsPerLine = 3)),
        SubPreset("Quadrinhos", "Divertido", "Bangers com contorno grosso.",
            SubtitleStyle(fontId = "bangers", sizePct = 6.6f, activeColor = yellow, strokePct = 18f,
                animation = SubAnimation.Pop, maxWordsPerLine = 3, letterSpacing = 0.04f)),
        SubPreset("Gamer", "Divertido", "Lilita One, contorno roxo.",
            SubtitleStyle(fontId = "lilita", sizePct = 6.6f, activeColor = 0xFF5CE1E6.toInt(), strokeColor = 0xFF2E1065.toInt(),
                strokePct = 20f, animation = SubAnimation.Pop, maxWordsPerLine = 3)),
        SubPreset("Explosão", "Divertido", "Palavras surgem com zoom e mola.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 6.8f, animation = SubAnimation.Zoom, maxWordsPerLine = 3,
                activeColor = 0xFFFF8A3D.toInt(), strokePct = 16f, positionY = 0.6f)),

        // ---- Efeitos
        SubPreset("Marca-texto", "Efeitos", "Faixa amarela passa atrás de cada palavra dita.",
            SubtitleStyle(fontId = "figtree", sizePct = 5f, uppercase = false, color = 0xFF111111.toInt(), activeColor = yellow,
                strokePct = 0f, shadow = false, animation = SubAnimation.Highlighter, maxWordsPerLine = 4, positionY = 0.66f)),
        SubPreset("Sublinhado", "Efeitos", "Linha cresce embaixo da palavra falada.",
            SubtitleStyle(fontId = "hanken", sizePct = 5f, uppercase = false, strokePct = 10f, activeColor = 0xFFFF8A3D.toInt(),
                animation = SubAnimation.Underline, maxWordsPerLine = 4)),
        SubPreset("Onda", "Efeitos", "Palavras balançam em onda. Música e clima leve.",
            SubtitleStyle(fontId = "fredoka", sizePct = 6f, strokePct = 14f, activeColor = 0xFF5CE1E6.toInt(),
                animation = SubAnimation.Wave, maxWordsPerLine = 3)),
        SubPreset("Glitch", "Efeitos", "Entrada com tremor digital ciano e magenta.",
            SubtitleStyle(fontId = "space_grotesk", sizePct = 5.6f, strokePct = 0f, shadow = true, activeColor = 0xFF00E5FF.toInt(),
                animation = SubAnimation.Glitch, maxWordsPerLine = 3)),
        SubPreset("Quicar", "Efeitos", "Cada palavra cai e quica no lugar.",
            SubtitleStyle(fontId = "luckiest", sizePct = 6.4f, strokePct = 16f, activeColor = yellow,
                animation = SubAnimation.Bounce, maxWordsPerLine = 3)),
        SubPreset("Girar", "Efeitos", "Palavras entram girando.",
            SubtitleStyle(fontId = "rubik_black", sizePct = 6f, strokePct = 12f, activeColor = 0xFFF472B6.toInt(),
                animation = SubAnimation.Spin, maxWordsPerLine = 3)),
        SubPreset("Cair", "Efeitos", "Palavras caem de cima.",
            SubtitleStyle(fontId = "league_spartan", sizePct = 6f, strokePct = 12f, activeColor = 0xFFA3E635.toInt(),
                animation = SubAnimation.Drop, maxWordsPerLine = 3)),
        SubPreset("Deslizar", "Efeitos", "Palavras entram deslizando da esquerda.",
            SubtitleStyle(fontId = "sora", sizePct = 5.4f, strokePct = 10f, activeColor = yellow, align = 0,
                animation = SubAnimation.Slide, maxWordsPerLine = 4, positionX = 0.45f)),
        SubPreset("Impacto total", "Efeitos", "Cada palavra entra enorme e bate no lugar.",
            SubtitleStyle(fontId = "anybody", sizePct = 6.6f, strokePct = 14f, activeColor = 0xFFEF4444.toInt(),
                animation = SubAnimation.Slam, maxWordsPerLine = 2, maxLines = 1, positionY = 0.55f)),
        SubPreset("Flash", "Efeitos", "Palavra falada pisca em cor viva.",
            SubtitleStyle(fontId = "onest", sizePct = 5.6f, strokePct = 12f, activeColor = 0xFF22C55E.toInt(),
                animation = SubAnimation.Flash, maxWordsPerLine = 3)),

        // ---- Temático
        SubPreset("Luxo", "Temático", "Cinzel dourada, elegante e espaçada.",
            SubtitleStyle(fontId = "cinzel", sizePct = 4.8f, color = 0xFFE8C66A.toInt(), activeColor = white, strokePct = 0f,
                shadow = true, animation = SubAnimation.Fade, letterSpacing = 0.08f, maxWordsPerLine = 4)),
        SubPreset("Revista", "Temático", "Serifa editorial em itálico.",
            SubtitleStyle(fontId = "playfair_italic", sizePct = 6f, uppercase = false, strokePct = 0f, shadow = true,
                activeColor = butter, animation = SubAnimation.Rise, maxWordsPerLine = 3)),
        SubPreset("Romântico", "Temático", "Caligrafia fina e delicada.",
            SubtitleStyle(fontId = "great_vibes", sizePct = 7f, uppercase = false, strokePct = 0f, shadow = true,
                activeColor = 0xFFF9A8D4.toInt(), animation = SubAnimation.Fade, maxWordsPerLine = 4)),
        SubPreset("Caderno", "Temático", "Letra de mão simpática, para tutoriais e vlogs.",
            SubtitleStyle(fontId = "patrick", sizePct = 6f, uppercase = false, strokePct = 10f, strokeColor = 0xFF1E3A8A.toInt(),
                activeColor = yellow, animation = SubAnimation.Karaoke, maxWordsPerLine = 4)),
        SubPreset("Pôster", "Temático", "Altíssima e fina, estilo cartaz.",
            SubtitleStyle(fontId = "six_caps", sizePct = 10f, strokePct = 6f, activeColor = yellow,
                animation = SubAnimation.Pop, maxWordsPerLine = 3, letterSpacing = 0.04f)),
        SubPreset("Arcade", "Temático", "Pixel de videogame antigo.",
            SubtitleStyle(fontId = "press_start", sizePct = 3.6f, strokePct = 18f, activeColor = 0xFF22C55E.toInt(),
                animation = SubAnimation.Typewriter, maxWordsPerLine = 3)),
        SubPreset("Terminal", "Temático", "Texto verde de terminal, letra a letra.",
            SubtitleStyle(fontId = "vt323", sizePct = 6.2f, uppercase = false, color = 0xFF22C55E.toInt(), activeColor = 0xFF86EFAC.toInt(),
                strokePct = 0f, shadow = false, glow = true, box = SubBox.Line, boxColor = 0xE6000000.toInt(),
                animation = SubAnimation.Typewriter, maxWordsPerLine = 5)),
        SubPreset("Faroeste", "Temático", "Rye com contorno marrom.",
            SubtitleStyle(fontId = "rye", sizePct = 5.4f, color = 0xFFFDE68A.toInt(), activeColor = white, strokeColor = 0xFF451A03.toInt(),
                strokePct = 16f, animation = SubAnimation.Drop, maxWordsPerLine = 3)),
        SubPreset("Anos 70", "Temático", "Display retrô arredondada em laranja.",
            SubtitleStyle(fontId = "shrikhand", sizePct = 6f, uppercase = false, color = 0xFFFF8A3D.toInt(), activeColor = yellow,
                strokePct = 14f, strokeColor = 0xFF451A03.toInt(), animation = SubAnimation.Bounce, maxWordsPerLine = 3)),
        SubPreset("Bolhas", "Temático", "Letras infladas, divertidas.",
            SubtitleStyle(fontId = "rubik_bubbles", sizePct = 6.4f, color = 0xFFF472B6.toInt(), activeColor = white,
                strokePct = 0f, shadow = true, animation = SubAnimation.Zoom, maxWordsPerLine = 3)),
        SubPreset("Terror", "Temático", "Creepster vermelha escorrendo.",
            SubtitleStyle(fontId = "creepster", sizePct = 6.8f, color = 0xFFDC2626.toInt(), activeColor = white,
                strokePct = 10f, animation = SubAnimation.Glitch, maxWordsPerLine = 3)),
        SubPreset("Grotesk", "Temático", "Bricolage Grotesque, moderna e com personalidade.",
            SubtitleStyle(fontId = "bricolage", sizePct = 5.6f, uppercase = false, strokePct = 10f, activeColor = 0xFFA78BFA.toInt(),
                animation = SubAnimation.Rise, maxWordsPerLine = 3)),
        SubPreset("Fraunces", "Temático", "Serifa macia e calorosa, ótima para receitas e lifestyle.",
            SubtitleStyle(fontId = "fraunces", sizePct = 5.6f, uppercase = false, color = butter, activeColor = white,
                strokePct = 0f, shadow = true, animation = SubAnimation.Fade, maxWordsPerLine = 4)),
        SubPreset("Pincel", "Temático", "Pincelada à mão, energia de esporte e motivação.",
            SubtitleStyle(fontId = "kaushan", sizePct = 6.4f, uppercase = false, strokePct = 12f, activeColor = 0xFFFF8A3D.toInt(),
                animation = SubAnimation.Slam, maxWordsPerLine = 3)),
    )

    val categories get() = all.map { it.category }.distinct()

    /** Frase de exemplo para as miniaturas dos estilos. */
    fun sample(style: SubtitleStyle): SubtitleDoc {
        val words = listOf("Assim", "fica", "sua", "legenda").mapIndexed { i, w -> SubWord(w, i * 400L, i * 400L + 380) }
        return SubtitleDoc(words, style.copy(positionX = 0.5f, positionY = 0.5f, maxLines = 1, maxWordsPerLine = maxOf(2, style.maxWordsPerLine)))
    }
}
