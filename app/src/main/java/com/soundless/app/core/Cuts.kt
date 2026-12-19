package com.soundless.app.core

import java.text.Normalizer

/** Efeito que esconde o "pulo" de cada corte (jump cut). */
enum class Transition(val label: String, val detail: String) {
    None("Corte seco", "Sem efeito no corte"),
    PunchIn("Zoom alternado", "Um trecho normal, o seguinte mais perto do rosto"),
    Impact("Zoom de impacto", "Entra mais perto e assenta rápido"),
    InOut("Zoom vai e volta", "Entra rápido no rosto, segura um pouco e volta rápido"),
    Flash("Flash", "Clarão branco curtinho no corte"),
    Shake("Tremida", "A câmera treme por um instante"),
    Whip("Chicote", "Deslize rápido, como se a câmera virasse"),
    Mix("Misturado", "Combina vários: zoom alternado com impacto, flash, chicote e tremida variando"),
}

/** Movimento de câmera de um efeito marcado na linha do tempo. */
/**
 * Efeitos de câmera, no conjunto usado nos editores de vídeo curto: zoom (o mais usado em
 * vídeo falado), aproximação lenta, e quatro impactos de corte. Cada um faz uma coisa só.
 */
enum class CamMove(val label: String, val detail: String, val impact: Boolean = false, val legacy: Boolean = false) {
    /** Punch-in: o corte de câmera dos vídeos falados profissionais. */
    Zoom("Zoom", "Aproxima no rosto e volta", false),
    /** Push-in lento (Ken Burns): mantém o plano vivo em falas longas. */
    SlowZoom("Aproximar devagar", "Chega perto aos poucos", false),
    /** Pull-out: começa perto e abre o quadro (revelação, fim de frase). */
    ZoomOut("Afastar", "Começa perto e abre o quadro", false),
    // antigos: só para abrir projetos que já usavam (não aparecem mais para escolher)
    Shake("Tremida", "", true, legacy = true),
    Flash("Flash", "", true, legacy = true),
    Whip("Chicote", "", true, legacy = true),
    Glitch("Glitch", "", true, legacy = true),
}

/** Curva de velocidade das entradas e saídas (acelera e freia, sem tranco). */
enum class Ease {
    Smooth;
    fun of(x0: Float): Float {
        val x = x0.coerceIn(0f, 1f)
        return if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).let { it * it * it } / 2f
    }
}

/** Como a câmera anda numa etapa do zoom. */
enum class StepCurve(val label: String) {
    /** Acelera e freia (o padrão). */
    Smooth("Suave"),
    /** Sai rápido e assenta (punch). */
    Fast("Rápido"),
    /** Velocidade constante (aproximação lenta, sem freio). */
    Linear("Constante");

    fun of(x0: Float): Float {
        val x = x0.coerceIn(0f, 1f)
        return when (this) {
            Smooth -> Ease.Smooth.of(x)
            Fast -> 1f - (1f - x).let { it * it * it }
            Linear -> x
        }
    }
}

/**
 * Uma etapa do zoom: vai até [scale] (1 = quadro normal) em [durMs]. Duração 0 = seco (corte).
 * Uma etapa que repete o zoom anterior é "segurar".
 */
data class ZoomStep(val durMs: Int, val scale: Float, val curve: StepCurve = StepCurve.Smooth)

/**
 * Efeito de câmera num bloco da linha do tempo (tempo do ORIGINAL): começa em [atMs] e dura
 * [durMs]. [level] 0 leve, 1 médio, 2 forte. [inMs] e [outMs] são a entrada e a saída do zoom
 * (0 = seca, como um corte); ajustadas arrastando as rampas do bloco na faixa.
 */
