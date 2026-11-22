package com.soundless.app.core

import java.text.Normalizer

/** Efeito que esconde o "pulo" de cada corte (jump cut). */
enum class Transition(val label: String, val detail: String) {
    None("Corte seco", "Sem efeito no corte"),
    PunchIn("Zoom alternado", "Um trecho normal, o seguinte mais perto do rosto"),
    Impact("Zoom de impacto", "Entra mais perto e assenta rápido"),
    Flash("Flash", "Clarão branco curtinho no corte"),
    Shake("Tremida", "A câmera treme por um instante"),
    Whip("Chicote", "Deslize rápido, como se a câmera virasse"),
    Mix("Automático", "Varia os efeitos sem repetir, com zoom alternado"),
}

/** Formato do vídeo final. O corte acompanha o rosto quando [VideoEdit.followFace] está ligado. */
enum class Frame(val label: String, val detail: String, val aspect: Float?) {
    Original("Original", "Mantém o formato", null),
    Vertical("9:16", "Reels, TikTok, Shorts", 9f / 16f),
    Portrait("4:5", "Feed do Instagram", 4f / 5f),
    Square("1:1", "Quadrado", 1f),
    Wide("16:9", "YouTube", 16f / 9f),
}

/** Edição de vídeo do projeto: cortes automáticos, transições e enquadramento. */
data class VideoEdit(
    /** Corta pausas/silêncios. */
    val pauses: Boolean = false,
    val minPauseMs: Int = 450,
    /** Respiro mantido antes e depois de cada fala. */
    val breathMs: Int = 110,
    val thresholdDb: Float = -45f,
    /** Corta "é…", "hum", "tipo," "né?" etc. */
    val fillers: Boolean = false,
    /** Corta palavras repetidas ("eu eu", "que que"). */
    val repeats: Boolean = false,
    /** Corta sons sem palavra (gaguejos, "ééé" que o reconhecimento não escreveu). */
    val sounds: Boolean = false,
    /** Início (ms) dos itens detectados que o usuário escolheu MANTER. */
    val keep: Set<Long> = emptySet(),
    val transition: Transition = Transition.None,
    /** 0..1 */
    val intensity: Float = 0.5f,
    /** Aproximação lenta e contínua durante a fala. */
    val slowZoom: Boolean = false,
    /** Zoom rápido nas palavras de ênfase. */
    val emphasisZoom: Boolean = false,
    val followFace: Boolean = true,
    val frame: Frame = Frame.Original,
) {
    val cutsAnything get() = pauses || fillers || repeats || sounds
    val movesVideo get() = transition != Transition.None || slowZoom || emphasisZoom || frame != Frame.Original
    fun silenceCut() = SilenceCut(pauses, minPauseMs, breathMs, thresholdDb)
}

/** Combinações prontas de corte + efeito. */
data class CutStyle(val id: String, val name: String, val note: String, val apply: (VideoEdit) -> VideoEdit)

object CutStyles {
    val all = listOf(
        CutStyle("limpo", "Limpo", "Só tira pausas e vícios, sem efeitos") {
            it.copy(pauses = true, fillers = true, repeats = true, sounds = false, transition = Transition.None, slowZoom = false, emphasisZoom = false, minPauseMs = 500, breathMs = 130)
        },
        CutStyle("dinamico", "Dinâmico", "Pausas curtas + zoom alternado") {
            it.copy(pauses = true, fillers = true, repeats = true, transition = Transition.PunchIn, intensity = 0.5f, slowZoom = false, emphasisZoom = true, minPauseMs = 380, breathMs = 100)
        },
        CutStyle("viral", "Viral", "Ritmo máximo: efeitos variados e zoom na ênfase") {
            it.copy(pauses = true, fillers = true, repeats = true, sounds = true, transition = Transition.Mix, intensity = 0.7f, emphasisZoom = true, slowZoom = false, minPauseMs = 300, breathMs = 80)
        },
        CutStyle("podcast", "Podcast", "Suave: aproximação lenta, cortes discretos") {
            it.copy(pauses = true, fillers = true, repeats = false, transition = Transition.None, slowZoom = true, emphasisZoom = false, intensity = 0.35f, minPauseMs = 700, breathMs = 160)
        },
        CutStyle("tutorial", "Tutorial", "Claro e direto, com zoom alternado leve") {
            it.copy(pauses = true, fillers = true, repeats = true, transition = Transition.PunchIn, intensity = 0.3f, slowZoom = false, emphasisZoom = false, minPauseMs = 550, breathMs = 130)
        },
        CutStyle("vlog", "Vlog", "Cortes com impacto e flash") {
            it.copy(pauses = true, fillers = true, repeats = true, transition = Transition.Impact, intensity = 0.55f, emphasisZoom = true, minPauseMs = 400, breathMs = 100)
        },
        CutStyle("energia", "Energia", "Tremidas e chicotes para conteúdo agitado") {
            it.copy(pauses = true, fillers = true, repeats = true, sounds = true, transition = Transition.Shake, intensity = 0.65f, emphasisZoom = true, minPauseMs = 320, breathMs = 80)
        },
        CutStyle("cinema", "Cinema", "Sem cortes agressivos, só aproximação lenta") {
            it.copy(pauses = false, fillers = false, repeats = false, sounds = false, transition = Transition.None, slowZoom = true, emphasisZoom = false, intensity = 0.4f)
        },
    )
}

