package com.soundless.app.core

import java.text.Normalizer

/**
 * Emojis automáticos: um emoji que combina com a palavra, mostrado acima dela quando é dita.
 * Busca por radical (sem acento, minúsculo), então "dinheiro", "grana" e "dinheirinho" funcionam.
 */
object Emojis {
    private val table: List<Pair<String, String>> = listOf(
        // dinheiro e negócios
        "dinheir" to "💰", "grana" to "💰", "reais" to "💵", "dolar" to "💵", "lucr" to "📈", "venda" to "🛒",
        "vend" to "🛒", "compr" to "🛍️", "preco" to "🏷️", "barat" to "🏷️", "caro" to "💸", "gast" to "💸", "invest" to "📈",
        "rico" to "🤑", "milion" to "🤑", "bilion" to "🤑", "negocio" to "💼", "empres" to "🏢", "trabalh" to "💼", "emprego" to "💼",
        "client" to "🤝", "parceri" to "🤝", "contrat" to "📝", "meta" to "🎯", "objetiv" to "🎯", "result" to "📊", "cresc" to "📈",
        "cai" to "📉", "queda" to "📉", "banco" to "🏦", "cartao" to "💳", "pix" to "💸", "salari" to "💵", "economi" to "🐷",
        // emoções
        "amo" to "❤️", "amor" to "❤️", "paixao" to "😍", "lind" to "😍", "feliz" to "😄", "alegr" to "😄",         "risada" to "😂", "engracad" to "😂", "triste" to "😢", "chor" to "😭", "medo" to "😱", "assust" to "😱", "susto" to "😱",
        "raiva" to "😡", "odio" to "😡", "irrit" to "😤", "cansad" to "😴", "sono" to "😴", "chocad" to "🤯", "incrivel" to "🤯",
        "surpre" to "😲", "uau" to "😲", "nossa" to "😲", "vergonh" to "🙈", "ansie" to "😰", "nervos" to "😬", "calm" to "😌",
        "pens" to "🤔", "duvid" to "🤔", "ideia" to "💡", "segredo" to "🤫", "mentir" to "🤥", "verdade" to "✅", "confi" to "🤝",
        // intensidade
        "fogo" to "🔥", "quente" to "🔥", "brabo" to "🔥", "top" to "🔥", "insano" to "🔥", "explod" to "💥", "bomba" to "💣",
        "forte" to "💪", "forca" to "💪", "poder" to "⚡", "energia" to "⚡", "rapid" to "⚡", "velo" to "🏎️", "lent" to "🐢",
        "perfeit" to "👌", "melhor" to "🏆", "campe" to "🏆", "venc" to "🏆", "ganh" to "🏆", "primeir" to "🥇", "estrela" to "⭐",
        "brilh" to "✨", "magic" to "✨", "facil" to "👌", "dificil" to "😵", "problema" to "⚠️", "cuidado" to "⚠️", "atencao" to "⚠️",
        "perig" to "☠️", "erro" to "❌", "errad" to "❌", "nunca" to "🚫", "proib" to "🚫", "certo" to "✅",         "funcion" to "✅", "pronto" to "✅", "segur" to "🔒", "senha" to "🔑", "chave" to "🔑",
        // tempo
        "tempo" to "⏰", "hora" to "⏰", "minuto" to "⏱️", "segundo" to "⏱️", "rapidinho" to "⏱️", "hoje" to "📅", "amanha" to "📅",
        "ano" to "📅", "semana" to "📅", "noite" to "🌙", "dia" to "☀️", "manha" to "🌅", "futur" to "🔮", "passad" to "⏳",
        // pessoas e corpo
        "crianc" to "🧒", "bebe" to "👶", "filh" to "👶", "mae" to "👩", "pai" to "👨", "famil" to "👨‍👩‍👧", "amig" to "🫂",
        "namor" to "💑", "casam" to "💍", "olho" to "👀", "olha" to "👀", "assist" to "👀", "cerebro" to "🧠",
        "intelig" to "🧠", "estud" to "📚", "aprend" to "📚", "escola" to "🏫", "faculd" to "🎓", "professor" to "👨‍🏫",
        "corpo" to "💪", "academi" to "🏋️", "trein" to "🏋️", "musculo" to "💪", "dorm" to "😴", "saude" to "🩺",
        "medic" to "🩺", "doenc" to "🤒", "remedio" to "💊", "coracao" to "❤️",
        // comida
        "correr" to "🏃", "corrid" to "🏃", "lancament" to "🚀", "postar" to "📲", "curtir" to "👍", "curtid" to "👍", "comida" to "🍽️", "fome" to "😋", "gostos" to "😋", "delici" to "😋", "pizza" to "🍕", "hamburg" to "🍔",
        "cafe" to "☕", "cerveja" to "🍺", "vinho" to "🍷", "agua" to "💧", "doce" to "🍬", "chocolate" to "🍫", "bolo" to "🎂",
        "fruta" to "🍎", "dieta" to "🥗", "receita" to "👩‍🍳", "cozinh" to "👩‍🍳",
        // tecnologia
        "celular" to "📱", "telefone" to "📱", "app" to "📱", "aplicativo" to "📱", "computador" to "💻", "internet" to "🌐",
        "site" to "🌐", "video" to "🎬", "foto" to "📸", "camera" to "📷", "music" to "🎵", "som" to "🔊", "audio" to "🎧",
        "jog" to "🎮", "game" to "🎮", "robo" to "🤖", "codigo" to "💻", "program" to "💻", "mensag" to "💬",
        "comenta" to "💬", "segue" to "➕", "seguidor" to "👥", "inscrev" to "🔔", "link" to "🔗",         "viral" to "🚀", "foguet" to "🚀",
        // lugares e natureza
        "casa" to "🏠", "carro" to "🚗", "viag" to "✈️", "aviao" to "✈️", "praia" to "🏖️", "mar" to "🌊", "sol" to "☀️",
        "chuva" to "🌧️", "frio" to "🥶", "calor" to "🥵", "mundo" to "🌎", "brasil" to "🇧🇷", "cidade" to "🏙️", "festa" to "🎉",
        "comemor" to "🎉", "parab" to "🎉", "presente" to "🎁", "gratis" to "🎁", "natal" to "🎄", "cachorr" to "🐶", "gato" to "🐱",
        "planta" to "🌱", "flor" to "🌸", "arvore" to "🌳",
        // ações
        "pare" to "🛑", "comec" to "▶️", "inici" to "▶️", "termin" to "🏁", "fim" to "🏁", "final" to "🏁",
        "dica" to "💡", "segred" to "🤫", "truque" to "🪄", "hack" to "🪄", "passo" to "👣", "ajud" to "🙏", "obrigad" to "🙏",
        "por favor" to "🙏", "escrev" to "✍️", "anot" to "📝", "lista" to "📝", "pergunt" to "❓", "resposta" to "💬",
        "fala" to "🗣️", "grit" to "📢", "anunci" to "📢", "novidade" to "🆕", "novo" to "🆕", "nova" to "🆕",
        "zero" to "0️⃣", "dois" to "2️⃣", "tres" to "3️⃣", "cem" to "💯", "100" to "💯",
        // inglês
        "money" to "💰", "love" to "❤️", "fire" to "🔥", "time" to "⏰", "idea" to "💡", "win" to "🏆", "best" to "🏆",
        "secret" to "🤫", "food" to "🍽️", "phone" to "📱", "happy" to "😄", "sad" to "😢", "crazy" to "🤯", "fast" to "⚡",
        "stop" to "🛑", "free" to "🎁", "new" to "🆕", "work" to "💼", "brain" to "🧠", "eyes" to "👀", "look" to "👀",
    ).sortedByDescending { it.first.length }