data class CamFx(
    val atMs: Long,
    val move: CamMove = CamMove.Zoom,
    val durMs: Int = 1600,
    val level: Int = 1,
    val inMs: Int = 0,
    val outMs: Int = 300,
    /** Quanto aproxima escolhido à mão (1,15 = 115%); 0 = pelo [level]. */
    val amount: Float = 0f,
    /** true = aproxima no centro do quadro; false = no rosto (quando há rosto). */
    val center: Boolean = false,
    /**
     * Etapas do zoom (aproxima, segura, volta, aproxima de novo...). Vazio = o zoom simples
     * de entrada, meio e saída ([inMs]/[outMs]).
     */
    val steps: List<ZoomStep> = emptyList(),
) {
    val endMs get() = atMs + durMs
    /** Quanto aproxima no ponto máximo (1,10 = 110%). */
    val scale: Float get() = if (amount >= 1.01f) amount.coerceAtMost(2f) else when (move) {
        CamMove.SlowZoom -> floatArrayOf(1.06f, 1.10f, 1.15f)[level.coerceIn(0, 2)]
        else -> floatArrayOf(1.10f, 1.20f, 1.35f)[level.coerceIn(0, 2)]
    }
    /** Etapas valendo: as escolhidas, ou as equivalentes ao zoom simples. */
    val stepsEff: List<ZoomStep> get() = steps.ifEmpty {
        val i = inEff; val o = outEff
        listOf(
            ZoomStep(i, scale, if (i <= 150) StepCurve.Fast else StepCurve.Smooth),
            ZoomStep((durMs - i - o).coerceAtLeast(0), scale),
            ZoomStep(o, 1f, StepCurve.Smooth),
        )
    }

    /** Zoom (≥ 1) em [t] ms desde o começo do efeito, seguindo as etapas. */
    fun zoomAt(t: Float): Float {
        var from = 1f
        var acc = 0f
        for (st in stepsEff) {
            val d = st.durMs.toFloat()
            if (t < acc + d) return from + (st.scale - from) * st.curve.of((t - acc) / d)
            acc += d
            from = st.scale
        }
        return from
    }

    /** Com etapas próprias, a duração é a soma delas. */
    fun withSteps(list: List<ZoomStep>): CamFx = copy(steps = list, durMs = list.sumOf { it.durMs }.coerceAtLeast(120))

    /** Entrada e saída que cabem no bloco. */
    val inEff get() = if (move.impact) 0 else inMs.coerceIn(0, durMs / 2)
    val outEff get() = if (move.impact) 0 else outMs.coerceIn(0, durMs - inEff)
    companion object {
        val LEVELS = listOf("Leve", "Médio", "Forte")
    }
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
    /** Ajuste fino da detecção de voz, em dB relativos ao ruído de fundo medido (−10..+10). */
    val sensitivity: Float = 0f,
    /** Corta "é…", "hum", "tipo," "né?" etc. */
    val fillers: Boolean = false,
    /** Corta palavras repetidas ("eu eu", "que que"). */
    val repeats: Boolean = false,
    /** Corta sons sem palavra (gaguejos, "ééé" que o reconhecimento não escreveu). */
    val sounds: Boolean = false,
    /** Corta tomadas repetidas: quando a pessoa recomeça a frase, fica só a última. */
    val retakes: Boolean = false,
    /** Trechos que o usuário apagou no editor de texto. */
    val textCuts: List<LongRange> = emptyList(),
    /** Início (ms) dos itens detectados que o usuário escolheu MANTER. */
    val keep: Set<Long> = emptySet(),
    /** Trechos que o usuário tocou na linha do tempo para NÃO cortar. */
    val restored: List<LongRange> = emptyList(),
    val transition: Transition = Transition.None,
    /** 0..1 */
    val intensity: Float = 0.5f,
    /** Aproximação lenta e contínua durante a fala. */
    val slowZoom: Boolean = false,
    /** Zoom rápido nas palavras de ênfase. */
    val emphasisZoom: Boolean = false,
    val followFace: Boolean = true,
    val frame: Frame = Frame.Original,
    /** Câmera que segue você: zoom constante que mantém o rosto centralizado (auto reframe). */
    val followCam: Boolean = false,
    /** Quanto aproxima (1,1× a 2×). */
    val followZoom: Float = 1.35f,
    /** 0 = acompanha colado · 1 = firme como tripé. */
    val followSmooth: Float = 0.5f,
    /**
     * Efeitos marcados à mão na linha do tempo. Com [fxManual], valem SÓ eles (o automático
     * vira ponto de partida: ao mexer num efeito, a lista automática é copiada para cá).
     */
    val fx: List<CamFx> = emptyList(),
    val fxManual: Boolean = false,
) {
    val cutsAnything get() = pauses || fillers || repeats || sounds || retakes || textCuts.isNotEmpty()
    val movesVideo get() = (if (fxManual) fx.isNotEmpty() else transition != Transition.None || slowZoom || emphasisZoom) || frame != Frame.Original || followCam
    fun silenceCut() = SilenceCut(pauses, minPauseMs, breathMs, thresholdDb)
}

