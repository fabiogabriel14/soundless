package com.soundless.app.core

/** Como o título de gancho entra na tela. */
enum class HookAnim {
    Pop, Slam, Type, Fade, Slide, Drop,
    /** Máquina de escrever: letra por letra, com cursor piscando. */
    Typewriter,
    /** TV antiga: liga com chiado (tremor, cores separadas, piscadas) e fica com falhas leves. */
    OldTv,
    /** Letras surgem uma a uma subindo (combina com arco-íris). */
    Letters,
    /** O texto gira até o lugar (combina com o arco). */
    Spin,
}

/** Forma do fundo do título. */
enum class HookShape { None, Box, Pill, Banner, Underline }

/**
 * Visual de um título de gancho (o texto grande dos primeiros segundos que segura
 * quem está rolando o feed). Tamanho em % da altura do vídeo.
 */
data class HookStyle(
    val id: String,
    val name: String,
    val fontId: String,
    val sizePct: Float = 6.2f,
    val color: Int = 0xFFFFFFFF.toInt(),
    val shape: HookShape = HookShape.None,
    val bg: Int = 0xFF000000.toInt(),
    val strokePct: Float = 0f,
    val strokeColor: Int = 0xFF000000.toInt(),
    val uppercase: Boolean = true,
    val anim: HookAnim = HookAnim.Pop,
    /** Cor da última palavra (null = mesma cor). Ex.: "3 ERROS QUE *TODO MUNDO COMETE*". */
    val accent: Int? = null,
    /** Inclinação em graus. */
    val rotation: Float = 0f,
    val shadow: Boolean = true,
    val maxWordsPerLine: Int = 3,
    /** Brilho neon na cor do texto. */
    val glow: Boolean = false,
    /** Texto em arco: abertura total em graus (0 = reto). */
    val arc: Float = 0f,
    /** Cada letra numa cor do arco-íris. */
    val rainbow: Boolean = false,
)

object HookStyles {
    private const val W = 0xFFFFFFFF.toInt()
    private const val K = 0xFF111111.toInt()
    private const val Y = 0xFFFFD43B.toInt()
    private const val R = 0xFFE11D48.toInt()

    val all = listOf(
        // efeitos de título "aesthetic"
        HookStyle("arco", "Texto em arco", "playfair_italic", sizePct = 6.4f, color = 0xFF5CE1E6.toInt(), uppercase = false,
            anim = HookAnim.Spin, glow = true, arc = 80f, shadow = false, maxWordsPerLine = 6),
        HookStyle("arcoiris", "Arco-íris", "instrument_italic", sizePct = 7.4f, uppercase = false,
            anim = HookAnim.Letters, glow = true, rainbow = true, shadow = false, maxWordsPerLine = 3),
        HookStyle("maquina", "Máquina de escrever", "plex_mono", sizePct = 5.2f, uppercase = false,
            anim = HookAnim.Typewriter, glow = true, shadow = false, maxWordsPerLine = 4),
        HookStyle("tv", "TV antiga", "playfair_italic", sizePct = 7.6f, uppercase = false,
            anim = HookAnim.OldTv, glow = true, shadow = false, maxWordsPerLine = 3),
        HookStyle("faixa", "Faixa amarela", "montserrat_black", color = K, shape = HookShape.Box, bg = Y, shadow = false),
        HookStyle("contorno", "Contorno", "anton", sizePct = 8f, strokePct = 16f, anim = HookAnim.Slam, accent = Y),
        HookStyle("alerta", "Alerta", "archivo_black", color = W, shape = HookShape.Banner, bg = R, rotation = -3f, anim = HookAnim.Slam),
        HookStyle("pilula", "Pílula", "tiktok_sans", sizePct = 5.2f, color = K, shape = HookShape.Pill, bg = W, uppercase = false, shadow = false, maxWordsPerLine = 4),
        HookStyle("noticia", "Notícia", "oswald", sizePct = 5.6f, color = W, shape = HookShape.Box, bg = 0xFF1D4ED8.toInt(), anim = HookAnim.Slide, maxWordsPerLine = 4),
        HookStyle("caderno", "Escrito à mão", "marker", sizePct = 6.6f, color = Y, uppercase = false, anim = HookAnim.Type, strokePct = 8f, maxWordsPerLine = 4),
        HookStyle("elegante", "Elegante", "playfair_italic", sizePct = 6.4f, uppercase = false, anim = HookAnim.Fade, accent = 0xFFFFF1B5.toInt(), maxWordsPerLine = 4),
        HookStyle("sublinhado", "Sublinhado", "montserrat_black", sizePct = 6f, shape = HookShape.Underline, bg = Y, anim = HookAnim.Pop),
        HookStyle("neon", "Neon", "unbounded", sizePct = 5.4f, color = 0xFF5CE1E6.toInt(), anim = HookAnim.Fade, shadow = true),
        HookStyle("impacto", "Impacto vermelho", "bebas", sizePct = 9f, color = W, accent = R, strokePct = 10f, anim = HookAnim.Slam),
        HookStyle("minimal", "Minimal", "inter", sizePct = 5f, uppercase = false, anim = HookAnim.Fade, maxWordsPerLine = 5),
        HookStyle("caixa_preta", "Caixa preta", "space_grotesk", sizePct = 5.2f, color = W, shape = HookShape.Box, bg = 0xE6000000.toInt(), anim = HookAnim.Type, maxWordsPerLine = 4),
        HookStyle("quadrinho", "Quadrinho", "bangers", sizePct = 8f, color = Y, strokePct = 18f, rotation = -4f, anim = HookAnim.Drop),
        HookStyle("verde", "Dinheiro", "kanit_black", sizePct = 6.6f, color = W, accent = 0xFF22C55E.toInt(), strokePct = 12f, anim = HookAnim.Pop),
        HookStyle("rosa", "Fofo", "fredoka", sizePct = 6.2f, color = W, shape = HookShape.Pill, bg = 0xFFF472B6.toInt(), uppercase = false, anim = HookAnim.Drop, shadow = false),
        HookStyle("cinema", "Cinema", "cinzel", sizePct = 5f, color = 0xFFE8C66A.toInt(), anim = HookAnim.Fade),
    )

    fun byId(id: String) = all.firstOrNull { it.id == id } ?: all.first { it.id == "faixa" }

    /**
     * Sugere um gancho a partir do começo da fala: a primeira frase, curta (até 7 palavras).
     */
    fun suggest(doc: SubtitleDoc): String {
        val words = doc.words.take(14)
        if (words.isEmpty()) return "Assista até o final"
        val out = mutableListOf<String>()
        for (w in words) {
            out += w.text.trim()
            if (w.text.trimEnd().lastOrNull()?.let { it in ".!?…" } == true || out.size >= 7) break
        }
        return out.joinToString(" ").trimEnd('.', ',', ';', ':')
    }
}