    /** Palavras curtas demais para casar por radical: só valem inteiras. */
    private val exact = setOf("mar", "sol", "dia", "ano", "app", "cai", "top", "pix", "ideia")

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").filter { it.isLetterOrDigit() }

    fun forWord(text: String): String? {
        val w = norm(text)
        if (w.length < 2) return null
        for ((k, e) in table) {
            if (k in exact) { if (w == k) return e } else if (w.startsWith(k) && w.length <= k.length + 6) return e
        }
        return null
    }

    /**
     * Coloca emojis nas palavras de destaque (ou nas palavras com mais ênfase na fala),
     * no máximo um por bloco e com pelo menos [minGapMs] entre eles. Mantém os emojis
     * escolhidos à mão.
     */
    fun auto(doc: SubtitleDoc, minGapMs: Long = 1800): SubtitleDoc {
        val cues = doc.cues()
        val words = doc.words.toMutableList()
        var last = Long.MIN_VALUE / 2
        for (c in cues) {
            if (c.wordIdx.any { words[it].emoji != null }) { last = words[c.wordIdx.first()].startMs; continue }
            val candidates = c.wordIdx.mapNotNull { i ->
                val e = forWord(words[i].text) ?: return@mapNotNull null
                val w = words[i]
                val weight = (if (w.style.scale != null || w.style.fontId != null) 1f else 0f) + w.prominence + if (Keywords.isStop(w.text)) -1f else 0.3f
                Triple(i, e, weight)
            }
            val best = candidates.maxByOrNull { it.third } ?: continue
            if (best.third < 0.3f) continue
            if (words[best.first].startMs - last < minGapMs) continue
            words[best.first] = words[best.first].copy(emoji = best.second)
            last = words[best.first].startMs
        }
        return doc.copy(words = words)
    }

    fun clear(doc: SubtitleDoc) = doc.copy(words = doc.words.map { if (it.emoji != null) it.copy(emoji = null) else it })

    /** Paleta para escolher à mão. */
    val picker = listOf(
        "🔥", "💰", "😂", "🤯", "😱", "❤️", "👀", "💡", "✅", "❌", "⚠️", "🚀", "🎯", "🏆", "💪", "⚡", "✨", "🎉",
        "😍", "😭", "🤔", "🙏", "👍", "👏", "💯", "📈", "📉", "🧠", "⏰", "🎁", "🤫", "🛑", "📱", "🎬", "🎵", "☕",
    )
}
