package com.soundless.app.core

/**
 * Tema do modo dinâmico: estilo base das palavras comuns + par de fonte/cores/efeito
 * para as palavras de ênfase. Os pares seguem combinações clássicas de tipografia
 * cinética: sem serifa + serifa itálica, condensada + display, etc.
 */
data class DynamicTheme(
    val id: String,
    val name: String,
    val note: String,
    val base: SubtitleStyle,
    val accentFont: String,
    val accentColors: List<Int>,
    val accentScale: Float,
    val accentAnim: SubAnimation,
    val accentUpper: Boolean? = null,
    /** Entrada própria do bloco (null = a do tema pela posição). */
    val transIn: SubTransition? = null,
    /** Destaques passam por trás da pessoa (palavra gigante atrás da cabeça). */
    val accentBehind: Boolean = false,
)

enum class Energy(val label: String) { Low("Sutil"), Mid("Média"), High("Alta") }

object DynamicThemes {
    private const val W = 0xFFFFFFFF.toInt()
    private const val BUTTER = 0xFFFFF1B5.toInt()
    private const val YELLOW = 0xFFFFD43B.toInt()


    /** Base comum da família "Aesthetic": frase fina com brilho, fantasma até ser dita, linhas escalonadas. */
    private fun aesthetic(font: String = "inter_regular", size: Float = 5.0f) = SubtitleStyle(
        fontId = font, sizePct = size, uppercase = false, strokePct = 0f, shadow = false, glow = true,
        color = W, activeColor = W, animation = SubAnimation.Ghost, positionY = 0.55f, stagger = true,
    )

    /** Títulos aesthetic: serifa itálica em neon + frase fina que acende palavra a palavra. */
    val aestheticThemes = listOf(
        DynamicTheme("ae_verde", "Aesthetic Verde", "Frase fina que acende + itálico verde neon.",
            aesthetic(), "instrument_italic", listOf(0xFF4ADE80.toInt(), 0xFFC6F432.toInt()), 2.4f, SubAnimation.BlurIn,
            accentUpper = false, transIn = SubTransition.Blur),
        DynamicTheme("ae_violeta", "Aesthetic Violeta", "Itálico violeta com brilho, linhas encavaladas.",
            aesthetic(), "playfair_italic", listOf(0xFFA855F7.toInt(), 0xFFC084FC.toInt()), 2.2f, SubAnimation.BlurIn,
            accentUpper = false, transIn = SubTransition.Blur),
        DynamicTheme("ae_oldtv", "Aesthetic TV antiga", "Itálico branco que acende piscando como TV velha.",
            aesthetic(), "playfair_italic", listOf(W), 2.3f, SubAnimation.Flicker,
            accentUpper = false, transIn = SubTransition.Blur),
        DynamicTheme("ae_dourado", "Aesthetic Dourado", "Serifa clássica + Cinzel dourada brilhante.",
            aesthetic("garamond", 5.3f), "cinzel", listOf(0xFFF5C542.toInt()), 1.9f, SubAnimation.BlurIn,
            accentUpper = true, transIn = SubTransition.Blur),
    )

    /**
     * Letreiro: composição em camadas. O destaque fica grande ATRÁS e a frase, em outra fonte,
     * cruza por cima dele; sombra dura e uma leve inclinação dão o ar de arte feita à mão.
     */
    private fun letter(font: String, size: Float, color: Int = W, upper: Boolean = false, depth: Float = 0f, overlap: Float, hollow: Boolean = false, tilt: Float = 0f, anim: SubAnimation = SubAnimation.Pop) =
        SubtitleStyle(fontId = font, sizePct = size, uppercase = upper, strokePct = 0f, shadow = true, color = color, activeColor = color,
            animation = anim, positionY = 0.58f, depthPct = depth, depthColor = 0xFF0B0B0B.toInt(),
            overlapPct = overlap, accentHollow = hollow, accentTilt = tilt)

    /**
     * Biblioteca de letreiros: cada modelo é uma composição completa (fonte da frase, fonte do
     * destaque, elemento gráfico, entrada letra a letra e saída coreografada), inspirada nos
     * padrões que mais seguram atenção em vídeos curtos: barra de manchete, placa de placar,
     * terminal digitando, régua de cinema, carimbo, tubo de neon, colagem com fita e volume 3D.
     */
    private fun model(font: String, size: Float, color: Int = W, upper: Boolean = false, anim: SubAnimation = SubAnimation.Fade,
                      deco: String? = null, decoColor: Int? = null, exit: Boolean = false, stroke: Float = 0f, glow: Boolean = false,
                      depth: Float = 0f, overlap: Float = 0f, tilt: Float = 0f, y: Float = 0.6f,
                      exitStyle: Int = 1, loop: Int = 0, strokeColor: Int = 0xFF000000.toInt()) =
        SubtitleStyle(fontId = font, sizePct = size, uppercase = upper, strokePct = stroke, strokeColor = strokeColor, shadow = !glow, glow = glow,
            color = color, activeColor = color, animation = anim, positionY = y, accentDeco = deco, decoColor = decoColor,
            wordExit = exit, exitStyle = exitStyle, accentLoop = loop, depthPct = depth, depthColor = 0xFF140A06.toInt(), overlapPct = overlap, accentTilt = tilt, transMs = 380)

    private const val INK = 0xFF111111.toInt()
    private const val GOLD = 0xFFE8C66A.toInt()