/** Combinações prontas de corte + efeito. */
data class CutStyle(val id: String, val name: String, val note: String, val apply: (VideoEdit) -> VideoEdit)

object CutStyles {
    val all = listOf(
        CutStyle("limpo", "Limpo", "Só tira pausas e vícios, sem efeitos") {
            it.copy(pauses = true, fillers = true, repeats = true, retakes = true, sounds = false, transition = Transition.None, slowZoom = false, emphasisZoom = false, minPauseMs = 500, breathMs = 130)
        },
        CutStyle("dinamico", "Dinâmico", "Pausas curtas + zoom alternado") {
            it.copy(pauses = true, fillers = true, repeats = true, retakes = true, transition = Transition.PunchIn, intensity = 0.5f, slowZoom = false, emphasisZoom = true, minPauseMs = 380, breathMs = 100)
        },
        CutStyle("viral", "Viral", "Ritmo máximo: pausas mínimas e zoom em cada ênfase") {
            it.copy(pauses = true, fillers = true, repeats = true, retakes = true, sounds = true, transition = Transition.PunchIn, intensity = 0.7f, emphasisZoom = true, slowZoom = false, minPauseMs = 300, breathMs = 80)
        },
        CutStyle("podcast", "Podcast", "Suave: aproximação lenta, cortes discretos") {
            it.copy(pauses = true, fillers = true, repeats = false, transition = Transition.None, slowZoom = true, emphasisZoom = false, intensity = 0.35f, minPauseMs = 700, breathMs = 160)
        },
        CutStyle("tutorial", "Tutorial", "Claro e direto, com zoom alternado leve") {
            it.copy(pauses = true, fillers = true, repeats = true, retakes = true, transition = Transition.PunchIn, intensity = 0.3f, slowZoom = false, emphasisZoom = false, minPauseMs = 550, breathMs = 130)
        },
        CutStyle("cinema", "Cinema", "Sem cortes agressivos, só aproximação lenta") {
            it.copy(pauses = false, fillers = false, repeats = false, sounds = false, transition = Transition.None, slowZoom = true, emphasisZoom = false, intensity = 0.4f)
        },
    )
}