enum class DisfluencyKind(val label: String) { Filler("Vício"), Repeat("Repetição"), Sound("Som") }

/** Um trecho detectado para cortar. [cut] = o que sai do vídeo. */
data class Disfluency(val kind: DisfluencyKind, val text: String, val cut: LongRange, val wordIdx: List<Int>) {
    val id get() = cut.first
}

/**
 * Detecta vícios de linguagem, repetições e sons sem palavra a partir das palavras com tempo.
 * É conservador: "é" só conta como vício quando é longo e isolado (senão é o verbo),
 * e "tipo", "né", "então" só quando vêm soltos (com vírgula/reticências ou entre pausas).
 */
object Disfluencies {
    private val pureFillers = setOf(
        "ee", "eee", "eeee", "eh", "ehh", "ehm", "ahn", "aan", "ann", "hum", "humm", "hmm", "hm", "mm", "mmm", "ham", "aham",
        "ah", "ahh", "uh", "uhm", "er", "erm", "uhh", "ã", "ãh", "ãa", "ããã", "hã",
    )
    private val englishOnly = setOf("um", "umm")
    private val ptTics = setOf("tipo", "ne", "sabe", "entendeu", "entende", "assim", "entao", "basicamente", "literalmente", "beleza")
    private val enTics = setOf("like", "basically", "literally", "actually", "so", "right", "okay", "ok")

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").filter { it.isLetterOrDigit() }

    private fun attachedPause(raw: String) = raw.trimEnd().lastOrNull()?.let { it in ",…?" || raw.trimEnd().endsWith("...") } == true

    fun detect(doc: SubtitleDoc): List<Disfluency> {
        val w = doc.words
        if (w.isEmpty()) return doc.vocalizations.map { Disfluency(DisfluencyKind.Sound, "som", it, emptyList()) }
        val en = doc.language == "en"
        val out = mutableListOf<Disfluency>()
        var i = 0
        while (i < w.size) {
            val cur = w[i]
            val n = norm(cur.text)
            val raw = cur.text
            val prevEnd = w.getOrNull(i - 1)?.endMs ?: (cur.startMs - 1000)
            val nextStart = w.getOrNull(i + 1)?.startMs ?: (cur.endMs + 1000)
            val gapBefore = cur.startMs - prevEnd
            val gapAfter = nextStart - cur.endMs
            val dur = cur.endMs - cur.startMs
            val isolated = gapBefore >= 150 && gapAfter >= 150

            // repetição: a mesma palavra (ou par de palavras) logo em seguida
            val next = w.getOrNull(i + 1)
            if (next != null && n.isNotEmpty() && norm(next.text) == n && next.startMs - cur.endMs < 700 && n !in setOf("ha", "kk", "rs")) {
                out += Disfluency(DisfluencyKind.Repeat, "${cur.text.trim()} ${next.text.trim()}", range(w, i, i), listOf(i))
                i++
                continue
            }
            val n2 = w.getOrNull(i + 2)
            val n3 = w.getOrNull(i + 3)
            if (next != null && n2 != null && n3 != null && n.isNotEmpty() &&
                norm(n2.text) == n && norm(n3.text) == norm(next.text) && n2.startMs - next.endMs < 700
            ) {
                out += Disfluency(DisfluencyKind.Repeat, "${cur.text.trim()} ${next.text.trim()}…", range(w, i, i + 1), listOf(i, i + 1))
                i += 2
                continue
            }

            val filler = when {
                n in pureFillers -> dur >= 120 || isolated || attachedPause(raw)
                en && n in englishOnly -> true
                // "é" verbo x "ééé" de pensar: só longo, isolado ou com reticências
                n == "e" && raw.trim().startsWith("é", ignoreCase = true) -> dur >= 320 && (gapBefore >= 150 || gapAfter >= 150 || attachedPause(raw))
                (if (en) n in enTics else n in ptTics) -> attachedPause(raw) || isolated
                else -> false
            }
            if (filler) out += Disfluency(DisfluencyKind.Filler, raw.trim(), range(w, i, i), listOf(i))
            i++
        }
        doc.vocalizations.forEach { v -> out += Disfluency(DisfluencyKind.Sound, "som sem palavra", v, emptyList()) }
        return out.sortedBy { it.cut.first }
    }