    /** Letreiros de impacto: gibi, oferta, estouro, tremor. Chegam batendo e saem espalhando. */
    val impactThemes = listOf(
        DynamicTheme("lt_pow", "Pow", "Explosão de gibi atrás do destaque, palavras saem voando.",
            model("bangers", 4.8f, upper = true, stroke = 10f, deco = "burst", decoColor = YELLOW, exit = true, exitStyle = 6, loop = 3),
            "bangers", listOf(0xFFE5484D.toInt()), 2.4f, SubAnimation.Slam, accentUpper = true, transIn = SubTransition.Pop),
        DynamicTheme("lt_estouro", "Estouro", "O destaque bate e solta traços de impacto em volta.",
            model("montserrat_bold", 4.4f, upper = true, stroke = 8f, deco = "sparks", decoColor = YELLOW, exit = true, exitStyle = 6, loop = 3),
            "anton", listOf(YELLOW, W), 2.7f, SubAnimation.Slam, accentUpper = true, transIn = SubTransition.Pop),
        DynamicTheme("lt_oferta", "Oferta", "Faixa vermelha inclinada com o destaque amarelo pulsando.",
            model("oswald", 4.6f, upper = true, stroke = 6f, deco = "ribbon", decoColor = 0xFFE11D2E.toInt(), exit = true, exitStyle = 2, tilt = -5f, loop = 2),
            "anton", listOf(YELLOW), 2.6f, SubAnimation.Slam, accentUpper = true, transIn = SubTransition.ZoomOut),
        DynamicTheme("lt_gibi", "Gibi", "Letras de gibi com volume caindo em cascata.",
            model("bangers", 4.8f, upper = true, stroke = 12f, depth = 6f, exit = true, exitStyle = 1, loop = 4),
            "bangers", listOf(YELLOW, 0xFF5CE1E6.toInt()), 2.6f, SubAnimation.Cascade, accentUpper = true, transIn = SubTransition.Bounce),
        DynamicTheme("lt_tremor", "Tremor", "Destaque amarelo que bate e fica tremendo.",
            model("montserrat_bold", 4.6f, upper = true, stroke = 10f, exit = true, exitStyle = 6, loop = 3),
            "montserrat_black", listOf(YELLOW), 2.3f, SubAnimation.Slam, accentUpper = true, transIn = SubTransition.Glitch),
        DynamicTheme("lt_bloco", "Bloco", "Bloco amarelo chapado com sombra preta, estilo brutalista.",
            model("archivo_black", 4.2f, upper = true, deco = "brutal", decoColor = YELLOW, exit = true, exitStyle = 1),
            "archivo_black", listOf(INK), 2.0f, SubAnimation.Drop, accentUpper = true, transIn = SubTransition.Down),
        DynamicTheme("lt_tabloide", "Tabloide", "Manchete de jornal popular: branco sobre faixa vermelha.",
            model("alfa_slab", 3.9f, upper = true, deco = "plate", decoColor = 0xFFE11D2E.toInt(), exit = true, exitStyle = 2),
            "alfa_slab", listOf(W), 2.2f, SubAnimation.ZoomOut, accentUpper = true, transIn = SubTransition.Down),
        DynamicTheme("lt_faixa", "Faixa", "Fita branca corta a tela inclinada; as palavras deslizam para fora.",
            model("montserrat_bold", 4.3f, upper = true, deco = "ribbon", decoColor = W, exit = true, exitStyle = 5),
            "anton", listOf(INK), 2.2f, SubAnimation.Wipe, accentUpper = true, transIn = SubTransition.Left),
    )

    /** Letreiros gráficos: balão, figurinha, marca-texto, visor, seta, sublinhado, holofote. */
    val graphicThemes = listOf(
        DynamicTheme("lt_balao", "Balão", "O destaque aparece num balão de fala que cresce do rabinho.",
            model("dm_sans", 4.4f, deco = "bubble", decoColor = W, exit = true, exitStyle = 3, loop = 1),
            "bangers", listOf(INK), 2.2f, SubAnimation.Pop, accentUpper = true, transIn = SubTransition.Pop),
        DynamicTheme("lt_figurinha", "Figurinha", "Adesivo branco torto com sombra dura, balançando.",
            model("titan_one", 4.4f, stroke = 10f, deco = "sticker", decoColor = W, exit = true, exitStyle = 3, loop = 4, tilt = -4f),
            "titan_one", listOf(0xFFFF4FA3.toInt()), 2.1f, SubAnimation.Elastic, accentUpper = false, transIn = SubTransition.Bounce),
        DynamicTheme("lt_marcador", "Marcador", "Marca-texto rosa passado na hora atrás do itálico.",
            model("dm_sans", 4.6f, deco = "marker", decoColor = 0xFFFF5A8A.toInt(), exit = true, exitStyle = 4),
            "dm_serif_italic", listOf(W), 2.2f, SubAnimation.Rise, accentUpper = false, transIn = SubTransition.Blur),
        DynamicTheme("lt_visor", "Visor", "Cantos de câmera fecham sobre a palavra, que pulsa.",
            model("space_grotesk", 4.2f, upper = true, deco = "corners", decoColor = W, exit = true, exitStyle = 4, loop = 2),
            "space_grotesk", listOf(W), 2.2f, SubAnimation.ZoomOut, accentUpper = true, transIn = SubTransition.ZoomIn),
        DynamicTheme("lt_seta", "Seta", "Uma seta desenhada à mão aponta para o destaque.",
            model("patrick", 4.8f, deco = "arrow", decoColor = YELLOW, exit = true, exitStyle = 1),
            "kaushan", listOf(YELLOW), 2.3f, SubAnimation.BlurIn, accentUpper = false, transIn = SubTransition.Fade),
        DynamicTheme("lt_sublinhado", "Sublinhado", "Dois traços laranja riscam embaixo do itálico.",
            model("inter", 4.4f, deco = "underline", decoColor = 0xFFFF8A3D.toInt(), exit = true, exitStyle = 4),
            "playfair_italic", listOf(W), 2.3f, SubAnimation.Rise, accentUpper = false, transIn = SubTransition.Blur),
        DynamicTheme("lt_holofote", "Holofote", "Luz quente acende atrás da palavra principal.",
            model("raleway", 4.0f, deco = "spot", decoColor = 0xFFFFE7A0.toInt(), exit = true, exitStyle = 4, loop = 2),
            "abril", listOf(W), 2.4f, SubAnimation.BlurIn, accentUpper = false, transIn = SubTransition.Blur),
        DynamicTheme("lt_decodificar", "Decodificar", "Letras embaralhadas viram a palavra certa dentro do visor.",
            model("space_grotesk", 4.0f, upper = true, deco = "corners", decoColor = 0xFF4ADE80.toInt(), exit = true, exitStyle = 4),
            "space_grotesk", listOf(0xFF4ADE80.toInt()), 2.2f, SubAnimation.Scramble, accentUpper = true, transIn = SubTransition.Glitch),
    )

