package com.soundless.app.core

import kotlin.math.max
import kotlin.math.min

/**
 * Diretor de câmera automático: lê o vídeo (o que é falado, onde estão os cortes e o rosto) e
 * monta os movimentos como um editor de vídeos curtos faria.
 *
 * Regras calibradas com medições de vídeos de alta retenção:
 * - todo corte de câmera (jump cut) troca o enquadramento: aberto ↔ fechado, seco, sem rampa
 *   (é o que disfarça o pulo da imagem);
 * - o plano nunca fica parado por muito tempo: sem corte por ~4,5 s, troca o enquadramento no
 *   começo da próxima frase;
 * - zoom suave só nas frases-chave (cerca de 3 a cada 30 s, nunca em toda frase, que vira tique):
 *   números, exclamações, perguntas e palavras de impacto, ou a ênfase medida na fala;
 * - gancho: a primeira frase entra aproximando devagar; a última frase fecha abrindo o quadro;
 * - o quanto aproxima depende do tamanho do rosto: plano já fechado aproxima pouco (não corta a
 *   cabeça), plano aberto aproxima mais.
 */
object AutoDirector {
    private const val CHANGE_EVERY_MS = 4500L
    private const val KEY_GAP_MS = 9000L

    /** Palavras que costumam marcar a frase-chave em vídeos falados (pt, en, es). */
    private val KEY_WORDS = setOf(
        "nunca", "sempre", "melhor", "pior", "maior", "menor", "segredo", "grátis", "gratis", "atenção", "olha", "importante",
        "erro", "dica", "verdade", "ninguém", "todo", "todos", "tudo", "ninguem", "jamais", "simples", "rápido", "rapido", "dinheiro",
        "never", "always", "best", "worst", "secret", "free", "mistake", "truth", "everyone", "nobody", "money",
        "nunca", "siempre", "mejor", "secreto", "verdad", "dinero",
    )

    private fun clean(t: String) = t.lowercase().trim().trim { !it.isLetterOrDigit() }

    /** Força de uma frase como frase-chave (0 = comum). */
    private fun keyScore(ws: List<SubWord>): Float {
        var s = 0f
        for (w in ws) {
            val t = w.text
            s += w.prominence * 0.8f
            if ((w.style.scale ?: 1f) > 1.15f) s += 0.6f
            if (t.any { it.isDigit() } || t.contains('%') || t.contains("R$")) s += 0.9f
            if (clean(t) in KEY_WORDS) s += 0.7f
        }
        val last = ws.lastOrNull()?.text.orEmpty()
        if (last.endsWith("!")) s += 0.9f
        if (last.endsWith("?")) s += 0.6f
        return s / max(1f, ws.size / 6f)
    }

    /** Frases a partir da pontuação (ou das pausas longas, se não houver pontuação). */
    private fun sentences(words: List<SubWord>): List<List<SubWord>> {
        val out = mutableListOf<List<SubWord>>()
        var cur = mutableListOf<SubWord>()
        for ((i, w) in words.withIndex()) {
            cur += w
            val gap = words.getOrNull(i + 1)?.let { it.startMs - w.endMs } ?: Long.MAX_VALUE
            if (w.text.trimEnd().lastOrNull() in setOf('.', '!', '?', '…') || gap > 700 || cur.size >= 18) { out += cur; cur = mutableListOf() }
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    fun plan(keep: List<LongRange>, words: List<SubWord>, face: FaceTrack?): List<CamFx> {
        if (keep.isEmpty()) return emptyList()
        val inKeep = { ms: Long -> keep.any { ms in it } }
        val ws = words.filter { inKeep((it.startMs + it.endMs) / 2) }
        val size = face?.medianSize ?: 0.25f
        // quanto fechar: plano aberto aproxima mais, plano já fechado quase nada
        val close = when {
            size < 0.12f -> 1.20f
            size < 0.30f -> 1.12f
            else -> 1.07f
        }
        val push = (close + 0.08f).coerceAtMost(1.30f)
        val out = mutableListOf<CamFx>()

        // 1) pontos de troca de enquadramento: cada corte + começo de frase quando o plano para demais
        val sents = sentences(ws)
        val starts = sents.map { it.first().startMs - 60 }
        val changes = mutableListOf<Long>()
        changes += keep.first().first
        for (k in 1 until keep.size) changes += keep[k].first
        changes.sort()
        val filled = mutableListOf<Long>()
        for ((i, c) in changes.withIndex()) {
            filled += c
            val next = changes.getOrNull(i + 1) ?: keep.last().last
            var last = c
            for (st in starts) if (st > last + CHANGE_EVERY_MS && st < next - 1200) { filled += st; last = st }
        }
        // blocos alternados: aberto, fechado, aberto... (o primeiro fica aberto para o gancho)
        val blocks = filled.zipWithNext().map { (a, b) -> a..b } + listOf(filled.last()..keep.last().last)
        val closeBlocks = mutableListOf<LongRange>()
        for ((i, b) in blocks.withIndex()) {
            if (i % 2 == 1 && b.last - b.first >= 900) {
                out += CamFx(b.first, CamMove.Zoom, (b.last - b.first).toInt(), 1, inMs = 0, outMs = 0, amount = close)
                closeBlocks += b
            }
        }

        // 2) frases-chave: zoom suave, só nos blocos abertos, no máximo um a cada ~9 s
        var lastKey = Long.MIN_VALUE / 2
        sents.drop(1).dropLast(1)
            .map { it to keyScore(it) }
            .filter { it.second >= 0.9f }
            .sortedByDescending { it.second }
            .map { it.first }
            .sortedBy { it.first().startMs }
            .forEach { s ->
                val a = s.first().startMs - 120
                val b = s.last().endMs + 250
                if (a - lastKey < KEY_GAP_MS) return@forEach
                if (closeBlocks.any { it.first < b && a < it.last }) return@forEach
                out += CamFx(a, CamMove.Zoom, (b - a).toInt().coerceIn(900, 4000), 1, inMs = 280, outMs = 420, amount = push)
                lastKey = a
            }

        // 3) gancho e fechamento
        sents.firstOrNull()?.let { s ->
            val a = max(keep.first().first, s.first().startMs - 100)
            val b = min(s.last().endMs + 200, blocks.first().last)
            if (b - a > 1200) out += CamFx(a, CamMove.SlowZoom, (b - a).toInt(), 1, inMs = 0, outMs = 0, amount = (close - 0.02f).coerceAtLeast(1.06f))
        }
        if (sents.size >= 3) sents.last().let { s ->
            val b = min(s.last().endMs + 600, keep.last().last)
            // começa depois do que já estiver acontecendo ali
            val a = maxOf(s.first().startMs - 80, out.filter { it.atMs < b }.maxOfOrNull { it.endMs } ?: 0L)
            if (b - a > 1000) out += CamFx(a, CamMove.ZoomOut, (b - a).toInt(), 1, amount = close)
        }
        return out.sortedBy { it.atMs }
    }
}
