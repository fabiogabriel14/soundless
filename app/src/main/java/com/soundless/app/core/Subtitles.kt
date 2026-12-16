package com.soundless.app.core

import kotlin.math.max

private typealias TR = SubTransition
private typealias AN = SubAnimation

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
    /** Esta palavra passa por trás da pessoa (null = segue a legenda). */
    val behind: Boolean? = null,
    /** Deslocamento livre da palavra na tela (fração da largura/altura do vídeo). */
    val dx: Float? = null,
    val dy: Float? = null,
    /** Palavra de destaque (a aparência vem do modelo/tema escolhido). */
    val accent: Boolean? = null,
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
    /** Mantém esta palavra e a próxima na MESMA legenda (o usuário juntou). */
    val joinNext: Boolean = false,
    /** Aparece junto com a palavra anterior (mesmo instante), em vez de na hora dela. */
    val withPrev: Boolean = false,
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
    /** Profundidade 3D própria desta legenda (só na primeira palavra); null = a geral. */
    val depth: Float? = null,
    /** Ênfase medida na fala (volume e duração em relação às vizinhas), 0..1. */
    val prominence: Float = 0f,
    /** Emoji mostrado acima da palavra quando ela é dita. */
    val emoji: String? = null,
    /** Transições próprias do BLOCO que começa nesta palavra (null = geral). */
    val cueIn: SubTransition? = null,
    val cueOut: SubTransition? = null,
    /** Efeito das palavras do BLOCO que começa nesta palavra (null = geral). */
    val cueAnim: SubAnimation? = null,
)

/** Uma frase com tempo (tradução no modo bilíngue). */
data class SubLine(val text: String, val startMs: Long, val endMs: Long)

/** Título de gancho: texto grande nos primeiros segundos do vídeo. */
data class HookTitle(
    val text: String,
    val styleId: String = "faixa",
    val durationMs: Long = 3000,
    /** Centro vertical (0 = topo). */
    val positionY: Float = 0.2f,
    /** Passa por trás da pessoa (recorte da pessoa por cima do título). */
    val behind: Boolean = false,
    /** Quando aparece (ms do vídeo final). */
    val startMs: Long = 0,
    /** Animação de entrada; [HookIn.Style] = a do próprio estilo. */
    val inAnim: HookIn = HookIn.Style,
    val outAnim: HookOut = HookOut.Fade,
    /** Imagem (PNG de logo) guardada no app; com texto, fica acima dele. */
    val image: String? = null,
    /** Largura da imagem em fração da largura do vídeo. */
    val imageScale: Float = 0.4f,
) {
    val visible get() = text.isNotBlank() || image != null
    val endMs get() = startMs + durationMs
}

/** Entrada do título. */
enum class HookIn(val label: String) {
    Style("Do estilo"), Fade("Surgir"), Pop("Pop"), ZoomIn("Zoom"), SlideLeft("Da esquerda"), SlideRight("Da direita"),
    Rise("Subir"), Drop("Cair"), Spin("Girar"),
}

/** Saída do título. */
enum class HookOut(val label: String) {
    Fade("Sumir"), Shrink("Encolher"), Grow("Crescer e sumir"), SlideLeft("Para a esquerda"), SlideRight("Para a direita"),
    Up("Subir"), Down("Descer"), Cut("Corte seco"),
}

enum class SubAnimation(val label: String, val detail: String, val group: String) {
    None("Nenhuma", "Bloco inteiro aparece de uma vez", "Básico"),
    // ---- destaque da palavra falada
    Karaoke("Karaokê", "Palavra falada muda de cor", "Destaque"),
    Pop("Pop", "Palavra falada cresce e muda de cor", "Destaque"),
    Flash("Flash", "Palavra falada pisca com a cor de destaque", "Destaque"),
    Fill("Preencher", "A cor enche a palavra da esquerda para a direita enquanto ela é dita", "Destaque"),
    BoxPop("Caixa pula", "Uma caixa colorida salta atrás da palavra falada", "Destaque"),
    Glow("Acender", "Palavra falada acende com brilho na cor de destaque", "Destaque"),
    Lift("Levantar", "Palavra falada sobe um pouco e cresce", "Destaque"),
    Jelly("Gelatina", "Palavra falada estica e volta como gelatina", "Destaque"),
    Shake("Vibrar", "Palavra falada treme de energia", "Destaque"),
    Focus("Foco", "Só a palavra falada fica acesa; as outras ficam apagadas", "Destaque"),
    Highlighter("Marca-texto", "Uma faixa colorida passa atrás das palavras ditas", "Destaque"),
    Underline("Sublinhado", "Linha cresce embaixo da palavra falada", "Destaque"),
    Wave("Onda", "Palavras balançam suavemente", "Destaque"),
    // ---- movimento contínuo
    Drift("Flutuar", "Palavras flutuam devagar, cada uma no seu ritmo", "Contínuo"),
    Pulse("Pulsar", "O bloco pulsa como batida", "Contínuo"),
    NeonPulse("Neon pulsante", "Brilho neon que pulsa e falha de leve", "Contínuo"),
    Jitter("Agitado", "Tremor leve e constante, estilo caótico", "Contínuo"),
    // ---- entrada de cada palavra
    Fade("Fade", "Cada palavra surge suavemente quando é dita", "Entrada"),
    Rise("Subir", "Palavras surgem em fade subindo", "Entrada"),
    Drop("Cair", "Palavras caem de cima para o lugar", "Entrada"),
    Slide("Da esquerda", "Palavras entram deslizando da esquerda", "Entrada"),
    SlideRight("Da direita", "Palavras entram deslizando da direita", "Entrada"),
    SlideUp("Mola", "Palavras sobem rápido de baixo, com mola", "Entrada"),
    Zoom("Zoom", "Palavras surgem crescendo, com mola", "Entrada"),
    Slam("Impacto", "Palavra entra enorme e bate no lugar", "Entrada"),
    Bounce("Quicar", "Palavra cai e quica", "Entrada"),
    Spin("Girar", "Palavra entra girando", "Entrada"),
    Roll("Rolar", "Palavra rola de lado até o lugar", "Entrada"),
    BlurIn("Desfoque", "Palavra surge saindo do desfoque", "Entrada"),
    FlipUp("Virar 3D", "Palavra gira em 3D de baixo para cima", "Entrada"),
    FlipCard("Cartão 3D", "Palavra vira como uma carta", "Entrada"),
    MaskUp("Máscara", "Palavra sobe por trás de uma linha invisível", "Entrada"),
    Wipe("Cortina", "Palavra é revelada da esquerda para a direita", "Entrada"),
    Elastic("Elástico", "Palavra estica e volta como elástico", "Entrada"),
    Stretch("Esticar", "Palavra nasce esticada na vertical e se ajusta", "Entrada"),
    Swing("Pêndulo", "Palavra entra balançando, presa pelo topo", "Entrada"),
    Unfold("Desdobrar", "Abre em 3D, de cima para baixo", "Entrada"),
    Door("Porta 3D", "Gira como uma porta e para de frente", "Entrada"),
    ZoomOut("Aproximar", "Vem de perto da câmera, desfocada, e assenta", "Entrada"),
    Drop3D("Queda 3D", "Cai de cima girando em perspectiva", "Entrada"),
    Circle("Circulado", "Um traço à mão circula a palavra", "Entrada"),
    Strike("Riscado", "Uma linha vermelha risca a palavra", "Entrada"),
    Echo("Eco", "Palavra com um reflexo desfocado acima, que respira", "Entrada"),
    Rebound("Rebote", "Quica com brilho até assentar", "Entrada"),
    Flicker("Lâmpada", "Palavra acende piscando como letreiro", "Entrada"),
    Glitch("Glitch", "Palavra entra com tremor digital colorido", "Entrada"),
    Scramble("Embaralhar", "Letras embaralhadas até formar a palavra", "Entrada"),
    Cascade("Cascata", "Letras sobem uma a uma", "Entrada"),
    LetterPop("Letras pop", "Cada letra estoura em sequência", "Entrada"),
    Tracking("Espaçar", "Letras chegam afastadas e se juntam", "Entrada"),
    LetterFlip("Letras 3D", "Cada letra vira em perspectiva, uma depois da outra", "Entrada"),
    LetterSlam("Letras batem", "Cada letra cai grande e bate no lugar", "Entrada"),
    LetterWave("Onda de letras", "As letras sobem girando em onda até alinhar", "Entrada"),
    Assemble("Montar", "Letras espalhadas voam e se juntam na palavra", "Entrada"),
    LetterFly("Letras voando", "Cada letra sobe desfocada e fica nítida", "Entrada"),
    Split("Partir", "A palavra chega em duas metades que se encaixam", "Entrada"),
    Typewriter("Digitando", "Letra por letra, como digitação", "Entrada"),
    Reveal("Palavra a palavra", "Palavras aparecem no tempo da fala", "Entrada"),
    Ghost("Aparição", "A frase aparece apagada e cada palavra acende ao ser dita", "Entrada"),
    ;

    /** Estes efeitos escondem as palavras que ainda não foram ditas. */
    val revealsWords get() = group == "Entrada" && this != Ghost

    /** Estes efeitos pintam a palavra falada com a cor de destaque. */
    val highlightsActive get() = this !in setOf(None, Highlighter, Underline, Fill, BoxPop, Typewriter, Reveal, Scramble, Glitch, Flicker, Jitter, NeonPulse, Ghost)

    companion object {
        /** Efeitos de entrada que combinam entre si, usados no modo "cada legenda um efeito". */
        val varied = listOf(Rise, Zoom, BlurIn, Slide, FlipUp, Bounce, MaskUp, SlideRight, Elastic, Cascade, Drop, FlipCard, Stretch, LetterPop, Swing, Wipe, Roll, Tracking, Slam, Spin)
    }
}

/**
 * Transição do BLOCO inteiro (a legenda) ao entrar e ao sair da tela. Combina com o
 * efeito das palavras: o bloco entra de um jeito e cada palavra ainda tem o seu.
 */