    /** Letreiros letra a letra: onda, montagem, voo, partir, VHS, synthwave, gelatina, joia. */
    val letterThemes = listOf(
        DynamicTheme("lt_onda", "Onda", "Letras sobem girando em onda; as palavras saem para cima.",
            model("poppins_bold", 4.4f, exit = true, exitStyle = 2, loop = 1),
            "poppins_black", listOf(0xFF5CE1E6.toInt(), 0xFFF472B6.toInt()), 2.3f, SubAnimation.LetterWave, accentUpper = true, transIn = SubTransition.Up),
        DynamicTheme("lt_montagem", "Montagem", "Letras espalhadas voam e montam a palavra; saem se espalhando.",
            model("inter", 4.4f, upper = true, exit = true, exitStyle = 6),
            "unbounded", listOf(W, YELLOW), 2.0f, SubAnimation.Assemble, accentUpper = true, transIn = SubTransition.Fade),
        DynamicTheme("lt_voo", "Voo", "Cada letra sobe desfocada e fica nítida.",
            model("outfit", 4.4f, exit = true, exitStyle = 2),
            "syne", listOf(W, 0xFFC6F432.toInt()), 2.4f, SubAnimation.LetterFly, accentUpper = true, transIn = SubTransition.Up),
        DynamicTheme("lt_partir", "Partir", "A palavra chega partida ao meio e as metades se encaixam.",
            model("inter", 4.4f, upper = true, exit = true, exitStyle = 5),
            "anton", listOf(W, 0xFFFF6B2C.toInt()), 2.8f, SubAnimation.Split, accentUpper = true, transIn = SubTransition.Fade),
        DynamicTheme("lt_vhs", "VHS", "Fita antiga: cor separada, tremor e saída que dissolve.",
            model("vt323", 5.2f, upper = true, exit = true, exitStyle = 4, loop = 3),
            "vt323", listOf(W), 3.0f, SubAnimation.Glitch, accentUpper = true, transIn = SubTransition.Glitch),
        DynamicTheme("lt_synth", "Synthwave", "Letras voando com brilho roxo e luz atrás.",
            model("orbitron", 3.8f, upper = true, glow = true, deco = "spot", decoColor = 0xFFA855F7.toInt(), exit = true, exitStyle = 2),
            "orbitron", listOf(0xFFFF4FD8.toInt(), 0xFF5CE1E6.toInt()), 2.0f, SubAnimation.LetterFly, accentUpper = true, transIn = SubTransition.Blur),
        DynamicTheme("lt_gelatina", "Gelatina", "Rosa com contorno grosso, estica e fica pulsando.",
            model("fredoka", 4.6f, stroke = 12f, strokeColor = 0xFF7A1F4D.toInt(), exit = true, exitStyle = 3, loop = 2),
            "titan_one", listOf(0xFFFFB3D9.toInt()), 2.3f, SubAnimation.Jelly, accentUpper = false, transIn = SubTransition.Elastic),
        DynamicTheme("lt_joia", "Joia", "Caligrafia dourada letra a letra com sublinhado fino.",
            model("cinzel", 3.8f, upper = true, deco = "underline", decoColor = GOLD, exit = true, exitStyle = 4),
            "great_vibes", listOf(GOLD), 2.6f, SubAnimation.LetterFly, accentUpper = false, transIn = SubTransition.Blur),
    )

    val letteringThemes = listOf(
        DynamicTheme("lt_manchete", "Manchete", "Barra vermelha corre atrás do destaque; as palavras saem uma a uma.",
            model("montserrat_bold", 4.3f, upper = true, deco = "plate", decoColor = 0xFFE11D2E.toInt(), exit = true),
            "anton", listOf(W), 2.3f, SubAnimation.Wipe, accentUpper = true, transIn = SubTransition.Up),
        DynamicTheme("lt_placar", "Placar", "Letras viram uma a uma como placa de estádio.",
            model("barlow_cond", 5.0f, upper = true, stroke = 8f, deco = "plate", decoColor = 0xFF111111.toInt()),
            "bebas", listOf(YELLOW), 2.6f, SubAnimation.LetterFlip, accentUpper = true, transIn = SubTransition.FlipX),
        DynamicTheme("lt_terminal", "Terminal", "Texto verde digitado com cursor piscando.",
            model("plex_mono", 3.9f, color = 0xFF4ADE80.toInt(), anim = SubAnimation.Typewriter, deco = "cursor", glow = true),
            "vt323", listOf(0xFFB9FBC0.toInt()), 2.8f, SubAnimation.Typewriter, accentUpper = true, transIn = SubTransition.Glitch),
        DynamicTheme("lt_cinema", "Cinema", "Letras douradas se juntam entre duas linhas finas.",
            model("garamond", 4.6f, deco = "rule", decoColor = 0xFFE8C66A.toInt()),
            "cinzel", listOf(0xFFE8C66A.toInt()), 2.1f, SubAnimation.Tracking, accentUpper = true, transIn = SubTransition.Blur),
        DynamicTheme("lt_carimbo2", "Carimbo", "Destaque vermelho batido com moldura de carimbo.",
            model("marker", 4.6f, deco = "stamp", exit = true, tilt = -5f),
            "black_ops", listOf(0xFFE5484D.toInt()), 2.3f, SubAnimation.Slam, accentUpper = true, transIn = SubTransition.Pop),
        DynamicTheme("lt_neon", "Neon", "Tubo de neon pisca e acende em volta da palavra.",
            model("outfit", 4.4f, glow = true, deco = "frame", decoColor = 0xFF5CE1E6.toInt()),
            "monoton", listOf(0xFFFF4FD8.toInt()), 1.7f, SubAnimation.Flicker, accentUpper = true, transIn = SubTransition.Fade),
        DynamicTheme("lt_colagem", "Colagem", "Palavra recortada sobre fita adesiva, letras batendo.",
            model("dm_sans", 4.4f, deco = "tape", decoColor = 0xFFFFE066.toInt(), exit = true, tilt = -3f),
            "abril", listOf(0xFF111111.toInt()), 2.2f, SubAnimation.LetterSlam, accentUpper = true, transIn = SubTransition.Left),
        DynamicTheme("lt_profundo", "Profundo", "Destaque laranja com volume, letras virando em 3D uma a uma.",
            model("inter", 4.4f, depth = 6f, overlap = 30f, exit = true),
            "anton", listOf(0xFFFF6B2C.toInt(), YELLOW), 3.0f, SubAnimation.LetterFlip, accentUpper = true, transIn = SubTransition.FlipX),
    )