    /**
     * Intervalo a cortar para as palavras [a]..[b]: come também parte da pausa em volta,
     * deixando ~90 ms de respiro de cada lado, sem nunca invadir as palavras vizinhas.
     */
    private fun range(w: List<SubWord>, a: Int, b: Int): LongRange {
        val start = w[a].startMs
        val end = w[b].endMs
        val prevEnd = w.getOrNull(a - 1)?.endMs ?: (start - 300)
        val nextStart = w.getOrNull(b + 1)?.startMs ?: (end + 300)
        val s = if (start - prevEnd > 180) prevEnd + 90 else maxOf(prevEnd, start - 15)
        val e = if (nextStart - end > 180) nextStart - 90 else minOf(nextStart, end + 15)
        return s..maxOf(e, s + 40)
    }
}

/** Monta a lista de trechos que FICAM no vídeo. */
object CutPlanner {
    /**
     * [base] = trechos com fala (corte de pausas) ou null para o corte inteiro;
     * [remove] = trechos a tirar (vícios, repetições, sons).
     */
    fun keep(trim: LongRange, base: List<LongRange>?, remove: List<LongRange>): List<LongRange> {
        var segs: List<LongRange> = (base ?: listOf(trim)).mapNotNull { r ->
            val a = maxOf(r.first, trim.first)
            val b = minOf(r.last, trim.last)
            if (b > a) a..b else null
        }
        for (rm in remove.sortedBy { it.first }) {
            segs = segs.flatMap { s ->
                when {
                    rm.last <= s.first || rm.first >= s.last -> listOf(s)
                    else -> listOfNotNull(
                        if (rm.first > s.first) s.first..rm.first else null,
                        if (rm.last < s.last) rm.last..s.last else null,
                    )
                }
            }
        }
        // junta emendas quase coladas (não é um corte de verdade) e descarta pedaços minúsculos
        val merged = mutableListOf<LongRange>()
        for (s in segs.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && s.first - last.last < 40) merged[merged.lastIndex] = last.first..maxOf(last.last, s.last)
            else merged += s
        }
        return merged.filter { it.last - it.first >= 120 }
    }

    /** Trechos removidos entre os mantidos, dentro do corte. */
    fun gaps(trim: LongRange, keep: List<LongRange>): List<LongRange> {
        val out = mutableListOf<LongRange>()
        var cursor = trim.first
        for (k in keep) {
            if (k.first > cursor) out += cursor..k.first
            cursor = maxOf(cursor, k.last)
        }
        if (trim.last > cursor) out += cursor..trim.last
        return out.filter { it.last - it.first >= 20 }
    }

    /** Converte tempo do original em tempo do vídeo final (null se cortado). */
    fun toOutput(keep: List<LongRange>, ms: Long): Long? {
        var acc = 0L
        for (s in keep) {
            if (ms < s.first) return null
            if (ms < s.last) return acc + (ms - s.first)
            acc += s.last - s.first
        }
        return null
    }
}