enum class DisfluencyKind(val label: String) { Filler("Vício"), Repeat("Repetição"), Sound("Som"), Retake("Tomada repetida") }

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
    private val ptTics = setOf("tipo", "ne", "assim", "entao", "basicamente", "literalmente", "beleza")
    /** Só contam como vício em pergunta solta ("sabe?", "entendeu?") e sem "você" antes. */
    private val ptQuestionTics = setOf("sabe", "entendeu", "entende", "certo", "ta")
    private val pronouns = setOf("voce", "vc", "ce", "tu", "eu", "ele", "ela", "a gente", "nos")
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

            // repetição: a mesma palavra (ou par de palavras) logo em seguida, na MESMA frase
            val next = w.getOrNull(i + 1)
            val endsSentence = raw.trimEnd().lastOrNull()?.let { it in ".!?…" } == true
            if (next != null && n.isNotEmpty() && !endsSentence && norm(next.text) == n && next.startMs - cur.endMs < 450 &&
                n !in setOf("ha", "kk", "rs", "nao", "muito", "bem", "mais")
            ) {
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
                !en && n in ptQuestionTics -> raw.trimEnd().endsWith("?") && norm(w.getOrNull(i - 1)?.text ?: "") !in pronouns
                else -> false
            }
            if (filler) out += Disfluency(DisfluencyKind.Filler, raw.trim(), range(w, i, i), listOf(i))
            i++
        }
        out += retakes(w)
        // sons sem palavra: só os curtos (os longos costumam ser fala que o reconhecimento perdeu)
        doc.vocalizations.filter { it.last - it.first in 250..900 }.forEach { v ->
            out += Disfluency(DisfluencyKind.Sound, "som sem palavra", v, emptyList())
        }
        return out.sortedBy { it.cut.first }
    }

    /** Frases: quebra em pontuação final ou em pausa longa. Cada frase = índices [a, b]. */
    fun sentences(w: List<SubWord>): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var a = 0
        for (i in w.indices) {
            val end = w[i].text.trimEnd().lastOrNull()?.let { it in ".!?…" } == true
            val gap = (w.getOrNull(i + 1)?.startMs ?: Long.MAX_VALUE) - w[i].endMs
            if (end || gap > 900 || i == w.lastIndex) { out += a..i; a = i + 1 }
        }
        return out
    }

    /**
     * Tomadas repetidas: a pessoa começa uma frase, erra e recomeça. Se as primeiras palavras
     * de uma frase se repetem no início da próxima (ou ela é um começo abandonado da próxima),
     * a primeira tentativa sai e fica a última. Também pega o recomeço no meio da frase
     * ("eu fui no… eu fui no mercado").
     */
    private fun retakes(w: List<SubWord>): List<Disfluency> {
        val out = mutableListOf<Disfluency>()
        val n = w.map { norm(it.text) }
        val sents = sentences(w)
        var k = 0
        while (k < sents.size - 1) {
            val a = sents[k]
            // compara com a(s) próxima(s) frase(s): pode haver várias tentativas seguidas
            var take = k
            var j = k + 1
            while (j < sents.size) {
                val b = sents[j]
                if (!sameStart(w, n, sents[take], b)) break
                take = j
                j++
            }
            if (take > k) {
                // corta da primeira tentativa até o começo da última
                val first = a.first
                val lastStart = sents[take].first
                if (lastStart - 1 >= first) {
                    out += Disfluency(
                        DisfluencyKind.Retake,
                        (first until lastStart).joinToString(" ") { w[it].text.trim() }.take(60),
                        range(w, first, lastStart - 1), (first until lastStart).toList(),
                    )
                }
                k = take
            } else k++
        }
        // recomeço no meio da frase: n-grama (2..5 palavras) repetido logo em seguida
        var i = 0
        while (i < w.size) {
            var hit = 0
            for (len in 5 downTo 2) {
                if (i + 2 * len > w.size) continue
                val sameSeq = (0 until len).all { d -> n[i + d].isNotEmpty() && n[i + d] == n[i + len + d] }
                val close = w[i + len].startMs - w[i + len - 1].endMs < 1200
                if (sameSeq && close && out.none { i in it.wordIdx }) { hit = len; break }
            }
            if (hit > 0) {
                out += Disfluency(DisfluencyKind.Retake, (i until i + hit).joinToString(" ") { w[it].text.trim() } + "…", range(w, i, i + hit - 1), (i until i + hit).toList())
                i += hit
            } else i++
        }
        return out
    }

    /**
     * A frase [a] é uma tentativa anterior de [b]: [b] começa repetindo [a] inteira
     * (ou toda menos a última palavra, quando [a] foi abandonada sem ponto final).
     * "Eu gosto de café. Eu gosto de chá." não conta: são frases diferentes.
     */
    private fun sameStart(w: List<SubWord>, n: List<String>, a: IntRange, b: IntRange): Boolean {
        val la = a.last - a.first + 1
        val lb = b.last - b.first + 1
        if (la < 2 || lb < la) return false
        var match = 0
        while (match < la && n[a.first + match].isNotEmpty() && n[a.first + match] == n[b.first + match]) match++
        if (match == la) return true
        val abandoned = w[a.last].text.trimEnd().lastOrNull()?.let { it in ".!?" } != true
        return abandoned && match >= 2 && match == la - 1
    }

    /**
     * Intervalo a cortar para as palavras [a]..[b]: come também parte da pausa em volta,
     * deixando ~90 ms de respiro de cada lado, sem nunca invadir as palavras vizinhas.
     */
    /** Trecho a cortar quando o usuário apaga as palavras [a]..[b] no texto. */
    fun cutRange(w: List<SubWord>, a: Int, b: Int): LongRange = range(w, a, b)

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

/**
 * Acha as pausas de verdade combinando duas IAs/sinais:
 * 1. as palavras do reconhecimento de fala (Whisper, já alinhadas à voz): nunca corta
 *    dentro de uma palavra e sabe onde cada frase começa e termina;
 * 2. a energia da voz no áudio já limpo pela IA de ruído, com limiar ADAPTATIVO
 *    (medido do próprio arquivo, não um número fixo): pega o que o reconhecimento
 *    não escreveu (risos, "é…") e o fim real de cada palavra.
 * Os pontos de corte são puxados para o instante mais silencioso por perto.
 */