    /** Letreiros antigos: fora da lista, mas projetos salvos com eles continuam abrindo. */
    val legacyLettering = listOf(
        DynamicTheme("lt_carimbo", "Carimbo", "Palavra amarela gigante e frase manuscrita por cima.",
            letter("kaushan", 5.4f, depth = 5f, overlap = 62f, tilt = -4f), "anton", listOf(YELLOW, W), 3.2f, SubAnimation.Slam,
            accentUpper = true, transIn = SubTransition.Pop),
        DynamicTheme("lt_fantasma", "Fantasma", "Destaque vazado ao fundo, frase firme na frente.",
            letter("montserrat_bold", 4.4f, upper = true, overlap = 34f, hollow = true), "anton", listOf(W, YELLOW), 3.3f, SubAnimation.ZoomOut,
            accentUpper = true, transIn = SubTransition.Fade),
        DynamicTheme("lt_capa", "Capa", "Serifa de capa de revista com caligrafia rosa cruzando.",
            letter("great_vibes", 5.6f, color = 0xFFF9A8D4.toInt(), overlap = 55f, anim = SubAnimation.Rise), "abril", listOf(0xFFFFF4E6.toInt()), 2.6f, SubAnimation.Rise,
            accentUpper = true, transIn = SubTransition.Blur),
        DynamicTheme("lt_rua", "Rua", "Pincel branco sobre letra alta laranja com sombra dura.",
            letter("marker", 4.6f, depth = 7f, overlap = 36f, tilt = 3f), "big_shoulders", listOf(0xFFFF8A3D.toInt(), YELLOW), 2.9f, SubAnimation.Slam,
            accentUpper = true, transIn = SubTransition.Up),
        DynamicTheme("lt_poster", "Pôster", "Contorno vermelho enorme atrás do texto branco.",
            letter("anton", 4.6f, upper = true, depth = 4f, overlap = 32f, hollow = true), "bebas", listOf(0xFFEF4444.toInt()), 3.5f, SubAnimation.Zoom,
            accentUpper = true, transIn = SubTransition.ZoomOut),
        DynamicTheme("lt_assinatura", "Assinatura", "Dourado clássico com a frase escrita à mão por cima.",
            letter("great_vibes", 5.8f, overlap = 45f, anim = SubAnimation.Fade), "cinzel", listOf(0xFFE8C66A.toInt()), 2.3f, SubAnimation.BlurIn,
            accentUpper = true, transIn = SubTransition.Blur),
    )

    /** Temas 3D: palavras que entram em perspectiva; "Parede 3D" cola a legenda no cenário. */
    val threeDThemes = listOf(
        DynamicTheme("parede", "Parede 3D", "Colada no cenário, anda com a câmera. Em perspectiva.",
            SubtitleStyle(fontId = "anton", sizePct = 7.2f, uppercase = true, strokePct = 0f, shadow = true, color = W, activeColor = W,
                animation = SubAnimation.Unfold, positionY = 0.42f, depthPct = 9f, depthColor = 0xFF151515.toInt(), wall3d = true),
            "anton", listOf(0xFFF2B84B.toInt(), W), 1.5f, SubAnimation.Door, accentUpper = true, transIn = SubTransition.Fade),
        DynamicTheme("porta", "Porta 3D", "Cada destaque gira como uma porta.",
            SubtitleStyle(fontId = "inter", sizePct = 5.6f, uppercase = false, strokePct = 0f, shadow = true, color = W, activeColor = W,
                animation = SubAnimation.FlipUp, positionY = 0.62f, depthPct = 5f, depthColor = 0xFF101010.toInt()),
            "anton", listOf(0xFF38BDF8.toInt(), 0xFFF2B84B.toInt()), 1.9f, SubAnimation.Door, accentUpper = true, transIn = SubTransition.Fade),
        DynamicTheme("queda", "Queda 3D", "Destaques caem do alto girando, com peso.",
            SubtitleStyle(fontId = "inter", sizePct = 5.4f, uppercase = false, strokePct = 0f, shadow = true, color = W, activeColor = W,
                animation = SubAnimation.ZoomOut, positionY = 0.62f),
            "anton", listOf(0xFFFF5A1F.toInt(), W), 2.0f, SubAnimation.Drop3D, accentUpper = true, transIn = SubTransition.Fade),
        DynamicTheme("cabeca", "Atrás da cabeça", "Destaque gigante, translúcido, passando por trás de você.",
            SubtitleStyle(fontId = "inter", sizePct = 4.6f, uppercase = true, strokePct = 0f, shadow = true, color = W, activeColor = W,
                animation = SubAnimation.Fade, positionY = 0.3f),
            "anton", listOf(0xE6FFFFFF.toInt()), 3.4f, SubAnimation.ZoomOut, accentUpper = true, transIn = SubTransition.Fade, accentBehind = true),
    )

    private fun clean(size: Float = 5.0f, y: Float = 0.62f, active: Int = W, font: String = "inter") = SubtitleStyle(
        fontId = font, sizePct = size, uppercase = false, strokePct = 0f, shadow = true, color = W, activeColor = active,
        animation = SubAnimation.Fade, positionY = y,
    )

    /** Destaques com efeito próprio: rebote, circulado, riscado, eco, duas camadas. */
    val markThemes = listOf(
        DynamicTheme("rebote", "Rebote neon", "Destaque amarelo que quica e acende.",
            clean(), "inter", listOf(0xFFFFD60A.toInt()), 1.9f, SubAnimation.Rebound, accentUpper = false, transIn = SubTransition.Fade),
        DynamicTheme("circulado", "Circulado", "Um traço laranja circula a palavra que importa.",
            clean(active = 0xFFFF8A1F.toInt()), "anton", listOf(0xFFFFF4D6.toInt()), 1.7f, SubAnimation.Circle, accentUpper = true, transIn = SubTransition.Fade),
        DynamicTheme("riscado", "Riscado", "A palavra é riscada em vermelho na hora.",
            clean(), "anton", listOf(W), 1.7f, SubAnimation.Strike, accentUpper = true, transIn = SubTransition.Fade),
        DynamicTheme("eco", "Eco vermelho", "Destaque vermelho com um reflexo desfocado.",
            clean(), "inter", listOf(0xFFFF3B3B.toInt()), 2.0f, SubAnimation.Echo, accentUpper = false, transIn = SubTransition.Blur),
        DynamicTheme("verde", "Verde suave", "Palavra verde em caixa-alta com brilho; frase branca embaixo.",
            clean(size = 4.6f), "anton", listOf(0xFF4ADE80.toInt()), 2.0f, SubAnimation.BlurIn, accentUpper = true, transIn = SubTransition.Blur),
        DynamicTheme("ouro", "Itálico dourado", "Itálico clássico dourado que entra desfocado.",
            clean(), "playfair_italic", listOf(0xFFF5B63B.toInt()), 2.1f, SubAnimation.BlurIn, accentUpper = true, transIn = SubTransition.Blur),
    )

    val all get() = groups.flatMap { it.second } + legacyLettering