enum class SubTransition(val label: String, val detail: String) {
    None("Nenhuma", "A legenda aparece e some direto"),
    Fade("Fade", "Surge e some suavemente"),
    Up("Subir", "Entra subindo de baixo"),
    Down("Descer", "Entra descendo de cima"),
    Left("Da esquerda", "Desliza da esquerda"),
    Right("Da direita", "Desliza da direita"),
    Pop("Pop", "Estoura do pequeno, com mola"),
    ZoomIn("Zoom", "Cresce suavemente até o tamanho"),
    ZoomOut("Aproximar", "Vem grande e encolhe até o lugar"),
    Blur("Desfoque", "Sai do desfoque"),
    FlipX("Virar 3D", "Gira em 3D no eixo horizontal"),
    FlipY("Cartão 3D", "Vira como uma carta"),
    Swing("Pêndulo", "Balança presa pelo topo"),
    Wipe("Cortina", "Revelada da esquerda para a direita"),
    Rise("Máscara", "Sobe por trás de uma linha invisível"),
    Spin("Girar", "Entra girando"),
    Bounce("Quicar", "Cai e quica"),
    Elastic("Elástico", "Estica e volta"),
    Stretch("Esticar", "Nasce esticada e se ajusta"),
    Glitch("Glitch", "Tremor digital com cores separadas"),
    ;

    companion object {
        /** Ordem do modo "entrada diferente em cada legenda": vizinhas nunca se repetem. */
        val varied = listOf(Pop, Left, Blur, FlipX, Up, ZoomOut, Right, Bounce, Wipe, Elastic, FlipY, Down, Swing, ZoomIn, Rise, Stretch, Spin, Glitch)

        /** Saída que combina com cada entrada (no modo variado). */
        fun exitFor(t: SubTransition) = when (t) {
            Left -> Right; Right -> Left; Up -> Up; Down -> Down; Glitch -> Glitch; FlipX -> FlipX; FlipY -> FlipY
            Blur -> Blur; ZoomOut, ZoomIn, Pop, Elastic, Stretch -> ZoomIn; else -> Fade
        }
    }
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
    /** Linhas escalonadas e encavaladas (uma puxada para a esquerda, a outra para a direita). */
    val stagger: Boolean = false,
    /** Alterna a cor das palavras entre a cor do texto e a cor de destaque. */
    val alternateColors: Boolean = false,
    /** Alinhamento geral das linhas: 0 esquerda, 1 centro, 2 direita. */
    val align: Int = 1,
    /** Transição de cada legenda ao entrar e sair. */
    val transIn: SubTransition = SubTransition.Pop,
    val transOut: SubTransition = SubTransition.Fade,
    val transMs: Int = 280,
    /** Cada legenda entra com uma transição diferente. */
    val varyIn: Boolean = false,
    /** Cada legenda usa um efeito de palavra diferente. */
    val varyWords: Boolean = false,
    /** Degradê vertical: cor do texto em cima, esta embaixo (null = cor sólida). */
    val gradientColor: Int? = null,
    /** Profundidade 3D / sombra dura, em % do tamanho da letra (0 = sem). */
    val depthPct: Float = 0f,
    val depthColor: Int = 0xFF000000.toInt(),
    /** Inclinação geral das legendas (graus); cada legenda pode ter a sua. */
    val rotation: Float = 0f,
    /** Segundo contorno por fora do primeiro (efeito adesivo), em % da letra. */
    val outline2Pct: Float = 0f,
    val outline2Color: Int = 0xFFFFFFFF.toInt(),
    /** Som quando cada legenda entra. */
    val sfx: SubSfx = SubSfx.None,
    val sfxDb: Float = -16f,
    /** Som em toda legenda (false = só nos momentos de destaque). */
    val sfxEvery: Boolean = false,
    /** As legendas passam por trás da pessoa. */
    val behind: Boolean = false,
    /**
     * Parede 3D: cada legenda fica "colada" no cenário (segue o movimento da câmera,
     * medido no aparelho) e inclinada em perspectiva, como se estivesse na parede.
     */
    val wall3d: Boolean = false,
    /** Inclinação da parede (graus; negativo = parede à esquerda). */
    val wallAngle: Float = -24f,
    /**
     * Aparência das palavras de destaque. Quais palavras são destaque fica nas palavras
     * (lista única); como elas aparecem vem daqui, do modelo ou tema escolhido. Assim, trocar
     * de modelo troca o visual inteiro e a cor do destaque é uma só.
     */
    val accentFont: String? = null,
    /** null = [emphasisColor]. */
    val accentColor: Int? = null,
    /** Segunda cor, alternando entre os destaques (temas com duas cores). */
    val accentColor2: Int? = null,
    val accentScale: Float = 1.25f,
    val accentAnim: SubAnimation? = null,
    /** true = maiúsculas, false = minúsculas, null = como o texto. */
    val accentUpper: Boolean? = null,
    val accentBehind: Boolean = false,
    /** Sombra projetada na parede (Parede 3D). */
    val wallShadow: Boolean = true,
    /**
     * Letreiro: as linhas se sobrepõem (em % da altura da linha menor). A linha do destaque
     * é desenhada primeiro, atrás; a frase cruza por cima dela.
     */
    val overlapPct: Float = 0f,
    /** Destaque só com contorno (letra vazada), como camada de fundo. */
    val accentHollow: Boolean = false,
    /** Inclinação só do destaque (graus). */
    val accentTilt: Float = 0f,
    /** Elemento gráfico do destaque: plate, frame, brush, stamp, tape, cursor, rule (null = nenhum). */
    val accentDeco: String? = null,
    /** Cor do elemento gráfico (null = cor do destaque). */
    val decoColor: Int? = null,
    /** Saída coreografada: as palavras saem uma depois da outra em vez do bloco inteiro. */
    val wordExit: Boolean = false,
    /** Como cada palavra sai: 1 cai, 2 voa para cima, 3 encolhe, 4 dissolve, 5 desliza, 6 espalha. */
    val exitStyle: Int = 1,
    /** Movimento do destaque depois de assentado: 0 parado, 1 flutua, 2 pulsa, 3 treme, 4 balança. */
    val accentLoop: Int = 0,
    /** Modelo escolhido (para marcar o card). */
    val templateId: String? = null,
) {
    val accentMain get() = accentColor ?: emphasisColor
    val textCase get() = when { lowercase -> TextCase.Lower; uppercase -> TextCase.Upper; else -> TextCase.Normal }
    fun withCase(c: TextCase) = copy(uppercase = c == TextCase.Upper, lowercase = c == TextCase.Lower)
    fun display(text: String) = when (textCase) { TextCase.Upper -> text.uppercase(); TextCase.Lower -> text.lowercase(); TextCase.Normal -> text }
}

