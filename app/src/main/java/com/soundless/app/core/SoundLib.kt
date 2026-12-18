package com.soundless.app.core

/**
 * Um som da biblioteca. [id] = "a:nome" (vem com o app) ou "u:id" (importado por você).
 * [syncMs] é o ponto do som que cai em cima da palavra: o pico de um impacto, o meio de um
 * whoosh, a chegada de uma subida. Por isso cada som entra no tempo certo sem ajuste.
 */
data class LibSound(val id: String, val name: String, val group: String, val ms: Int, val syncMs: Int)

object SoundLib {
    const val MINE = "Seus sons"
    val GROUPS = listOf(MINE, "Passagem", "Impacto", "Toque", "Subida", "Brilho", "Digital")

    val bundled: List<LibSound> = listOf(
        LibSound("a:whoosh-fast-hard", "Whoosh rápido", "Passagem", 251, 92),
        LibSound("a:whoosh-medium-medium", "Whoosh", "Passagem", 516, 209),
        LibSound("a:whoosh-slow-medium", "Whoosh lento", "Passagem", 1002, 438),
        LibSound("a:swish-hard", "Swish", "Passagem", 174, 54),
        LibSound("a:zip-in-hard", "Zip chegando", "Passagem", 283, 188),
        LibSound("a:zip-out-medium", "Zip saindo", "Passagem", 255, 23),
        LibSound("a:reverse-whoosh-short-strong", "Sugada curta", "Passagem", 498, 340),
        LibSound("a:reverse-whoosh-medium-strong", "Sugada", "Passagem", 836, 682),
        LibSound("a:move-zoom-in", "Zoom entrando", "Passagem", 565, 489),
        LibSound("a:move-zoom-out", "Zoom saindo", "Passagem", 547, 0),
        LibSound("a:p7", "Chicote", "Passagem", 420, 280),
        LibSound("a:riser-1s-strong", "Subida curta", "Subida", 1215, 984),
        LibSound("a:riser-2s-strong", "Subida", "Subida", 2194, 1978),
        LibSound("a:riser-4s-soft", "Subida longa", "Subida", 4000, 3945),
        LibSound("a:faller-1s-strong", "Descida", "Subida", 880, 15),
        LibSound("a:impact-heavy-hard", "Impacto", "Impacto", 299, 10),
        LibSound("a:impact-deep-hard", "Impacto grave", "Impacto", 1204, 10),
        LibSound("a:impact-medium-firm", "Batida seca", "Impacto", 174, 12),
        LibSound("a:p1", "Impacto cheio", "Impacto", 380, 110),
        LibSound("a:p10", "Impacto estalado", "Impacto", 670, 250),
        LibSound("a:p0", "Batida abafada", "Impacto", 320, 110),
        LibSound("a:cinematic-slam-big", "Pancada de cinema", "Impacto", 2225, 11),
        LibSound("a:cinematic-drum-big", "Tambor de cinema", "Impacto", 2177, 11),
        LibSound("a:cinematic-metal-big", "Metal de cinema", "Impacto", 2114, 30),
        LibSound("a:boom-hit-strong", "Boom", "Impacto", 1692, 47),
        LibSound("a:bass-808-short", "Grave 808", "Impacto", 683, 11),
        LibSound("a:bass-sub-drop-short", "Grave caindo", "Impacto", 1175, 21),
        LibSound("a:pop-large-in", "Pop", "Toque", 111, 11),
        LibSound("a:pop-medium-bubble", "Bolha", "Toque", 126, 11),
        LibSound("a:p9", "Pop grave", "Toque", 230, 70),
        LibSound("a:click-mouse-firm", "Clique", "Toque", 93, 9),
        LibSound("a:p3", "Clique duplo", "Toque", 180, 20),
        LibSound("a:click-snap-firm", "Estalo de dedo", "Toque", 125, 15),
        LibSound("a:click-clap-firm", "Palma", "Toque", 148, 9),
        LibSound("a:keyboard-typing-quick-short", "Digitando", "Toque", 729, 0),
        LibSound("a:keyboard-return-firm", "Enter", "Toque", 90, 9),
        LibSound("a:appear-flip-quick", "Virada", "Toque", 178, 155),
        LibSound("a:appear-poof", "Puf", "Toque", 619, 26),
        LibSound("a:move-spring", "Boing", "Toque", 898, 0),
        LibSound("a:shimmer-short-sparkle", "Brilho", "Brilho", 529, 12),
        LibSound("a:shimmer-medium-bright", "Brilho longo", "Brilho", 1109, 11),
        LibSound("a:p5", "Faísca", "Brilho", 690, 200),
        LibSound("a:p4", "Chiado agudo", "Brilho", 320, 110),
        LibSound("a:appear-materialise", "Aparecendo", "Brilho", 1209, 26),
        LibSound("a:celebration-popper", "Confete", "Brilho", 953, 10),
        LibSound("a:digital-glitch-clear", "Glitch", "Digital", 240, 18),
        LibSound("a:digital-blip-clear", "Bip", "Digital", 162, 11),
        LibSound("a:p6", "Bip tonal", "Digital", 540, 250),
        LibSound("a:digital-power-up", "Ligando", "Digital", 1130, 0),
        LibSound("a:digital-static", "Estática", "Digital", 646, 0),
        LibSound("a:digital-signal-drop", "Sinal caindo", "Digital", 792, 0),
    )

    /** Sons importados (atualizado por UserSounds). */
    @Volatile var mine: List<LibSound> = emptyList()

    fun all(): List<LibSound> = mine + bundled
    fun find(id: String?): LibSound? = id?.let { k -> bundled.firstOrNull { it.id == k } ?: mine.firstOrNull { it.id == k } }
}

/** Nome do som para mostrar (sons antigos, sintetizados, continuam com o nome deles). */
val SubSound.label: String get() = if (src != null) SoundLib.find(src)?.name ?: "Som apagado" else kind.label
val SubSound.group: String get() = if (src != null) SoundLib.find(src)?.group ?: SoundLib.MINE else kind.group