    /** Temas por grupo, na ordem em que aparecem na tela. */
    val groups by lazy { listOf(
        "Letreiro" to letteringThemes,
        "Letreiro de impacto" to impactThemes,
        "Letreiro gráfico" to graphicThemes,
        "Letreiro letra a letra" to letterThemes,
        "3D" to threeDThemes,
        "Destaque com efeito" to markThemes,
        "Por assunto" to classicThemes,
        "Aesthetic" to aestheticThemes,
    ) }

    val classicThemes = listOf(
        DynamicTheme(
            "maloca", "Maloca", "Texto forte + palavra tônica na fonte do logo da Maloca, em vermelho.",
            SubtitleStyle(fontId = "anton", sizePct = 4.8f, strokePct = 12f, strokeColor = 0xFF1A0705.toInt(), color = W, activeColor = W,
                animation = SubAnimation.Fade, positionY = 0.6f),
            "maloca", listOf(0xFFD82526.toInt()), 2.0f, SubAnimation.Slam, accentUpper = true,
        ),
        DynamicTheme(
            "editorial", "Editorial", "Sem serifa limpa + serifa itálica nas palavras de peso.",
            SubtitleStyle(fontId = "inter", sizePct = 4.6f, uppercase = false, strokePct = 0f, shadow = true,
                color = W, activeColor = W, animation = SubAnimation.Fade, positionY = 0.58f),
            "playfair_italic", listOf(BUTTER, W), 2.1f, SubAnimation.Rise, accentUpper = false,
        ),
        DynamicTheme(
            "impacto", "Impacto", "Negrito em caixa-alta + condensada gigante que bate na tela.",
            SubtitleStyle(fontId = "montserrat_bold", sizePct = 4.8f, strokePct = 10f, color = W, activeColor = W,
                animation = SubAnimation.Fade, positionY = 0.58f),
            "anton", listOf(YELLOW, 0xFFA3E635.toInt()), 2.3f, SubAnimation.Slam, accentUpper = true,
        ),
        DynamicTheme(
            "elegante", "Elegante", "Minúsculas discretas + serifa itálica grande. Lifestyle.",
            SubtitleStyle(fontId = "tiktok_sans_medium", sizePct = 4.2f, uppercase = false, lowercase = true, strokePct = 0f,
                shadow = true, color = W, activeColor = W, animation = SubAnimation.Fade, positionY = 0.56f),
            "instrument_italic", listOf(W, BUTTER), 2.4f, SubAnimation.Zoom, accentUpper = false,
        ),
        DynamicTheme(
            "hype", "Hype", "Poppins pesada + display arredondada colorida que quica.",
            SubtitleStyle(fontId = "poppins_black", sizePct = 4.8f, strokePct = 12f, color = W, activeColor = W,
                animation = SubAnimation.Pop, positionY = 0.6f),
            "bagel", listOf(0xFFF472B6.toInt(), 0xFF5CE1E6.toInt(), YELLOW), 2.0f, SubAnimation.Bounce, accentUpper = true,
        ),
        DynamicTheme(
            "neon", "Neon", "Limpa + display larga com brilho e glitch. Tech e games.",
            SubtitleStyle(fontId = "outfit", sizePct = 4.6f, strokePct = 0f, shadow = false, glow = true,
                color = W, activeColor = W, animation = SubAnimation.Fade, positionY = 0.58f),
            "unbounded", listOf(0xFF5CE1E6.toInt(), 0xFFF472B6.toInt()), 1.9f, SubAnimation.Glitch, accentUpper = true,
        ),
        DynamicTheme(
            "manuscrito", "Manuscrito", "Texto limpo + palavra de peso escrita à mão.",
            SubtitleStyle(fontId = "dm_sans", sizePct = 4.6f, uppercase = false, strokePct = 8f, color = W, activeColor = W,
                animation = SubAnimation.Fade, positionY = 0.58f),
            "kaushan", listOf(0xFFFF8A3D.toInt(), YELLOW), 2.2f, SubAnimation.Spin, accentUpper = false,
        ),
        DynamicTheme(
            "esporte", "Esporte", "Condensada + display altíssima laranja.",
            SubtitleStyle(fontId = "barlow_cond", sizePct = 5.4f, strokePct = 10f, color = W, activeColor = W,
                animation = SubAnimation.Slide, positionY = 0.6f),
            "big_shoulders", listOf(0xFFFF8A3D.toInt(), W), 2.5f, SubAnimation.Slam, accentUpper = true,
        ),
        DynamicTheme(
            "cinema", "Cinema", "Serifa clássica + itálico dourado. Narração e storytelling.",
            SubtitleStyle(fontId = "garamond", sizePct = 4.8f, uppercase = false, strokePct = 0f, shadow = true,
                color = W, activeColor = W, animation = SubAnimation.Fade, positionY = 0.6f),
            "dm_serif_italic", listOf(0xFFE8C66A.toInt()), 2.0f, SubAnimation.Rise, accentUpper = false,
        ),
        DynamicTheme(
            "marca_texto", "Marca-texto", "Palavras ditas ganham faixa colorida; ênfase em negrito gigante.",
            SubtitleStyle(fontId = "figtree", sizePct = 4.6f, uppercase = false, strokePct = 8f, shadow = true,
                color = W, activeColor = YELLOW, animation = SubAnimation.Highlighter,
                box = SubBox.None, positionY = 0.6f),
            "red_hat", listOf(YELLOW), 1.8f, SubAnimation.Slam, accentUpper = true,
        ),
        DynamicTheme(
            "retro", "Retrô", "Arredondada + display com sombra listrada.",
            SubtitleStyle(fontId = "fredoka", sizePct = 4.8f, uppercase = false, strokePct = 12f, strokeColor = 0xFF3B0764.toInt(),
                color = W, activeColor = W, animation = SubAnimation.Drop, positionY = 0.6f),
            "bungee_shade", listOf(YELLOW, 0xFFFF8A3D.toInt()), 1.7f, SubAnimation.Bounce, accentUpper = true,
        ),
        DynamicTheme(
            "luxo", "Luxo", "Minúsculas finas + Cinzel dourada. Moda, joias, imóveis.",
            SubtitleStyle(fontId = "raleway", sizePct = 4.2f, uppercase = false, lowercase = true, strokePct = 0f, shadow = true,
                color = W, activeColor = W, animation = SubAnimation.Fade, positionY = 0.58f, letterSpacing = 0.04f),
            "cinzel", listOf(0xFFE8C66A.toInt()), 2.0f, SubAnimation.Fade, accentUpper = true,
        ),
        DynamicTheme(
            "noticia", "Notícia", "Condensada séria + Bebas vermelha que desliza.",
            SubtitleStyle(fontId = "oswald", sizePct = 4.8f, strokePct = 10f, color = W, activeColor = W,
                animation = SubAnimation.Fade, positionY = 0.62f),
            "bebas", listOf(0xFFEF4444.toInt(), W), 2.4f, SubAnimation.Slide, accentUpper = true,
        ),
        DynamicTheme(
            "fofo", "Fofo", "Arredondada em minúsculas + Pacifico rosa que quica.",
            SubtitleStyle(fontId = "nunito", sizePct = 4.6f, uppercase = false, lowercase = true, strokePct = 12f,
                strokeColor = 0xFF831843.toInt(), color = W, activeColor = W, animation = SubAnimation.Rise, positionY = 0.6f),
            "pacifico", listOf(0xFFF9A8D4.toInt(), 0xFFFDE68A.toInt()), 2.0f, SubAnimation.Bounce, accentUpper = false,
        ),
        DynamicTheme(
            "terror", "Suspense", "Texto frio + Creepster vermelha com glitch.",
            SubtitleStyle(fontId = "inter", sizePct = 4.4f, uppercase = false, strokePct = 0f, shadow = true,
                color = 0xFFE5E7EB.toInt(), activeColor = W, animation = SubAnimation.Fade, positionY = 0.6f),
            "creepster", listOf(0xFFDC2626.toInt()), 2.3f, SubAnimation.Glitch, accentUpper = true,
        ),
        DynamicTheme(
            "game", "Gamer", "Técnica + pixel verde letra a letra.",
            SubtitleStyle(fontId = "chakra", sizePct = 4.6f, strokePct = 12f, color = W, activeColor = W,
                animation = SubAnimation.Slide, positionY = 0.62f),
            "press_start", listOf(0xFF22C55E.toInt(), 0xFF5CE1E6.toInt()), 1.45f, SubAnimation.Typewriter, accentUpper = true,
        ),
        DynamicTheme(
            "podcast", "Podcast", "Leitura confortável + serifa macia itálica.",
            SubtitleStyle(fontId = "jakarta", sizePct = 4.4f, uppercase = false, strokePct = 0f, shadow = true,
                color = W, activeColor = W, animation = SubAnimation.Fade, positionY = 0.64f),
            "fraunces_italic", listOf(BUTTER, 0xFFA5F3FC.toInt()), 2.0f, SubAnimation.Rise, accentUpper = false,
        ),
        DynamicTheme(
            "motivacional", "Motivacional", "Negrito firme + pincel amarelo que bate.",
            SubtitleStyle(fontId = "league_spartan", sizePct = 4.8f, strokePct = 12f, color = W, activeColor = W,
                animation = SubAnimation.Pop, positionY = 0.6f),
            "marker", listOf(YELLOW, 0xFFFF8A3D.toInt()), 2.1f, SubAnimation.Slam, accentUpper = true,
        ),
        DynamicTheme(
            "minimal", "Minimal", "Tudo em minúsculas; a ênfase só cresce, sem cor.",
            SubtitleStyle(fontId = "inter_regular", sizePct = 4.2f, uppercase = false, lowercase = true, strokePct = 0f, shadow = true,
                color = W, activeColor = W, animation = SubAnimation.Fade, positionY = 0.56f),
            "inter", listOf(W), 1.9f, SubAnimation.Zoom, accentUpper = false,
        ),
        DynamicTheme(
            "quadrinho", "Quadrinho", "Display divertida + Bangers que explode.",
            SubtitleStyle(fontId = "lilita", sizePct = 4.8f, strokePct = 16f, color = W, activeColor = W,
                animation = SubAnimation.Pop, positionY = 0.6f),
            "bangers", listOf(YELLOW, 0xFFEF4444.toInt(), 0xFF5CE1E6.toInt()), 2.3f, SubAnimation.Bounce, accentUpper = true,
        ),
        DynamicTheme(
            "tech", "Tech", "Grotesca técnica + Orbitron ciano com glitch.",
            SubtitleStyle(fontId = "space_grotesk", sizePct = 4.5f, uppercase = false, strokePct = 0f, shadow = true,
                color = W, activeColor = W, animation = SubAnimation.Fade, positionY = 0.6f),
            "orbitron", listOf(0xFF22D3EE.toInt(), 0xFFA78BFA.toInt()), 1.8f, SubAnimation.Glitch, accentUpper = true,
        ),
        DynamicTheme(
            "romantico", "Romântico", "Texto delicado + caligrafia rosa enorme.",
            SubtitleStyle(fontId = "dm_sans", sizePct = 4.2f, uppercase = false, lowercase = true, strokePct = 0f, shadow = true,
                color = W, activeColor = W, animation = SubAnimation.Fade, positionY = 0.58f),
            "great_vibes", listOf(0xFFF9A8D4.toInt(), W), 2.7f, SubAnimation.Fade, accentUpper = false,
        ),
        DynamicTheme(
            "faroeste", "Faroeste", "Condensada + Rye cor de areia que cai.",
            SubtitleStyle(fontId = "fjalla", sizePct = 4.8f, strokePct = 12f, strokeColor = 0xFF451A03.toInt(), color = W, activeColor = W,
                animation = SubAnimation.Fade, positionY = 0.6f),
            "rye", listOf(0xFFFDE68A.toInt(), 0xFFFF8A3D.toInt()), 1.9f, SubAnimation.Drop, accentUpper = true,
        ),
        DynamicTheme(
            "dinheiro", "Dinheiro", "Para finanças: números e valores gigantes em verde.",
            SubtitleStyle(fontId = "montserrat_bold", sizePct = 4.6f, strokePct = 10f, color = W, activeColor = W,
                animation = SubAnimation.Fade, positionY = 0.6f),
            "kanit_black", listOf(0xFF22C55E.toInt(), YELLOW), 2.3f, SubAnimation.Slam, accentUpper = true,
        ),
        DynamicTheme(
            "revista", "Revista", "Minúsculas leves + Abril Fatface de capa de revista.",
            SubtitleStyle(fontId = "work_sans", sizePct = 4.3f, uppercase = false, lowercase = true, strokePct = 0f, shadow = true,
                color = W, activeColor = W, animation = SubAnimation.Fade, positionY = 0.58f),
            "abril", listOf(W, 0xFFFDA4AF.toInt()), 2.2f, SubAnimation.Rise, accentUpper = false,
        ),
        DynamicTheme(
            "anos80", "Anos 80", "Futurista + Monoton rosa neon.",
            SubtitleStyle(fontId = "exo2", sizePct = 4.6f, strokePct = 0f, shadow = false, glow = true, color = W, activeColor = W,
                animation = SubAnimation.Fade, positionY = 0.6f),
            "monoton", listOf(0xFFF472B6.toInt(), 0xFF22D3EE.toInt()), 1.8f, SubAnimation.Zoom, accentUpper = true,
        ),
        DynamicTheme(
            "caderno", "Caderno", "Letra de mão simpática + destaque rabiscado.",
            SubtitleStyle(fontId = "patrick", sizePct = 5f, uppercase = false, strokePct = 10f, strokeColor = 0xFF1E3A8A.toInt(),
                color = W, activeColor = W, animation = SubAnimation.Rise, positionY = 0.6f),
            "rock_salt", listOf(YELLOW, 0xFF93C5FD.toInt()), 1.7f, SubAnimation.Spin, accentUpper = false,
        ),
    )