data class SubtitleDoc(
    val words: List<SubWord> = emptyList(),
    val style: SubtitleStyle = SubtitleStyle(),
    val language: String = "auto",
    /** Tradução em inglês por frase (modo bilíngue). */
    val translation: List<SubLine> = emptyList(),
    /** Trechos com voz sem palavra reconhecida (provável "é…", "hum…"). */
    val vocalizations: List<LongRange> = emptyList(),
    val hook: HookTitle? = null,
    /** Palavras no idioma original (antes de "Trocar" o idioma): retraduzir sempre parte delas. */
    val sourceWords: List<SubWord> = emptyList(),
    val sourceLanguage: String? = null,
    /** Áudio que gerou as legendas: "original", "tratado" ou "voz" (separada da música). */
    val audioSource: String? = null,
    /** Sons colocados à mão (whoosh, impacto...), cada um no lugar e com a duração escolhidos. */
    val sounds: List<SubSound> = emptyList(),
) {
    val isEmpty get() = words.isEmpty() && hook == null

    /** Intervalo da fala de um bloco (da 1ª à última palavra). */
    fun speechOf(cue: Cue): LongRange = words[cue.wordIdx.first()].startMs..words[cue.wordIdx.last()].endMs

    /**
     * Tradução mostrada junto com o bloco: a que mais se sobrepõe à fala dele. Assim a
     * tradução nunca "vaza" para o bloco vizinho.
     */
    fun translationIndexFor(cue: Cue): Int? {
        if (translation.isEmpty()) return null
        val sp = speechOf(cue)
        var best = -1
        var bestOv = 0L
        translation.forEachIndexed { i, l ->
            val ov = minOf(sp.last, l.endMs) - maxOf(sp.first, l.startMs)
            if (ov > bestOv) { bestOv = ov; best = i }
        }
        return best.takeIf { it >= 0 }
    }

    /** Blocos (índices em [cues]) em que cada tradução aparece. */
    fun translationCues(cues: List<Cue> = cues()): Map<Int, List<Int>> {
        val out = HashMap<Int, MutableList<Int>>()
        cues.forEachIndexed { k, c -> translationIndexFor(c)?.let { out.getOrPut(it) { mutableListOf() } += k } }
        return out
    }

    /** Sem as palavras que caem em trechos cortados do vídeo. */
    fun without(removed: List<LongRange>): SubtitleDoc {
        if (removed.isEmpty()) return this
        return copy(
            words = words.filter { w -> val mid = (w.startMs + w.endMs) / 2; removed.none { mid in it } },
            sounds = sounds.filter { s -> removed.none { s.atMs in it } },
        )
    }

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
                val joined = prev.joinNext && !prev.breakAfter && gap <= 2500
                if (!joined && (cur.size >= max || gap > 700 || prev.breakAfter || (endsSentence && cur.size >= 2))) flush()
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
    fun cueRotation(cue: Cue): Float = words[cue.wordIdx.first()].rotation ?: style.rotation
    fun cueDepth(cue: Cue): Float = words[cue.wordIdx.first()].depth ?: style.depthPct

    /**
     * Mesma legenda adaptada a outro formato de vídeo: o tamanho acompanha a largura
     * (com limite) e, ao virar paisagem, a legenda desce para a faixa de baixo.
     */
    fun forAspect(fromAspect: Float, toAspect: Float): SubtitleDoc {
        if (fromAspect <= 0f || toAspect <= 0f || kotlin.math.abs(fromAspect - toAspect) < 0.01f) return this
        val k = kotlin.math.sqrt(toAspect / fromAspect).coerceIn(0.7f, 1.6f)
        var st = style.copy(sizePct = (style.sizePct * k).coerceIn(2f, 14f))
        if (toAspect > 1.05f && fromAspect < 1f) st = st.copy(positionY = maxOf(st.positionY, 0.8f))
        if (toAspect < 1f && fromAspect > 1.05f) st = st.copy(positionY = minOf(st.positionY, 0.72f))
        return copy(style = st)
    }

    /** Alguma legenda (ou palavra) passa por trás da pessoa. */
    val anyBehind: Boolean get() = style.behind || words.any { it.style.behind == true }

    /** Transição de entrada do bloco [ci] da lista de blocos. */
    fun cueTransIn(cue: Cue, ci: Int): SubTransition =
        words[cue.wordIdx.first()].cueIn ?: if (style.varyIn) SubTransition.varied[ci.mod(SubTransition.varied.size)] else style.transIn

    fun cueTransOut(cue: Cue, ci: Int): SubTransition {
        val w = words[cue.wordIdx.first()]
        w.cueOut?.let { return it }
        if (w.cueIn != null && style.transOut != SubTransition.None) return SubTransition.exitFor(w.cueIn)
        return if (style.varyIn && style.transOut != SubTransition.None) SubTransition.exitFor(cueTransIn(cue, ci)) else style.transOut
    }

    /** Efeito das palavras do bloco (antes do efeito próprio de cada palavra). */
    fun cueWordAnim(cue: Cue, ci: Int): SubAnimation =
        words[cue.wordIdx.first()].cueAnim ?: if (style.varyWords) SubAnimation.varied[(ci * 7).mod(SubAnimation.varied.size)] else style.animation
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

    /** Palavras que costumam carregar a mensagem (promessa, alerta, contraste). */
    private val power = setOf(
        "nunca", "sempre", "tudo", "nada", "ninguém", "todos", "grátis", "gratuito", "segredo", "secreto", "erro", "erros",
        "melhor", "pior", "maior", "menor", "rápido", "fácil", "simples", "difícil", "importante", "atenção", "cuidado",
        "proibido", "incrível", "absurdo", "dinheiro", "lucro", "resultado", "resultados", "verdade", "mentira", "agora",
        "hoje", "nunca", "jamais", "único", "única", "primeiro", "último", "chave", "perigo", "problema", "solução", "milhão",
        "milhões", "mil", "bilhão", "dobro", "metade", "zero", "sim", "não",
        "never", "always", "everything", "nothing", "free", "secret", "mistake", "best", "worst", "biggest", "fast", "easy",
        "simple", "important", "money", "truth", "now", "today", "only", "first", "last", "key", "million", "billion", "zero",
    )
    private val numberWords = setOf(
        "um", "dois", "três", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez", "cem", "cento", "mil", "milhão",
        "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "hundred", "thousand",
    )

    private fun clean(raw: String) = raw.lowercase().trim().trim { !it.isLetterOrDigit() && it != '%' && it != '$' }

    fun isStop(raw: String): Boolean {
        val w = clean(raw).trim { !it.isLetterOrDigit() }
        return w.isEmpty() || (w in stop && w !in power)
    }

    /** Peso da palavra só pelo texto (0 = nunca destacar). */
    fun score(raw: String): Int {
        val w = clean(raw)
        if (w.isEmpty() || (w in stop && w !in power)) return 0
        if (w.any { it.isDigit() } || "%" in w || "$" in w || w.startsWith("r$")) return 100
        if (w in numberWords) return 70
        if (w in power) return 60
        val letters = w.count { it.isLetter() }
        return if (letters >= 6) letters else 0
    }

    /**
     * Peso no contexto: soma o texto, nomes próprios (maiúscula no meio da frase), exclamação
     * e a ênfase medida na fala (volume/duração).
     */
    fun scoreAt(doc: SubtitleDoc, i: Int): Float {
        val w = doc.words[i]
        var s = score(w.text).toFloat()
        val t = w.text.trim()
        val prev = doc.words.getOrNull(i - 1)?.text?.trim()
        val sentenceStart = prev == null || prev.lastOrNull()?.let { it in ".!?…" } == true
        if (!sentenceStart && t.firstOrNull()?.isUpperCase() == true && t.length >= 3 && !isStop(t)) s = max(s, 65f)
        if (s <= 0f && w.prominence < 0.7f) return 0f
        if (t.endsWith("!")) s += 15f
        s += w.prominence * 40f
        return s
    }

    /** Índices (em doc.words) destacados em cada bloco: 1 palavra, ou 2 em blocos com 6+ palavras (nunca vizinhas). */
    fun pick(doc: SubtitleDoc, cues: List<Cue>): Set<Int> {
        val out = HashSet<Int>()
        for (c in cues) {
            val n = if (c.wordIdx.size >= 6) 2 else 1
            val ranked = c.wordIdx.map { it to scoreAt(doc, it) }.filter { it.second >= 6f }.sortedByDescending { it.second }
            val chosen = mutableListOf<Int>()
            for ((i, _) in ranked) {
                if (chosen.size >= n) break
                if (chosen.any { kotlin.math.abs(it - i) <= 1 }) continue
                chosen += i
            }
            out += chosen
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
    private val pink = 0xFFF472B6.toInt()
    private val cyan = 0xFF5CE1E6.toInt()
    private val green = 0xFF22C55E.toInt()
    private val lime = 0xFFA3E635.toInt()
    private val red = 0xFFEF4444.toInt()
    private val orange = 0xFFFB923C.toInt()
    private val purple = 0xFFA78BFA.toInt()
    private val black = 0xFF000000.toInt()
    private val ink = 0xFF111111.toInt()

    /** Novos modelos: cada um com entrada, saída e efeito de palavra próprios. */
    private val fresh = listOf(
        // ---- Virais: os pacotes mais copiados dos Reels/TikTok (nomes genéricos)
        SubPreset("Empreendedor", "Virais", "Caixa-alta pesada, 2 palavras, amarelo na falada e entrada em pop.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 6f, strokePct = 15f, activeColor = yellow, animation = AN.Pop,
                emphasis = true, emphasisColor = green, emphasisScale = 1.25f, maxWordsPerLine = 2, maxLines = 2, positionY = 0.64f,
                transIn = TR.Pop, transOut = TR.None, transMs = 200)),
        SubPreset("Empreendedor 2", "Virais", "Mesma pegada com caixa verde saltando na palavra dita.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 5.8f, strokePct = 12f, activeColor = green, animation = AN.BoxPop,
                maxWordsPerLine = 3, maxLines = 1, positionY = 0.66f, transIn = TR.ZoomOut, transOut = TR.None, transMs = 220)),
        SubPreset("Desafio", "Virais", "Letras de desenho, contorno grosso e 3D. Cada palavra quica.",
            SubtitleStyle(fontId = "luckiest", sizePct = 6.4f, strokePct = 18f, activeColor = yellow, animation = AN.Bounce,
                alternateColors = false, depthPct = 9f, depthColor = black, maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f,
                transIn = TR.Bounce, transOut = TR.ZoomIn)),
        SubPreset("Desafio cores", "Virais", "Palavras alternando amarelo e verde, com estouro letra a letra.",
            SubtitleStyle(fontId = "luckiest", sizePct = 6.2f, strokePct = 16f, color = yellow, activeColor = lime, animation = AN.LetterPop,
                alternateColors = true, depthPct = 7f, maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.Pop, transOut = TR.Fade)),
        SubPreset("Produtivo", "Virais", "Limpo e amigável, minúsculas, sobe suave. Educação e estudo.",
            SubtitleStyle(fontId = "inter", sizePct = 4.8f, uppercase = false, strokePct = 0f, shadow = true, activeColor = cyan,
                animation = AN.Rise, maxWordsPerLine = 4, maxLines = 2, positionY = 0.7f, transIn = TR.Up, transOut = TR.Fade)),
        SubPreset("Minimal luxo", "Virais", "Só branco, sem cor piscando: elegância de marca premium.",
            SubtitleStyle(fontId = "montserrat_bold", sizePct = 4.4f, strokePct = 0f, shadow = true, activeColor = white, letterSpacing = 0.06f,
                animation = AN.BlurIn, maxWordsPerLine = 4, maxLines = 1, positionY = 0.72f, transIn = TR.Blur, transOut = TR.Blur, transMs = 380)),
        SubPreset("Brilho suave", "Virais", "Texto branco com halo; a palavra falada acende em rosa.",
            SubtitleStyle(fontId = "poppins_bold", sizePct = 5f, uppercase = false, strokePct = 0f, shadow = false, glow = true,
                activeColor = pink, animation = AN.Glow, maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.Blur, transOut = TR.Fade)),
        SubPreset("Dupla", "Virais", "Duas cores fixas por linha, caixa-alta condensada que desliza.",
            SubtitleStyle(fontId = "bebas", sizePct = 7f, strokePct = 8f, color = white, activeColor = orange, alternateColors = true,
                animation = AN.Slide, maxWordsPerLine = 3, maxLines = 1, positionY = 0.66f, transIn = TR.Left, transOut = TR.Right)),
        SubPreset("Caixa viral", "Virais", "Pílula preta e a palavra dita vira etiqueta amarela.",
            SubtitleStyle(fontId = "poppins_black", sizePct = 5f, strokePct = 0f, shadow = false, box = SubBox.Pill, boxColor = 0xE6000000.toInt(),
                activeColor = yellow, animation = AN.BoxPop, maxWordsPerLine = 3, maxLines = 1, positionY = 0.7f, transIn = TR.Stretch, transOut = TR.ZoomIn)),
        SubPreset("Podcast viral", "Virais", "A cor enche cada palavra no ritmo da voz. Cortes de podcast.",
            SubtitleStyle(fontId = "tiktok_sans", sizePct = 5.4f, strokePct = 12f, activeColor = yellow, animation = AN.Fill,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.66f, transIn = TR.Rise, transOut = TR.Fade)),
        SubPreset("Páprica", "Virais", "Degradê quente, elástico e cheio de energia.",
            SubtitleStyle(fontId = "rubik_black", sizePct = 5.8f, strokePct = 10f, strokeColor = 0xFF3B0A0A.toInt(), color = yellow,
                gradientColor = red, activeColor = white, animation = AN.Elastic, maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f,
                transIn = TR.Elastic, transOut = TR.ZoomIn)),
        SubPreset("Silêncio", "Virais", "Serifa itálica em minúsculas que sai do desfoque. Calmo.",
            SubtitleStyle(fontId = "instrument_italic", sizePct = 6f, lowercase = true, uppercase = false, strokePct = 0f, shadow = true,
                color = butter, activeColor = butter, animation = AN.BlurIn, maxWordsPerLine = 4, maxLines = 1, positionY = 0.6f,
                transIn = TR.Blur, transOut = TR.Blur, transMs = 420)),
        SubPreset("Veludo", "Virais", "Serifa display em degradê lilás, virando em 3D.",
            SubtitleStyle(fontId = "playfair", sizePct = 5.8f, uppercase = false, strokePct = 0f, shadow = true, color = 0xFFF5D0FE.toInt(),
                gradientColor = purple, activeColor = white, animation = AN.FlipUp, maxWordsPerLine = 3, maxLines = 2, positionY = 0.62f,
                transIn = TR.FlipX, transOut = TR.FlipX)),
        SubPreset("Mix viral", "Virais", "Cada legenda entra de um jeito e cada uma tem seu efeito de palavra.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 5.8f, strokePct = 13f, activeColor = yellow, animation = AN.Pop,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, varyIn = true, varyWords = true)),

        // ---- Minimal 2026 (o que está substituindo o pacote amarelo saturado)
        SubPreset("Dinâmico minimal", "Minimal 2026", "Branco pesado, 1 ou 2 palavras, zoom sutil. O visual que mais cresce.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 6f, strokePct = 7f, shadow = true, activeColor = white,
                animation = AN.Zoom, maxWordsPerLine = 2, maxLines = 1, positionY = 0.6f, transIn = TR.ZoomIn, transOut = TR.Fade, transMs = 200)),
        SubPreset("Nativo 2026", "Minimal 2026", "TikTok Sans pesada, contorno fino, entra subindo por máscara.",
            SubtitleStyle(fontId = "tiktok_sans", sizePct = 5.6f, strokePct = 8f, activeColor = white, animation = AN.MaskUp,
                maxWordsPerLine = 2, maxLines = 1, positionY = 0.62f, transIn = TR.Rise, transOut = TR.Fade)),
        SubPreset("Manteiga", "Minimal 2026", "Minúsculas amarelo-manteiga com desfoque leve.",
            SubtitleStyle(fontId = "tiktok_sans_medium", sizePct = 4.6f, lowercase = true, uppercase = false, color = butter, activeColor = butter,
                strokePct = 0f, shadow = true, animation = AN.BlurIn, maxWordsPerLine = 5, maxLines = 1, positionY = 0.6f, transIn = TR.Blur, transOut = TR.Fade)),
        SubPreset("Pílula preta", "Minimal 2026", "Frase curta numa pílula preta, entra esticando.",
            SubtitleStyle(fontId = "inter", sizePct = 4.6f, uppercase = false, strokePct = 0f, shadow = false, box = SubBox.Pill,
                boxColor = 0xF0000000.toInt(), activeColor = yellow, animation = AN.Karaoke, maxWordsPerLine = 4, maxLines = 1, positionY = 0.72f,
                transIn = TR.Stretch, transOut = TR.ZoomIn)),
        SubPreset("Pílula vermelha", "Minimal 2026", "Pílula vermelha com texto branco que pula.",
            SubtitleStyle(fontId = "poppins_black", sizePct = 4.8f, strokePct = 0f, shadow = false, box = SubBox.Pill, boxColor = 0xFFE11D48.toInt(),
                activeColor = white, animation = AN.Lift, maxWordsPerLine = 3, maxLines = 1, positionY = 0.7f, transIn = TR.Pop, transOut = TR.ZoomIn)),
        SubPreset("Pílula branca", "Minimal 2026", "Pílula branca, texto preto, a falada se enche de vermelho.",
            SubtitleStyle(fontId = "tiktok_sans", sizePct = 4.8f, uppercase = false, color = ink, activeColor = 0xFFE11D48.toInt(),
                strokePct = 0f, shadow = false, box = SubBox.Pill, boxColor = white, animation = AN.Fill, maxWordsPerLine = 4, maxLines = 1,
                positionY = 0.7f, transIn = TR.FlipX, transOut = TR.FlipX)),

        // ---- Transições do bloco (cada uma com uma entrada diferente)
        SubPreset("Cortina", "Transições", "A legenda é revelada da esquerda para a direita.",
            SubtitleStyle(fontId = "anton", sizePct = 6.4f, strokePct = 10f, activeColor = yellow, animation = AN.Karaoke,
                maxWordsPerLine = 3, maxLines = 1, positionY = 0.64f, transIn = TR.Wipe, transOut = TR.Wipe, transMs = 320)),
        SubPreset("Virada 3D", "Transições", "Gira em 3D no eixo horizontal ao entrar e ao sair.",
            SubtitleStyle(fontId = "archivo_black", sizePct = 5.6f, strokePct = 12f, activeColor = cyan, animation = AN.Karaoke,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.FlipX, transOut = TR.FlipX, transMs = 340)),
        SubPreset("Carta 3D", "Transições", "Vira de lado como uma carta de baralho.",
            SubtitleStyle(fontId = "poppins_black", sizePct = 5.6f, strokePct = 12f, activeColor = pink, animation = AN.Pop,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.FlipY, transOut = TR.FlipY, transMs = 360)),
        SubPreset("Pêndulo", "Transições", "Entra balançando presa pelo topo.",
            SubtitleStyle(fontId = "bangers", sizePct = 6.6f, strokePct = 14f, activeColor = yellow, animation = AN.Karaoke,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.6f, transIn = TR.Swing, transOut = TR.Down)),
        SubPreset("Elástico", "Transições", "Estica, passa do ponto e volta.",
            SubtitleStyle(fontId = "titan_one", sizePct = 6f, strokePct = 14f, activeColor = lime, animation = AN.Jelly,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.62f, transIn = TR.Elastic, transOut = TR.ZoomIn)),
        SubPreset("Desfoque", "Transições", "Sai do desfoque e volta para ele ao sumir.",
            SubtitleStyle(fontId = "sora", sizePct = 5.2f, uppercase = false, strokePct = 0f, shadow = true, activeColor = white,
                animation = AN.Fade, maxWordsPerLine = 4, maxLines = 2, positionY = 0.66f, transIn = TR.Blur, transOut = TR.Blur, transMs = 360)),
        SubPreset("Aproximar", "Transições", "Vem grande da câmera e assenta no lugar.",
            SubtitleStyle(fontId = "anton", sizePct = 6.6f, strokePct = 10f, activeColor = red, animation = AN.Karaoke,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.ZoomOut, transOut = TR.ZoomIn, transMs = 240)),
        SubPreset("Corredor", "Transições", "Entra pela esquerda e sai pela direita.",
            SubtitleStyle(fontId = "kanit_black", sizePct = 5.8f, strokePct = 12f, activeColor = orange, animation = AN.Slide,
                maxWordsPerLine = 3, maxLines = 1, positionY = 0.66f, transIn = TR.Left, transOut = TR.Right, transMs = 260)),
        SubPreset("Elevador", "Transições", "Sobe de trás de uma linha e desce ao sair.",
            SubtitleStyle(fontId = "oswald", sizePct = 6.2f, strokePct = 8f, activeColor = yellow, animation = AN.MaskUp,
                maxWordsPerLine = 3, maxLines = 1, positionY = 0.66f, transIn = TR.Rise, transOut = TR.Down, transMs = 300)),
        SubPreset("Furacão", "Transições", "Entra girando e cresce.",
            SubtitleStyle(fontId = "dela_gothic", sizePct = 5.4f, strokePct = 12f, activeColor = cyan, animation = AN.Spin,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.Spin, transOut = TR.ZoomIn, transMs = 320)),
        SubPreset("Quique", "Transições", "Cai do alto e quica no lugar.",
            SubtitleStyle(fontId = "lilita", sizePct = 6.4f, strokePct = 14f, activeColor = pink, animation = AN.Bounce,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.Bounce, transOut = TR.Fade)),
        SubPreset("Mola", "Transições", "Nasce esticada e se ajusta com mola.",
            SubtitleStyle(fontId = "bowlby", sizePct = 5.6f, strokePct = 12f, activeColor = yellow, animation = AN.Stretch,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.Stretch, transOut = TR.Stretch)),
        SubPreset("Interferência", "Transições", "Entra e sai com glitch digital.",
            SubtitleStyle(fontId = "rubik_glitch", sizePct = 6f, strokePct = 0f, shadow = false, glow = true, color = white, activeColor = cyan,
                animation = AN.Glitch, maxWordsPerLine = 3, maxLines = 1, positionY = 0.62f, transIn = TR.Glitch, transOut = TR.Glitch, transMs = 300)),
        SubPreset("Cada uma um efeito", "Transições", "Toda legenda entra diferente da anterior, sem repetir em seguida.",
            SubtitleStyle(fontId = "poppins_black", sizePct = 5.6f, strokePct = 12f, activeColor = yellow, animation = AN.Karaoke,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, varyIn = true)),

        // ---- Letra a letra
        SubPreset("Cascata", "Letra a letra", "Letras sobem uma a uma, em onda.",
            SubtitleStyle(fontId = "fredoka", sizePct = 6f, uppercase = false, strokePct = 12f, activeColor = cyan, animation = AN.Cascade,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.Fade, transOut = TR.Up)),
        SubPreset("Estouro", "Letra a letra", "Cada letra estoura em sequência.",
            SubtitleStyle(fontId = "bagel", sizePct = 6f, strokePct = 12f, color = white, activeColor = pink, animation = AN.LetterPop,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.Pop, transOut = TR.ZoomIn)),
        SubPreset("Espaçado", "Letra a letra", "Letras chegam afastadas e se juntam. Cinemático.",
            SubtitleStyle(fontId = "cinzel", sizePct = 5.4f, strokePct = 0f, shadow = true, activeColor = white, letterSpacing = 0.08f,
                animation = AN.Tracking, maxWordsPerLine = 3, maxLines = 1, positionY = 0.6f, transIn = TR.Fade, transOut = TR.Blur, transMs = 420)),
        SubPreset("Código secreto", "Letra a letra", "Letras embaralhadas até formar a palavra.",
            SubtitleStyle(fontId = "plex_mono", sizePct = 5f, strokePct = 0f, shadow = false, glow = true, color = 0xFF4ADE80.toInt(),
                activeColor = white, animation = AN.Scramble, maxWordsPerLine = 3, maxLines = 2, positionY = 0.62f, transIn = TR.Fade, transOut = TR.Glitch)),
        SubPreset("Letreiro", "Letra a letra", "Acende piscando como letreiro de neon.",
            SubtitleStyle(fontId = "monoton", sizePct = 6f, strokePct = 0f, shadow = false, glow = true, color = pink, activeColor = pink,
                animation = AN.Flicker, maxWordsPerLine = 2, maxLines = 2, positionY = 0.6f, transIn = TR.Fade, transOut = TR.Fade)),
        SubPreset("Máquina", "Letra a letra", "Digitação letra a letra num terminal.",
            SubtitleStyle(fontId = "vt323", sizePct = 6f, uppercase = false, strokePct = 0f, shadow = false, color = 0xFF4ADE80.toInt(),
                activeColor = 0xFF4ADE80.toInt(), box = SubBox.Line, boxColor = 0xE6000000.toInt(), animation = AN.Typewriter,
                maxWordsPerLine = 5, maxLines = 2, positionY = 0.7f, transIn = TR.Wipe, transOut = TR.Fade)),

        // ---- Palavra com entrada própria
        SubPreset("Virar palavra", "Entrada da palavra", "Cada palavra gira em 3D quando é dita.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 5.8f, strokePct = 12f, activeColor = yellow, animation = AN.FlipUp,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.Fade, transOut = TR.FlipX)),
        SubPreset("Carta palavra", "Entrada da palavra", "Cada palavra vira como uma carta.",
            SubtitleStyle(fontId = "rubik_black", sizePct = 5.8f, strokePct = 12f, activeColor = lime, animation = AN.FlipCard,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.Fade, transOut = TR.FlipY)),
        SubPreset("Desfoque palavra", "Entrada da palavra", "Cada palavra nasce do desfoque.",
            SubtitleStyle(fontId = "outfit", sizePct = 5.6f, uppercase = false, strokePct = 0f, shadow = true, activeColor = white,
                animation = AN.BlurIn, maxWordsPerLine = 4, maxLines = 2, positionY = 0.64f, transIn = TR.Fade, transOut = TR.Blur)),
        SubPreset("Cortina palavra", "Entrada da palavra", "Cada palavra é revelada como cortina.",
            SubtitleStyle(fontId = "bebas", sizePct = 7f, strokePct = 8f, activeColor = yellow, animation = AN.Wipe,
                maxWordsPerLine = 3, maxLines = 1, positionY = 0.64f, transIn = TR.Fade, transOut = TR.Wipe)),
        SubPreset("Pêndulo palavra", "Entrada da palavra", "Palavras entram balançando presas pelo topo.",
            SubtitleStyle(fontId = "chewy", sizePct = 6.4f, uppercase = false, strokePct = 14f, activeColor = orange, animation = AN.Swing,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.62f, transIn = TR.Fade, transOut = TR.Down)),
        SubPreset("Rolar", "Entrada da palavra", "Palavras rolam de lado até o lugar.",
            SubtitleStyle(fontId = "russo", sizePct = 5.6f, strokePct = 12f, activeColor = cyan, animation = AN.Roll,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.Fade, transOut = TR.Right)),
        SubPreset("Da direita", "Entrada da palavra", "Palavras entram deslizando da direita.",
            SubtitleStyle(fontId = "league_spartan", sizePct = 5.8f, strokePct = 12f, activeColor = yellow, animation = AN.SlideRight,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.Right, transOut = TR.Left)),
        SubPreset("Mola palavra", "Entrada da palavra", "Palavras sobem rápido com mola.",
            SubtitleStyle(fontId = "paytone", sizePct = 5.8f, strokePct = 12f, activeColor = pink, animation = AN.SlideUp,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.Up, transOut = TR.Down)),

        // ---- Destaque da palavra falada
        SubPreset("Preencher", "Destaque ativo", "A cor enche a palavra enquanto ela é dita.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 5.6f, strokePct = 12f, activeColor = yellow, animation = AN.Fill,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.66f, transIn = TR.Up, transOut = TR.Fade)),
        SubPreset("Preencher rosa", "Destaque ativo", "Minúsculas com preenchimento rosa e borda fina.",
            SubtitleStyle(fontId = "poppins_bold", sizePct = 5.4f, uppercase = false, strokePct = 8f, activeColor = pink, animation = AN.Fill,
                maxWordsPerLine = 4, maxLines = 2, positionY = 0.66f, transIn = TR.Blur, transOut = TR.Fade)),
        SubPreset("Caixa pula", "Destaque ativo", "Caixa colorida salta atrás da palavra dita.",
            SubtitleStyle(fontId = "archivo_black", sizePct = 5.4f, strokePct = 10f, activeColor = 0xFF8B5CF6.toInt(), animation = AN.BoxPop,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.66f, transIn = TR.Pop, transOut = TR.ZoomIn)),
        SubPreset("Acender", "Destaque ativo", "A palavra falada acende com brilho.",
            SubtitleStyle(fontId = "outfit", sizePct = 5.6f, strokePct = 0f, shadow = true, activeColor = cyan, animation = AN.Glow,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.Blur, transOut = TR.Fade)),
        SubPreset("Levantar", "Destaque ativo", "Palavra dita sobe e cresce, com mola.",
            SubtitleStyle(fontId = "poppins_black", sizePct = 5.6f, strokePct = 12f, activeColor = yellow, animation = AN.Lift,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.66f, transIn = TR.Down, transOut = TR.Up)),
        SubPreset("Gelatina", "Destaque ativo", "Palavra dita balança como gelatina.",
            SubtitleStyle(fontId = "fredoka", sizePct = 6f, strokePct = 14f, activeColor = lime, animation = AN.Jelly,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.Elastic, transOut = TR.Fade)),
        SubPreset("Vibrar", "Destaque ativo", "Palavra dita treme de energia. Reação e humor.",
            SubtitleStyle(fontId = "bangers", sizePct = 6.6f, strokePct = 14f, activeColor = red, animation = AN.Shake,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.ZoomOut, transOut = TR.Glitch)),
        SubPreset("Foco", "Destaque ativo", "Só a palavra falada fica acesa; o resto apaga.",
            SubtitleStyle(fontId = "inter", sizePct = 5.2f, strokePct = 0f, shadow = true, activeColor = white, animation = AN.Focus,
                maxWordsPerLine = 4, maxLines = 2, positionY = 0.66f, transIn = TR.Fade, transOut = TR.Fade)),

        // ---- 3D e contorno
        SubPreset("Bloco 3D", "3D & contorno", "Letras gordas com profundidade vermelha.",
            SubtitleStyle(fontId = "titan_one", sizePct = 6f, strokePct = 8f, strokeColor = 0xFF7F1D1D.toInt(), color = yellow, activeColor = white,
                depthPct = 14f, depthColor = 0xFFB91C1C.toInt(), animation = AN.Pop, maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f,
                transIn = TR.Bounce, transOut = TR.ZoomIn)),
        SubPreset("Retrô", "3D & contorno", "Sombra dura deslocada, estilo anos 80.",
            SubtitleStyle(fontId = "righteous", sizePct = 5.8f, strokePct = 0f, shadow = false, color = 0xFFFDE68A.toInt(), activeColor = white,
                depthPct = 7f, depthColor = 0xFFDB2777.toInt(), animation = AN.Rise, maxWordsPerLine = 3, maxLines = 2, positionY = 0.62f,
                transIn = TR.Left, transOut = TR.Right)),
        SubPreset("Adesivo", "3D & contorno", "Contorno preto + borda branca grossa, como figurinha.",
            SubtitleStyle(fontId = "lilita", sizePct = 6.2f, strokePct = 10f, color = 0xFFFDE047.toInt(), activeColor = pink,
                outline2Pct = 9f, outline2Color = white, animation = AN.LetterPop, maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f,
                transIn = TR.Pop, transOut = TR.ZoomIn)),
        SubPreset("Contorno duplo", "3D & contorno", "Duas bordas coloridas, bem legível em qualquer fundo.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 5.6f, strokePct = 10f, strokeColor = black, activeColor = cyan,
                outline2Pct = 6f, outline2Color = 0xFF2563EB.toInt(), animation = AN.Karaoke, maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f,
                transIn = TR.Stretch, transOut = TR.Fade)),
        SubPreset("Cartoon", "3D & contorno", "Desenho animado: contorno grosso, 3D e quique.",
            SubtitleStyle(fontId = "bangers", sizePct = 7f, strokePct = 14f, color = white, activeColor = yellow, depthPct = 8f,
                animation = AN.Bounce, maxWordsPerLine = 2, maxLines = 2, positionY = 0.6f, transIn = TR.Swing, transOut = TR.Down)),
        SubPreset("Ouro", "3D & contorno", "Degradê dourado com relevo.",
            SubtitleStyle(fontId = "cinzel", sizePct = 5.6f, strokePct = 4f, strokeColor = 0xFF3F2A05.toInt(), shadow = false,
                color = 0xFFFFF3B0.toInt(), gradientColor = 0xFFB7791F.toInt(), depthPct = 5f, depthColor = 0xFF5B3A0A.toInt(),
                activeColor = white, animation = AN.BlurIn, maxWordsPerLine = 3, maxLines = 1, positionY = 0.62f, transIn = TR.ZoomOut, transOut = TR.Blur)),
        SubPreset("Cromado", "3D & contorno", "Metal escovado, de branco a cinza.",
            SubtitleStyle(fontId = "unbounded", sizePct = 5f, strokePct = 6f, strokeColor = 0xFF1F2937.toInt(), color = white,
                gradientColor = 0xFF6B7280.toInt(), depthPct = 4f, depthColor = 0xFF111827.toInt(), activeColor = cyan, animation = AN.FlipUp,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.FlipX, transOut = TR.ZoomIn)),
        SubPreset("Pop art", "3D & contorno", "Amarelo com sombra azul dura e contorno preto.",
            SubtitleStyle(fontId = "bangers", sizePct = 6.8f, strokePct = 12f, color = yellow, activeColor = white, depthPct = 9f,
                depthColor = 0xFF1D4ED8.toInt(), animation = AN.Slam, maxWordsPerLine = 2, maxLines = 2, positionY = 0.6f, transIn = TR.ZoomOut, transOut = TR.Fade)),

        // ---- Degradê
        SubPreset("Pôr do sol", "Degradê", "Laranja para rosa, entra subindo.",
            SubtitleStyle(fontId = "poppins_black", sizePct = 5.8f, strokePct = 0f, shadow = true, color = 0xFFFDBA74.toInt(),
                gradientColor = 0xFFEC4899.toInt(), activeColor = white, animation = AN.Rise, maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f,
                transIn = TR.Up, transOut = TR.Fade)),
        SubPreset("Oceano", "Degradê", "Ciano para azul profundo, vira em 3D.",
            SubtitleStyle(fontId = "outfit", sizePct = 6f, strokePct = 0f, shadow = true, color = 0xFF67E8F9.toInt(),
                gradientColor = 0xFF2563EB.toInt(), activeColor = white, animation = AN.FlipCard, maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f,
                transIn = TR.FlipY, transOut = TR.FlipY)),
        SubPreset("Aurora", "Degradê", "Verde para roxo com brilho.",
            SubtitleStyle(fontId = "syne", sizePct = 5.8f, strokePct = 0f, shadow = false, glow = true, color = 0xFF86EFAC.toInt(),
                gradientColor = 0xFFA855F7.toInt(), activeColor = white, animation = AN.Drift, maxWordsPerLine = 3, maxLines = 2, positionY = 0.62f,
                transIn = TR.Blur, transOut = TR.Blur)),
        SubPreset("Fogo", "Degradê", "Amarelo para vermelho, entra com impacto.",
            SubtitleStyle(fontId = "anton", sizePct = 7f, strokePct = 8f, strokeColor = 0xFF450A0A.toInt(), color = 0xFFFDE047.toInt(),
                gradientColor = 0xFFDC2626.toInt(), activeColor = white, animation = AN.Slam, maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f,
                transIn = TR.ZoomOut, transOut = TR.Glitch)),
        SubPreset("Algodão doce", "Degradê", "Rosa para ciano, arredondada e fofa.",
            SubtitleStyle(fontId = "fredoka", sizePct = 6f, uppercase = false, strokePct = 10f, strokeColor = white, color = 0xFFF9A8D4.toInt(),
                gradientColor = 0xFF67E8F9.toInt(), activeColor = 0xFFF472B6.toInt(), animation = AN.Jelly, maxWordsPerLine = 3, maxLines = 2,
                positionY = 0.64f, transIn = TR.Elastic, transOut = TR.ZoomIn)),
        SubPreset("Noite", "Degradê", "Branco para lilás, minúsculas elegantes.",
            SubtitleStyle(fontId = "dm_serif_italic", sizePct = 6.2f, lowercase = true, uppercase = false, strokePct = 0f, shadow = true,
                color = white, gradientColor = 0xFFC4B5FD.toInt(), activeColor = white, animation = AN.Tracking, maxWordsPerLine = 3, maxLines = 1,
                positionY = 0.6f, transIn = TR.Fade, transOut = TR.Blur)),

        // ---- Movimento contínuo
        SubPreset("Flutuar", "Contínuo", "Palavras flutuam devagar, cada uma no seu ritmo.",
            SubtitleStyle(fontId = "baloo", sizePct = 6f, uppercase = false, strokePct = 12f, activeColor = cyan, animation = AN.Drift,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.Up, transOut = TR.Up)),
        SubPreset("Batida", "Contínuo", "A legenda pulsa como batida. Música e treino.",
            SubtitleStyle(fontId = "anton", sizePct = 6.6f, strokePct = 10f, activeColor = red, animation = AN.Pulse,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.Pop, transOut = TR.ZoomIn)),
        SubPreset("Neon pulsante", "Contínuo", "Neon que pulsa e falha de leve.",
            SubtitleStyle(fontId = "audiowide", sizePct = 5.4f, strokePct = 0f, shadow = false, color = cyan, activeColor = cyan,
                animation = AN.NeonPulse, maxWordsPerLine = 3, maxLines = 2, positionY = 0.62f, transIn = TR.Glitch, transOut = TR.Fade)),
        SubPreset("Caos", "Contínuo", "Tremor constante, energia de meme.",
            SubtitleStyle(fontId = "rubik_paint", sizePct = 6.4f, strokePct = 12f, activeColor = lime, animation = AN.Jitter,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.ZoomOut, transOut = TR.Glitch)),
    )


    private val classicRaw = listOf(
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
            SubtitleStyle(fontId = "figtree", sizePct = 5f, uppercase = false, color = white, activeColor = yellow,
                strokePct = 8f, shadow = true, animation = SubAnimation.Highlighter, maxWordsPerLine = 4, positionY = 0.66f)),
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

        // ---- Criadores
        SubPreset("Podcast clássico", "Criadores", "Duas linhas brancas, palavra falada em verde.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 5.2f, color = white, activeColor = 0xFF22C55E.toInt(), strokePct = 12f, animation = SubAnimation.Karaoke, maxWordsPerLine = 4, maxLines = 2)),
        SubPreset("Entrevista", "Criadores", "Discreta e legível, para conversas longas.",
            SubtitleStyle(fontId = "inter", sizePct = 4.4f, uppercase = false, color = white, activeColor = 0xFFFDE68A.toInt(), strokePct = 0f, animation = SubAnimation.Karaoke, maxWordsPerLine = 6, maxLines = 2, box = SubBox.Line, boxColor = 0xB3000000.toInt())),
        SubPreset("Educativo", "Criadores", "Leitura fácil com palavras-chave destacadas.",
            SubtitleStyle(fontId = "lexend", sizePct = 4.8f, uppercase = false, color = white, activeColor = white, strokePct = 10f, animation = SubAnimation.Fade, maxWordsPerLine = 4, maxLines = 2, emphasis = true, emphasisColor = 0xFF38BDF8.toInt(), emphasisScale = 1.25f)),
        SubPreset("Storytime", "Criadores", "Uma palavra por vez, grande e no centro.",
            SubtitleStyle(fontId = "poppins_black", sizePct = 7f, color = white, activeColor = yellow, strokePct = 12f, animation = SubAnimation.Pop, maxWordsPerLine = 1, maxLines = 1, positionY = 0.5f)),
        SubPreset("Duas cores", "Criadores", "Palavras alternam branco e amarelo.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 5.4f, color = white, activeColor = yellow, strokePct = 12f, animation = SubAnimation.Reveal, maxWordsPerLine = 3, maxLines = 2, alternateColors = true)),
        SubPreset("Reação", "Criadores", "Pop exagerado e cor quente.",
            SubtitleStyle(fontId = "luckiest", sizePct = 6.2f, color = white, activeColor = 0xFFFF8A3D.toInt(), strokePct = 16f, animation = SubAnimation.Pop, maxWordsPerLine = 2, maxLines = 2)),
        SubPreset("Fitness", "Criadores", "Condensada forte com verde-limão.",
            SubtitleStyle(fontId = "teko", sizePct = 7.2f, color = white, activeColor = 0xFFA3E635.toInt(), strokePct = 10f, animation = SubAnimation.Slam, maxWordsPerLine = 3, maxLines = 2)),
        SubPreset("Receita", "Criadores", "Serifa calorosa para comida e casa.",
            SubtitleStyle(fontId = "young_serif", sizePct = 5f, uppercase = false, color = white, activeColor = 0xFFFDBA74.toInt(), strokePct = 0f, animation = SubAnimation.Fade, maxWordsPerLine = 4, maxLines = 2, emphasis = true, emphasisColor = 0xFFFDBA74.toInt())),
        SubPreset("Viagem", "Criadores", "Manuscrita leve, sensação de diário.",
            SubtitleStyle(fontId = "caveat", sizePct = 6.4f, uppercase = false, color = white, activeColor = 0xFF7DD3FC.toInt(), strokePct = 8f, animation = SubAnimation.Rise, maxWordsPerLine = 4, maxLines = 2)),
        SubPreset("Finanças", "Criadores", "Números em verde e maiores.",
            SubtitleStyle(fontId = "kanit_black", sizePct = 5.4f, color = white, activeColor = white, strokePct = 12f, animation = SubAnimation.Reveal, maxWordsPerLine = 3, maxLines = 2, emphasis = true, emphasisColor = 0xFF22C55E.toInt(), emphasisScale = 1.4f)),
        SubPreset("Tech review", "Criadores", "Grotesca técnica com destaque ciano.",
            SubtitleStyle(fontId = "space_grotesk", sizePct = 5f, uppercase = false, color = white, activeColor = 0xFF22D3EE.toInt(), strokePct = 0f, animation = SubAnimation.Underline, maxWordsPerLine = 4, maxLines = 2)),
        SubPreset("Moda", "Criadores", "Minúsculas espaçadas, elegante.",
            SubtitleStyle(fontId = "syne", sizePct = 4.6f, uppercase = false, lowercase = true, color = white, activeColor = white, strokePct = 0f, animation = SubAnimation.Fade, maxWordsPerLine = 4, maxLines = 2, letterSpacing = 0.06f)),
        SubPreset("Motivação", "Criadores", "Impacto em caixa-alta, palavra a palavra.",
            SubtitleStyle(fontId = "anton", sizePct = 7f, color = white, activeColor = 0xFFFDE047.toInt(), strokePct = 12f, animation = SubAnimation.Slam, maxWordsPerLine = 2, maxLines = 1)),
        SubPreset("Humor", "Criadores", "Quadrinho colorido que quica.",
            SubtitleStyle(fontId = "bangers", sizePct = 6.8f, color = white, activeColor = 0xFFF472B6.toInt(), strokePct = 16f, animation = SubAnimation.Bounce, maxWordsPerLine = 3, maxLines = 2)),
        SubPreset("Gamer", "Criadores", "Pixel verde com contorno grosso.",
            SubtitleStyle(fontId = "silkscreen", sizePct = 4.8f, color = white, activeColor = 0xFF22C55E.toInt(), strokePct = 18f, animation = SubAnimation.Flash, maxWordsPerLine = 3, maxLines = 2)),
        SubPreset("Beleza", "Criadores", "Serifa delicada e rosa.",
            SubtitleStyle(fontId = "gloock", sizePct = 5.2f, uppercase = false, color = white, activeColor = 0xFFF9A8D4.toInt(), strokePct = 0f, animation = SubAnimation.Fade, maxWordsPerLine = 4, maxLines = 2)),

        // ---- Caixa
        SubPreset("Caixa amarela", "Caixa", "Texto preto em caixa amarela na palavra dita.",
            SubtitleStyle(fontId = "archivo_black", sizePct = 5.2f, color = white, activeColor = white, strokePct = 10f, animation = SubAnimation.Karaoke, maxWordsPerLine = 3, maxLines = 2, box = SubBox.Word, boxColor = 0xFFFFD43B.toInt())),
        SubPreset("Caixa roxa", "Caixa", "Destaque roxo atrás da palavra falada.",
            SubtitleStyle(fontId = "poppins_black", sizePct = 5.2f, color = white, activeColor = white, strokePct = 8f, animation = SubAnimation.Karaoke, maxWordsPerLine = 3, maxLines = 2, box = SubBox.Word, boxColor = 0xFF7C3AED.toInt())),
        SubPreset("Caixa verde", "Caixa", "Destaque verde, estilo podcast.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 5.2f, color = white, activeColor = white, strokePct = 8f, animation = SubAnimation.Karaoke, maxWordsPerLine = 3, maxLines = 2, box = SubBox.Word, boxColor = 0xFF16A34A.toInt())),
        SubPreset("Faixa preta", "Caixa", "Faixa escura atrás da linha, máxima leitura.",
            SubtitleStyle(fontId = "inter", sizePct = 4.6f, uppercase = false, color = white, activeColor = 0xFFFDE047.toInt(), strokePct = 0f, shadow = false, animation = SubAnimation.Karaoke, maxWordsPerLine = 5, maxLines = 2, box = SubBox.Line, boxColor = 0xD9000000.toInt())),
        SubPreset("Pílula escura", "Caixa", "Pílula preta translúcida.",
            SubtitleStyle(fontId = "tiktok_sans", sizePct = 4.8f, uppercase = false, color = white, activeColor = white, strokePct = 0f, shadow = false, animation = SubAnimation.Fade, maxWordsPerLine = 4, maxLines = 1, box = SubBox.Pill, boxColor = 0xCC111111.toInt())),
        SubPreset("Pílula amarela", "Caixa", "Pílula amarela com texto preto.",
            SubtitleStyle(fontId = "tiktok_sans", sizePct = 4.8f, uppercase = false, color = 0xFF111111.toInt(), activeColor = 0xFF111111.toInt(), strokePct = 0f, shadow = false, animation = SubAnimation.Reveal, maxWordsPerLine = 4, maxLines = 1, box = SubBox.Pill, boxColor = 0xFFFFD43B.toInt())),
        SubPreset("Etiqueta", "Caixa", "Caixa branca reta, texto preto.",
            SubtitleStyle(fontId = "archivo_narrow", sizePct = 5f, color = 0xFF111111.toInt(), activeColor = 0xFFE11D48.toInt(), strokePct = 0f, shadow = false, animation = SubAnimation.Karaoke, maxWordsPerLine = 4, maxLines = 2, box = SubBox.Line, boxColor = 0xFFFFFFFF.toInt())),
        SubPreset("Cartaz vermelho", "Caixa", "Faixa vermelha, texto branco gritante.",
            SubtitleStyle(fontId = "bebas", sizePct = 6.4f, color = white, activeColor = white, strokePct = 0f, animation = SubAnimation.Pop, maxWordsPerLine = 3, maxLines = 2, box = SubBox.Line, boxColor = 0xFFDC2626.toInt())),

        // ---- Neon & Tech
        SubPreset("Neon rosa", "Neon & Tech", "Brilho rosa em fundo escuro.",
            SubtitleStyle(fontId = "outfit", sizePct = 5.2f, color = 0xFFF9A8D4.toInt(), activeColor = white, strokePct = 0f, shadow = false, animation = SubAnimation.Fade, maxWordsPerLine = 3, maxLines = 2, glow = true)),
        SubPreset("Neon azul", "Neon & Tech", "Brilho ciano estilo cyberpunk.",
            SubtitleStyle(fontId = "orbitron", sizePct = 4.8f, color = 0xFF22D3EE.toInt(), activeColor = white, strokePct = 0f, shadow = false, animation = SubAnimation.Glitch, maxWordsPerLine = 3, maxLines = 2, glow = true)),
        SubPreset("Neon verde", "Neon & Tech", "Verde ácido com brilho.",
            SubtitleStyle(fontId = "audiowide", sizePct = 4.8f, color = 0xFFA3E635.toInt(), activeColor = white, strokePct = 0f, shadow = false, animation = SubAnimation.Flash, maxWordsPerLine = 3, maxLines = 2, glow = true)),
        SubPreset("Holograma", "Neon & Tech", "Lilás brilhante que surge em zoom.",
            SubtitleStyle(fontId = "unbounded", sizePct = 4.6f, color = 0xFFC4B5FD.toInt(), activeColor = white, strokePct = 0f, shadow = false, animation = SubAnimation.Zoom, maxWordsPerLine = 3, maxLines = 2, glow = true)),
        SubPreset("Código", "Neon & Tech", "Monoespaçada com digitação.",
            SubtitleStyle(fontId = "plex_mono", sizePct = 4.6f, uppercase = false, color = 0xFF86EFAC.toInt(), activeColor = white, strokePct = 0f, animation = SubAnimation.Typewriter, maxWordsPerLine = 5, maxLines = 2, box = SubBox.Line, boxColor = 0xCC0B0B0B.toInt())),
        SubPreset("Synthwave", "Neon & Tech", "Retrô futurista rosa e ciano.",
            SubtitleStyle(fontId = "monoton", sizePct = 5.4f, color = 0xFFF472B6.toInt(), activeColor = 0xFF22D3EE.toInt(), strokePct = 0f, shadow = false, animation = SubAnimation.Pop, maxWordsPerLine = 3, maxLines = 2, glow = true)),

        // ---- Minimal
        SubPreset("Sussurro", "Minimal", "Minúsculas pequenas, sem contorno.",
            SubtitleStyle(fontId = "inter_regular", sizePct = 4f, uppercase = false, lowercase = true, color = white, activeColor = white, strokePct = 0f, animation = SubAnimation.Fade, maxWordsPerLine = 5, maxLines = 1)),
        SubPreset("Itálico fino", "Minimal", "Serifa itálica discreta.",
            SubtitleStyle(fontId = "instrument_italic", sizePct = 5.4f, uppercase = false, color = white, activeColor = white, strokePct = 0f, animation = SubAnimation.Fade, maxWordsPerLine = 4, maxLines = 2)),
        SubPreset("Cinza", "Minimal", "Palavras ditas acendem do cinza ao branco.",
            SubtitleStyle(fontId = "manrope", sizePct = 4.8f, uppercase = false, color = 0xFF9CA3AF.toInt(), activeColor = white, strokePct = 0f, animation = SubAnimation.Karaoke, maxWordsPerLine = 4, maxLines = 2)),
        SubPreset("Rodapé", "Minimal", "Pequena no rodapé, estilo documentário.",
            SubtitleStyle(fontId = "hanken", sizePct = 3.8f, uppercase = false, color = white, activeColor = white, strokePct = 0f, animation = SubAnimation.None, maxWordsPerLine = 8, maxLines = 2, positionY = 0.9f)),
        SubPreset("Centro", "Minimal", "Uma linha no meio da tela.",
            SubtitleStyle(fontId = "urbanist", sizePct = 5f, uppercase = false, color = white, activeColor = white, strokePct = 0f, animation = SubAnimation.Fade, maxWordsPerLine = 4, maxLines = 1, positionY = 0.5f)),
        SubPreset("Topo", "Minimal", "Legenda no alto, livre do rosto.",
            SubtitleStyle(fontId = "figtree", sizePct = 4.6f, uppercase = false, color = white, activeColor = white, strokePct = 8f, animation = SubAnimation.Fade, maxWordsPerLine = 5, maxLines = 2, positionY = 0.14f)),

        // ---- Divertido
        SubPreset("Chiclete", "Divertido", "Arredondada rosa com contorno roxo.",
            SubtitleStyle(fontId = "chewy", sizePct = 6f, color = 0xFFF9A8D4.toInt(), activeColor = white, strokePct = 14f, strokeColor = 0xFF6D28D9.toInt(), animation = SubAnimation.Bounce, maxWordsPerLine = 3, maxLines = 2)),
        SubPreset("Carimbo", "Divertido", "Bowlby com contorno grosso e impacto.",
            SubtitleStyle(fontId = "bowlby", sizePct = 5.6f, color = white, activeColor = 0xFFF97316.toInt(), strokePct = 18f, animation = SubAnimation.Slam, maxWordsPerLine = 2, maxLines = 2)),
        SubPreset("Sorvete", "Divertido", "Leve e colorida, alterna cores.",
            SubtitleStyle(fontId = "fredoka", sizePct = 5.8f, color = white, activeColor = 0xFF5CE1E6.toInt(), strokePct = 12f, animation = SubAnimation.Wave, maxWordsPerLine = 3, maxLines = 2, alternateColors = true)),
        SubPreset("Tinta", "Divertido", "Letras pingando, para conteúdo ousado.",
            SubtitleStyle(fontId = "rubik_paint", sizePct = 6f, color = white, activeColor = 0xFFF43F5E.toInt(), strokePct = 0f, animation = SubAnimation.Drop, maxWordsPerLine = 3, maxLines = 2)),
        SubPreset("Espacial", "Divertido", "Russo One com zoom.",
            SubtitleStyle(fontId = "russo", sizePct = 5.4f, color = white, activeColor = 0xFF818CF8.toInt(), strokePct = 12f, animation = SubAnimation.Zoom, maxWordsPerLine = 3, maxLines = 2)),
        SubPreset("Graffiti", "Divertido", "Marcador grosso estilo muro.",
            SubtitleStyle(fontId = "marker", sizePct = 6.2f, uppercase = false, color = white, activeColor = 0xFFFDE047.toInt(), strokePct = 14f, animation = SubAnimation.Spin, maxWordsPerLine = 3, maxLines = 2)),

        // ---- Temático
        SubPreset("Natal", "Temático", "Vermelho e verde em fonte festiva.",
            SubtitleStyle(fontId = "lobster", sizePct = 6.2f, uppercase = false, color = 0xFFDC2626.toInt(), activeColor = 0xFF16A34A.toInt(), strokePct = 12f, strokeColor = white, animation = SubAnimation.Bounce, maxWordsPerLine = 3, maxLines = 2)),
        SubPreset("Praia", "Temático", "Leve e ensolarada.",
            SubtitleStyle(fontId = "pacifico", sizePct = 6f, uppercase = false, color = white, activeColor = 0xFFFDE047.toInt(), strokePct = 10f, strokeColor = 0xFF0369A1.toInt(), animation = SubAnimation.Wave, maxWordsPerLine = 3, maxLines = 2)),
        SubPreset("Japonês", "Temático", "Shojumaru vermelha.",
            SubtitleStyle(fontId = "shojumaru", sizePct = 5.4f, color = white, activeColor = 0xFFEF4444.toInt(), strokePct = 14f, animation = SubAnimation.Slam, maxWordsPerLine = 2, maxLines = 2)),
        SubPreset("Medieval", "Temático", "Serifa clássica em dourado.",
            SubtitleStyle(fontId = "cinzel", sizePct = 5.2f, color = 0xFFFDE68A.toInt(), activeColor = white, strokePct = 12f, strokeColor = 0xFF3F2A12.toInt(), animation = SubAnimation.Fade, maxWordsPerLine = 3, maxLines = 2)),
        SubPreset("Escola", "Temático", "Giz branco em quadro-negro.",
            SubtitleStyle(fontId = "gochi", sizePct = 6f, uppercase = false, color = white, activeColor = white, strokePct = 0f, animation = SubAnimation.Typewriter, maxWordsPerLine = 4, maxLines = 2, box = SubBox.Line, boxColor = 0xE6143D2B.toInt())),
        SubPreset("Cassino", "Temático", "Dourado brilhante com impacto.",
            SubtitleStyle(fontId = "ultra", sizePct = 5f, color = 0xFFFACC15.toInt(), activeColor = white, strokePct = 12f, strokeColor = 0xFF7C2D12.toInt(), animation = SubAnimation.Pop, maxWordsPerLine = 2, maxLines = 2, glow = true)),
    )

    /** Os modelos antigos ganham, cada um, uma entrada e saída próprias. */
    private val classic: List<SubPreset> = run {
        val calm = listOf(TR.Fade, TR.Up, TR.Blur, TR.Rise)
        val lively = listOf(TR.Pop, TR.Up, TR.ZoomOut, TR.Left, TR.Blur, TR.Bounce, TR.FlipX, TR.Right, TR.Elastic, TR.Wipe, TR.Down, TR.Stretch, TR.FlipY, TR.Swing, TR.Spin)
        var c = 0
        var l = 0
        classicRaw.map { p ->
            val calmCat = p.category in setOf("Minimal", "Discreto") || p.name.startsWith("Quiet")
            val tin = when {
                p.category == "Neon & Tech" && l % 3 == 0 -> TR.Glitch.also { l++ }
                calmCat -> calm[c++ % calm.size]
                else -> lively[l++ % lively.size]
            }
            p.copy(style = p.style.copy(transIn = tin, transOut = SubTransition.exitFor(tin)))
        }
    }

    /**
     * Retenção: movimento o tempo todo. Cada um com entrada, efeito de palavra e destaque
     * diferentes (nada se repete entre eles).
     */
    private val retention = listOf(
        SubPreset("Gancho", "Retenção", "Palavra a palavra batendo na tela; o destaque quica com brilho.",
            SubtitleStyle(fontId = "montserrat_black", sizePct = 6.6f, strokePct = 14f, activeColor = yellow, animation = AN.Slam,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, depthPct = 5f, depthColor = black, transIn = TR.Pop, transOut = TR.ZoomIn, transMs = 200,
                accentAnim = AN.Rebound, accentScale = 1.45f, accentColor = yellow)),
        SubPreset("Hipnose", "Retenção", "A frase aparece apagada e acende no ritmo da voz; o destaque ganha eco.",
            SubtitleStyle(fontId = "tiktok_sans", sizePct = 5.4f, uppercase = false, lowercase = true, strokePct = 0f, shadow = true, activeColor = white,
                animation = AN.Ghost, maxWordsPerLine = 4, maxLines = 2, positionY = 0.6f, transIn = TR.Blur, transOut = TR.Blur, transMs = 360,
                accentAnim = AN.Echo, accentScale = 1.5f, accentFont = "instrument_italic", accentColor = butter)),
        SubPreset("Batida", "Retenção", "A palavra dita estica no ritmo como batida; o destaque entra gigante.",
            SubtitleStyle(fontId = "rubik_black", sizePct = 5.8f, strokePct = 12f, activeColor = orange, animation = AN.Jelly,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.62f, transIn = TR.ZoomOut, transOut = TR.Fade, transMs = 240,
                accentAnim = AN.Zoom, accentScale = 1.6f, accentColor = orange)),
        SubPreset("Marcador", "Retenção", "Faixa de marca-texto passando nas palavras ditas; o destaque é circulado à mão.",
            SubtitleStyle(fontId = "inter", sizePct = 5f, uppercase = false, strokePct = 0f, shadow = false, color = ink, activeColor = yellow,
                box = SubBox.Line, boxColor = 0xF2FFFFFF.toInt(), animation = AN.Highlighter, maxWordsPerLine = 4, maxLines = 2, positionY = 0.68f,
                transIn = TR.Wipe, transOut = TR.Fade, accentAnim = AN.Circle, accentScale = 1.15f, accentColor = 0xFFE11D48.toInt())),
        SubPreset("Portal 3D", "Retenção", "Palavras giram como portas em 3D; o destaque cai do alto girando.",
            SubtitleStyle(fontId = "bebas", sizePct = 7.6f, strokePct = 6f, activeColor = cyan, animation = AN.Door, depthPct = 10f, depthColor = 0xFF0B3A40.toInt(),
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.6f, transIn = TR.FlipY, transOut = TR.FlipX, accentAnim = AN.Drop3D, accentScale = 1.35f, accentColor = cyan)),
        SubPreset("Terminal", "Retenção", "Digitado letra a letra; o destaque chega embaralhado.",
            SubtitleStyle(fontId = "inter", sizePct = 4.8f, uppercase = false, strokePct = 0f, shadow = false, box = SubBox.Pill, boxColor = 0xE60A0A0A.toInt(),
                color = 0xFFB9F6CA.toInt(), activeColor = lime, animation = AN.Typewriter, maxWordsPerLine = 4, maxLines = 2, positionY = 0.7f,
                transIn = TR.None, transOut = TR.Glitch, accentAnim = AN.Scramble, accentScale = 1.2f, accentColor = lime)),
        SubPreset("Choque", "Retenção", "Letras de desenho tremendo de energia; o destaque bate com impacto.",
            SubtitleStyle(fontId = "luckiest", sizePct = 6.4f, strokePct = 18f, activeColor = lime, animation = AN.Shake, depthPct = 8f, depthColor = black,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.Glitch, transOut = TR.ZoomIn, accentAnim = AN.Slam, accentScale = 1.4f, accentColor = lime)),
        SubPreset("Cinema", "Retenção", "Serifa elegante surgindo do desfoque; o destaque acende como luz.",
            SubtitleStyle(fontId = "playfair_italic", sizePct = 5.6f, uppercase = false, strokePct = 0f, shadow = true, color = butter, activeColor = white,
                animation = AN.BlurIn, maxWordsPerLine = 4, maxLines = 2, positionY = 0.64f, transIn = TR.Blur, transOut = TR.Fade, transMs = 420,
                accentAnim = AN.Glow, accentScale = 1.35f, accentColor = 0xFFF5B63B.toInt())),
        SubPreset("Estouro", "Retenção", "Cada letra estoura em sequência; o destaque estica e volta.",
            SubtitleStyle(fontId = "poppins_black", sizePct = 5.8f, strokePct = 12f, activeColor = pink, animation = AN.LetterPop,
                maxWordsPerLine = 2, maxLines = 2, positionY = 0.62f, transIn = TR.Bounce, transOut = TR.Fade, accentAnim = AN.Elastic, accentScale = 1.45f, accentColor = pink)),
        SubPreset("Riscado", "Retenção", "Fala direta, palavra por palavra; o destaque é riscado como correção.",
            SubtitleStyle(fontId = "montserrat_bold", sizePct = 5.2f, strokePct = 9f, activeColor = white, animation = AN.Reveal,
                maxWordsPerLine = 3, maxLines = 2, positionY = 0.64f, transIn = TR.Up, transOut = TR.Down, accentAnim = AN.Strike, accentScale = 1.2f, accentColor = white)),
    )

    /** Destaques variados para os modelos que não definem o seu (cada modelo puxa um diferente). */
    private val heroes = listOf(AN.Rebound, AN.Slam, AN.Echo, AN.Circle, AN.Bounce, AN.Zoom, AN.FlipUp, AN.Elastic, AN.Door, AN.Drop3D, AN.Glow, AN.Jelly, AN.Stretch, AN.Scramble, AN.Swing, AN.Spin)

    /**
     * O estilo que um modelo aplica de verdade: o visual do texto e o das palavras de
     * destaque (cor, tamanho e animação próprios). A miniatura usa o mesmo, então o que se vê
     * no card é o que vai para o vídeo.
     */
    fun applied(p: SubPreset): SubtitleStyle {
        val ps = p.style
        val i = all.indexOf(p).coerceAtLeast(0)
        val hero = ps.accentAnim ?: heroes.filter { it != ps.animation }[i % (heroes.size - 1)]
        return ps.copy(
            emphasis = false, templateId = p.name,
            accentColor = ps.accentColor ?: if (ps.emphasis) ps.emphasisColor else ps.activeColor,
            accentScale = if (ps.accentAnim != null) ps.accentScale else maxOf(1.3f, if (ps.emphasis) ps.emphasisScale else 1.3f),
            accentAnim = hero,
        )
    }

    val all: List<SubPreset> = retention + classic.filter { it.category == "Em alta" } + fresh + classic.filter { it.category != "Em alta" }

    val categories get() = all.map { it.category }.distinct()

    /** Frase de exemplo para as miniaturas dos estilos. */
    fun sample(style: SubtitleStyle): SubtitleDoc {
        // a última palavra é destaque: o card mostra também o visual do destaque
        val words = listOf("Assim", "fica", "sua", "legenda").mapIndexed { i, w -> SubWord(w, i * 400L, i * 400L + 380, style = if (i == 3) WordStyle(accent = true) else WordStyle()) }
        return SubtitleDoc(words, style.copy(positionX = 0.5f, positionY = 0.5f, maxLines = 1, maxWordsPerLine = maxOf(2, style.maxWordsPerLine)))
    }
}


/**
 * "Aparece junto com a anterior": no desenho, a palavra marcada entra no mesmo instante da
 * anterior (em cadeia: três palavras marcadas entram todas com a primeira). O tempo original
 * fica guardado; desmarcar volta ao normal.
 */
object TogetherTiming {
    private var lastIn: SubtitleDoc? = null
    private var lastOut: SubtitleDoc? = null

    @Synchronized
    fun resolve(doc: SubtitleDoc): SubtitleDoc {
        if (doc === lastIn) return lastOut!!
        val out = if (doc.words.none { it.withPrev }) doc else {
            val ws = doc.words.toMutableList()
            for (i in 1 until ws.size) {
                val w = ws[i]
                if (w.withPrev && ws[i - 1].startMs < w.startMs) ws[i] = w.copy(startMs = ws[i - 1].startMs)
            }
            doc.copy(words = ws)
        }
        lastIn = doc; lastOut = out
        return out
    }
}