class SpeechMap(
    private val frameDb: FloatArray?,
    private val offsetMs: Long,
    sensitivityDb: Float,
) {
    private val thr: Float
    private val voiced: BooleanArray

    init {
        val db = frameDb ?: FloatArray(0)
        if (db.isEmpty()) {
            thr = 0f
            voiced = BooleanArray(0)
        } else {
            val sorted = db.sortedArray()
            val n = sorted.size
            val floor = sorted[(n * 0.10).toInt().coerceIn(0, n - 1)]
            val peak = sorted[(n * 0.95).toInt().coerceIn(0, n - 1)]
            // limiar entre o ruído de fundo e a fala; "sensibilidade" + = corta mais
            thr = floor + maxOf(6f, (peak - floor) * 0.28f) + sensitivityDb
            val raw = BooleanArray(n) { db[it] > thr }
            // fecha buracos de até 60 ms dentro da fala e tira estalos menores que 50 ms
            val v = raw.copyOf()
            var f = 0
            while (f < n) {
                if (!raw[f]) {
                    var g = f
                    while (g < n && !raw[g]) g++
                    if (f > 0 && g < n && g - f <= 6) for (k in f until g) v[k] = true
                    f = g
                } else f++
            }
            f = 0
            while (f < n) {
                if (v[f]) {
                    var g = f
                    while (g < n && v[g]) g++
                    if (g - f < 5) for (k in f until g) v[k] = false
                    f = g
                } else f++
            }
            voiced = v
        }
    }

    val hasEnergy get() = voiced.isNotEmpty()

    private fun frame(ms: Long) = ((ms - offsetMs) / 10).toInt()
    private fun ms(f: Int) = offsetMs + f * 10L
    private fun isVoiced(f: Int) = f in voiced.indices && voiced[f]

    /** Instante mais silencioso entre [lo] e [hi] (ms). */
    fun quietest(lo: Long, hi: Long, fallback: Long): Long {
        val db = frameDb ?: return fallback
        if (hi <= lo) return fallback
        val a = frame(lo).coerceIn(0, db.lastIndex.coerceAtLeast(0))
        val b = frame(hi).coerceIn(a, db.lastIndex.coerceAtLeast(0))
        if (db.isEmpty()) return fallback
        var best = frame(fallback).coerceIn(a, b)
        for (k in a..b) if (db[k] < db[best] - 0.5f) best = k
        return ms(best).coerceIn(lo, hi)
    }

    /** Trechos de fala (ms), a partir das palavras e/ou da energia. */
    fun speech(trim: LongRange, words: List<SubWord>?): List<LongRange> {
        val out = mutableListOf<LongRange>()
        if (!words.isNullOrEmpty()) {
            for (w in words) {
                if (w.endMs <= trim.first || w.startMs >= trim.last) continue
                var s = w.startMs
                var e = w.endMs
                // o som da palavra às vezes começa antes / termina depois do que o reconhecimento marcou
                if (hasEnergy) {
                    var f = frame(s)
                    var k = 0
                    while (k < 8 && isVoiced(f - 1)) { f--; k++ }
                    s = ms(f)
                    f = frame(e)
                    k = 0
                    while (k < 15 && isVoiced(f)) { f++; k++ }
                    e = ms(f)
                }
                out += maxOf(s, trim.first)..minOf(e, trim.last)
            }
            // fala que o reconhecimento não escreveu (≥ 250 ms com voz e sem palavra): fica
            if (hasEnergy) runs(trim).filter { r -> r.last - r.first >= 250 && out.none { it.first < r.last && r.first < it.last } }.forEach { out += it }
        } else if (hasEnergy) {
            out += runs(trim)
        }
        return out.sortedBy { it.first }
    }

    private fun runs(trim: LongRange): List<LongRange> {
        val out = mutableListOf<LongRange>()
        val a = frame(trim.first).coerceIn(0, voiced.size)
        val b = frame(trim.last).coerceIn(a, voiced.size)
        var f = a
        while (f < b) {
            if (voiced[f]) {
                var g = f
                while (g < b && voiced[g]) g++
                out += ms(f)..ms(g)
                f = g
            } else f++
        }
        return out
    }

    /**
     * Trechos que ficam quando se cortam as pausas: junta falas separadas por menos que
     * [minPauseMs], deixa [breathMs] de respiro (no máximo metade da pausa) e coloca cada
     * ponto de corte no instante mais silencioso por perto.
     */
    fun keepWithoutPauses(trim: LongRange, words: List<SubWord>?, minPauseMs: Int, breathMs: Int): List<LongRange>? {
        val sp = speech(trim, words)
        if (sp.isEmpty()) return null
        // pausa mínima conforme o CONTEXTO: dentro da frase só corta pausas bem longas
        // (a fala tem ritmo), depois de vírgula um pouco menos, entre frases o normal
        fun boundaryAfter(ms: Long): Int {
            if (words.isNullOrEmpty()) return 2
            val w = words.lastOrNull { it.endMs <= ms + 60 } ?: return 2
            val c = w.text.trimEnd().lastOrNull() ?: return 0
            return when (c) { '.', '!', '?', '…' -> 2; ',', ';', ':' -> 1; else -> 0 }
        }
        val merged = mutableListOf<LongRange>()
        for (r in sp) {
            val last = merged.lastOrNull()
            val need = when (if (last == null) 2 else boundaryAfter(last.last)) {
                0 -> maxOf(minPauseMs * 2, 700)
                1 -> (minPauseMs * 1.4f).toInt()
                else -> minPauseMs
            }
            if (last != null && r.first - last.last < need) merged[merged.lastIndex] = last.first..maxOf(last.last, r.last)
            else merged += r
        }
        // trechos de fala muito curtos e soltos (uma sílaba entre dois cortes) grudam no vizinho
        var idx = 1
        while (idx < merged.size - 1) {
            val r = merged[idx]
            if (r.last - r.first < 260) {
                val prevGap = r.first - merged[idx - 1].last
                val nextGap = merged[idx + 1].first - r.last
                if (prevGap <= nextGap) { merged[idx - 1] = merged[idx - 1].first..r.last } else { merged[idx + 1] = r.first..merged[idx + 1].last }
                merged.removeAt(idx)
            } else idx++
        }
        val out = mutableListOf<LongRange>()
        for ((i, r) in merged.withIndex()) {
            val prevEnd = merged.getOrNull(i - 1)?.last ?: trim.first
            val nextStart = merged.getOrNull(i + 1)?.first ?: trim.last
            // respiro maior depois do fim de frase: o corte respeita a pontuação da fala
            val endKind = boundaryAfter(r.last)
            val tail = when (endKind) { 2 -> breathMs * 2.2f; 1 -> breathMs * 1.5f; else -> breathMs.toFloat() }.toLong()
            val before = minOf(breathMs.toLong(), (r.first - prevEnd) / 2)
            val after = minOf(tail, (nextStart - r.last) / 2)
            var s = (r.first - before).coerceAtLeast(trim.first)
            var e = (r.last + after).coerceAtMost(trim.last)
            // corta no ponto mais quieto da folga (sem entrar na fala)
            s = quietest((s - 40).coerceAtLeast(prevEnd), r.first - 20, s).coerceAtLeast(trim.first)
            e = quietest(r.last + 20, (e + 40).coerceAtMost(nextStart), e).coerceAtMost(trim.last)
            if (e > s) out += s..e
        }
        return out
    }
}

/** Um corte na linha do tempo. [restored] = o usuário escolheu manter este trecho. */
data class CutMark(val range: LongRange, val restored: Boolean)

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

    /** Junta à lista de trechos mantidos os trechos que o usuário pediu para manter. */
    fun withRestored(keep: List<LongRange>, restored: List<LongRange>, trim: LongRange): List<LongRange> {
        if (restored.isEmpty()) return keep
        val all = (keep + restored.mapNotNull { r ->
            val a = maxOf(r.first, trim.first); val b = minOf(r.last, trim.last)
            if (b > a) a..b else null
        }).sortedBy { it.first }
        val merged = mutableListOf<LongRange>()
        for (s in all) {
            val last = merged.lastOrNull()
            if (last != null && s.first - last.last < 40) merged[merged.lastIndex] = last.first..maxOf(last.last, s.last)
            else merged += s
        }
        return merged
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