    fun byId(id: String) = all.firstOrNull { it.id == id } ?: classicThemes.first()
}

/**
 * Monta a legenda dinâmica: escolhe as palavras de ênfase (fala + texto), dá a elas
 * a fonte/tamanho/cor/efeito do tema, isola cada uma em sua própria linha, divide
 * o texto em blocos curtos e varia alinhamento, posição e inclinação entre blocos.
 * O resultado é uma legenda comum, 100% editável palavra a palavra.
 */
object DynamicLayout {
    private val THEME_IN = listOf(
        SubTransition.Up, SubTransition.ZoomOut, SubTransition.Blur, SubTransition.Bounce, SubTransition.Glitch, SubTransition.Swing,
        SubTransition.Left, SubTransition.Pop, SubTransition.FlipX, SubTransition.Rise, SubTransition.Elastic, SubTransition.Wipe,
        SubTransition.Stretch, SubTransition.FlipY, SubTransition.Right, SubTransition.Down,
    )

    /**
     * [keepAccents]: usa as palavras de destaque que já existem (trocar de tema/modelo não
     * muda QUAIS palavras são destaque, só como elas aparecem). Sem nenhuma, escolhe.
     */
    fun generate(doc: SubtitleDoc, theme: DynamicTheme, energy: Energy, keepAccents: Boolean = true): SubtitleDoc {
        if (doc.words.isEmpty()) return doc
        val pre = doc.words.map { Accents.isAccent(it) }
        val reuse = keepAccents && pre.any { it }
        val blockSize = when (energy) { Energy.Low -> 5; Energy.Mid -> 4; Energy.High -> 3 }
        val threshold = when (energy) { Energy.Low -> 0.42f; Energy.Mid -> 0.32f; Energy.High -> 0.24f }

        // 1) limpa o que o modo dinâmico controla (mantém o texto corrigido)
        val words = doc.words.map {
            it.copy(style = WordStyle(), breakAfter = false, lineBreak = false, posX = null, posY = null, align = null, rotation = null, cueIn = null, cueOut = null, cueAnim = null)
        }.toMutableList()

        // 2) blocos curtos: fecha em pontuação, pausa ou tamanho máximo
        val blocks = mutableListOf<MutableList<Int>>()
        var cur = mutableListOf<Int>()
        for (i in words.indices) {
            cur += i
            val w = words[i]
            val next = words.getOrNull(i + 1)
            val gap = if (next != null) next.startMs - w.endMs else Long.MAX_VALUE
            val punct = w.text.trimEnd().lastOrNull()?.let { it in ".!?…,;:" } == true
            if (cur.size >= blockSize || gap > 450 || (punct && cur.size >= 2) || next == null) {
                blocks += cur; cur = mutableListOf()
            }
        }
        if (cur.isNotEmpty()) blocks += cur

        // 3) ênfase por bloco
        var accentCount = 0
        blocks.forEachIndexed { bi, block ->
            for (i in block.dropLast(1)) words[i] = words[i].copy(breakAfter = false)
            words[block.last()] = words[block.last()].copy(breakAfter = true)

            val picks = if (reuse) block.filter { pre[it] } else {
                val scored = block.map { it to score(words[it]) }.filter { it.second.first > 0f }
                val ranked = scored.sortedByDescending { it.second.second }
                ranked.filter { it.second.second >= threshold }.take(if (energy == Energy.High && block.size >= 4) 2 else 1).map { it.first }
            }
            if (picks.isEmpty()) return@forEachIndexed

            for (p in picks.sorted()) {
                accentCount++
                // só marca: a aparência (fonte, cor, tamanho, efeito) vem do tema, no estilo
                words[p] = words[p].copy(style = WordStyle(accent = true))
                // a palavra de ênfase fica sozinha na linha
                val prev = p - 1
                if (prev >= block.first()) words[prev] = words[prev].copy(lineBreak = true)
                if (p < block.last()) words[p] = words[p].copy(lineBreak = true)
            }

            // 4) variação entre blocos (o que dá a cara de edição feita à mão)
            val first = block.first()
            val k = bi % 4
            val align = when (energy) {
                Energy.Low -> 1
                Energy.Mid -> intArrayOf(1, 0, 1, 2)[k]
                Energy.High -> intArrayOf(0, 1, 2, 1)[k]
            }
            val rot = if (energy == Energy.High) floatArrayOf(-4f, 0f, 3f, 0f)[k] else 0f
            val px = when (energy) {
                Energy.Low -> null
                Energy.Mid -> floatArrayOf(0.5f, 0.42f, 0.5f, 0.58f)[k]
                Energy.High -> floatArrayOf(0.4f, 0.5f, 0.6f, 0.5f)[k]
            }
            val py = if (energy == Energy.High) floatArrayOf(0.52f, 0.6f, 0.55f, 0.64f)[k] else null
            words[first] = words[first].copy(align = align, rotation = if (rot != 0f) rot else null, posX = px, posY = py)
        }

        // cada tema entra do seu jeito; na energia alta, cada bloco entra diferente
        // (índice só entre os temas clássicos: a família Aesthetic tem a entrada própria)
        val ti = DynamicThemes.classicThemes.indexOfFirst { it.id == theme.id }.coerceAtLeast(0)
        val own = theme.transIn ?: THEME_IN[ti % THEME_IN.size]
        val style = theme.base.copy(
            accentFont = theme.accentFont, accentColor = theme.accentColors.first(), accentColor2 = theme.accentColors.getOrNull(1),
            accentScale = theme.accentScale * when (energy) { Energy.Low -> 0.85f; Energy.Mid -> 1f; Energy.High -> 1.1f },
            accentAnim = theme.accentAnim, accentUpper = theme.accentUpper, accentBehind = theme.accentBehind, templateId = null,
            maxWordsPerLine = 6, maxLines = 3, emphasis = false,
            transIn = if (energy == Energy.Low) SubTransition.Blur else own,
            transOut = SubTransition.exitFor(own),
            varyIn = energy == Energy.High,
        )
        return doc.copy(words = words, style = style)
    }

    /** A palavra está como destaque. */
    fun isAccent(w: SubWord) = Accents.isAccent(w)

    /**
     * Liga/desliga o destaque de UMA palavra. A aparência vem do modelo/tema; no modo
     * dinâmico ([isolate]) a palavra vai para uma linha só dela (ou volta para a frase).
     */
    fun toggleAccent(doc: SubtitleDoc, i: Int, isolate: Boolean): SubtitleDoc {
        if (i !in doc.words.indices) return doc
        val cue = doc.cues().firstOrNull { i in it.wordIdx } ?: return doc
        val first = cue.wordIdx.first()
        val last = cue.wordIdx.last()
        val words = doc.words.toMutableList()
        val w = words[i]
        if (isAccent(w)) {
            // tira o destaque e o visual antigo de destaque gravado na palavra (documentos antigos)
            words[i] = w.copy(style = w.style.copy(accent = false, fontId = null, scale = null, color = null, anim = null))
            if (isolate) {
                val next = words.getOrNull(i + 1)
                words[i] = words[i].copy(lineBreak = i < last && next != null && isAccent(next))
                if (i - 1 >= first && !isAccent(words[i - 1])) words[i - 1] = words[i - 1].copy(lineBreak = false)
            }
        } else {
            words[i] = w.copy(style = w.style.copy(accent = true))
            if (isolate) {
                words[i] = words[i].copy(lineBreak = i < last)
                if (i - 1 >= first) words[i - 1] = words[i - 1].copy(lineBreak = true)
            }
        }
        return doc.copy(words = words)
    }

    /** Escolhe as palavras de destaque (uma a cada bloco curto), sem mexer no visual. */
    fun pickAccents(doc: SubtitleDoc, energy: Energy): SubtitleDoc {
        val g = generate(doc, DynamicThemes.all.first(), energy, keepAccents = false)
        val marks = g.words.map { it.style.accent == true }
        return doc.copy(words = doc.words.mapIndexed { k, w -> w.copy(style = w.style.copy(accent = if (marks[k]) true else null)) })
    }

    /** (peso no texto, nota final) — a nota mistura ênfase da fala com o peso do texto. */
    private fun score(w: SubWord): Pair<Float, Float> {
        if (Keywords.isStop(w.text)) return 0f to 0f
        // palavras curtas de conteúdo ("tudo", "zero", "nunca") ainda podem ser ênfase pela fala
        val lex = Keywords.score(w.text).let { if (it >= 100) 1f else if (it == 0) 0.25f else (it / 11f).coerceAtMost(1f) }
        val total = 0.55f * w.prominence + 0.45f * lex
        return lex to total
    }

    /** Desfaz o layout dinâmico (mantém o texto, o estilo geral e QUAIS palavras são destaque). */
    fun clear(doc: SubtitleDoc): SubtitleDoc = doc.copy(
        words = doc.words.map {
            it.copy(
                style = WordStyle(accent = if (Accents.isAccent(it)) true else null),
                breakAfter = false, lineBreak = false, posX = null, posY = null, align = null, rotation = null, cueIn = null, cueOut = null, cueAnim = null,
            )
        },
    )

    /** Frase de exemplo com ênfases, para as miniaturas dos temas. */
    fun sample(theme: DynamicTheme): SubtitleDoc {
        val texts = listOf("isso", "muda", "tudo", "no", "seu", "vídeo")
        val prom = listOf(0.1f, 0.3f, 0.95f, 0f, 0.1f, 0.4f)
        val words = texts.mapIndexed { i, t -> SubWord(t, i * 300L, i * 300L + 280, prominence = prom[i]) }
        val d = generate(SubtitleDoc(words), theme, Energy.Mid)
        return d.copy(
            words = d.words.mapIndexed { i, w -> if (i == 0) w.copy(posX = 0.5f, posY = 0.5f, rotation = null, align = 1) else w.copy(breakAfter = false) },
        )
    }
}


/**
 * Palavras de destaque: uma lista só (marcada nas palavras) e um visual só (o do modelo ou
 * tema escolhido, no estilo). Uma palavra pode ter escolha própria (cor, fonte), que vale
 * por cima do visual do destaque.
 */
object Accents {
    /** Marcada como destaque (ou, em legendas antigas, com o visual de destaque gravado). */
    fun isAccent(w: SubWord) = w.style.accent ?: (w.style.fontId != null && (w.style.scale ?: 1f) >= 1.3f)

    private var lastIn: SubtitleDoc? = null
    private var lastOut: SubtitleDoc? = null

    /** A legenda pronta para desenhar: destaques com o visual do estilo onde a palavra não tem escolha própria. */
    @Synchronized
    fun resolve(doc: SubtitleDoc): SubtitleDoc {
        if (doc === lastIn) return lastOut!!
        val st = doc.style
        val out = if (doc.words.none { it.style.accent == true }) doc else {
            var k = 0
            doc.copy(
                // com destaques marcados, as palavras-chave automáticas antigas não entram (seria uma segunda cor)
                style = st.copy(emphasis = false),
                words = doc.words.map { w ->
                    if (w.style.accent != true) w else {
                        val c = if (st.accentColor2 != null && k % 2 == 1) st.accentColor2 else st.accentMain
                        k++
                        val ws = w.style
                        val text = when (st.accentUpper) { true -> w.text.uppercase(); false -> w.text.lowercase(); null -> w.text }
                        w.copy(
                            text = text,
                            style = ws.copy(
                                fontId = ws.fontId ?: st.accentFont, scale = ws.scale ?: st.accentScale, color = ws.color ?: c,
                                anim = ws.anim ?: st.accentAnim, behind = ws.behind ?: (if (st.accentBehind) true else null),
                            ),
                        )
                    }
                },
            )
        }
        lastIn = doc; lastOut = out
        return out
    }
}
