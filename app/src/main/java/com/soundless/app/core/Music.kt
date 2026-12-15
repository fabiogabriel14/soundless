package com.soundless.app.core

import kotlin.math.max
import kotlin.math.pow

/** Música de fundo. O volume abaixa sozinho enquanto alguém fala (ducking). */
data class MusicSettings(
    val uri: String? = null,
    val name: String = "",
    /** Volume da música sem fala, em dB (0 = original). */
    val volumeDb: Float = -14f,
    /** Quanto abaixa durante a fala, em dB. */
    val duckDb: Float = -12f,
    val fadeInMs: Int = 800,
    val fadeOutMs: Int = 1800,
    /** De onde a música começa (pular a introdução). */
    val startMs: Long = 0,
    /** Onde a música entra no vídeo final (ms). */
    val inMs: Long = 0,
    /** Onde a música sai do vídeo final (ms); −1 = até o fim do vídeo. */
    val outMs: Long = -1,
    /** Recomeça quando acaba (senão, para no fim da música). */
    val loop: Boolean = true,
    /** Duração do arquivo de música (ms), 0 = ainda não sabida. */
    val lengthMs: Long = 0,
    val effect: MusicFx = MusicFx.None,
) {
    val enabled get() = uri != null

    /** Fim da música no vídeo final, dado o tamanho do vídeo. */
    fun endIn(totalMs: Long): Long {
        var e = if (outMs >= 0) minOf(outMs, totalMs) else totalMs
        if (!loop && lengthMs > 0) e = minOf(e, inMs + (lengthMs - startMs).coerceAtLeast(0))
        return e.coerceAtLeast(inMs)
    }
}

/** Efeito de cor na música. */
enum class MusicFx(val label: String, val detail: String) {
    None("Original", "Sem efeito"),
    Muffled("Abafada", "Como se tocasse na sala ao lado"),
    Radio("Rádio", "Som fino de rádio ou celular"),
    Bass("Mais grave", "Reforça o grave e a batida"),
    Bright("Mais brilho", "Realça os agudos"),
}

/**
 * Curva de ganho da música no tempo do vídeo FINAL, a cada 10 ms: volume base, abaixa
 * na fala (ataque de 120 ms, solta em 450 ms, com 200 ms de antecipação para não
 * "engolir" a primeira sílaba), fade-in no começo e fade-out no fim.
 */
class DuckEnvelope(private val gains: FloatArray) {
    fun at(outMs: Long): Float {
        if (gains.isEmpty()) return 0f
        val f = outMs / 10f
        val i = f.toInt().coerceIn(0, gains.lastIndex)
        val j = (i + 1).coerceAtMost(gains.lastIndex)
        val k = (f - i).coerceIn(0f, 1f)
        return gains[i] + (gains[j] - gains[i]) * k
    }

    companion object {
        private fun db(v: Float) = 10f.pow(v / 20f)

        /** [speech] = há fala no instante (tempo do vídeo final, passos de 10 ms). */
        fun build(m: MusicSettings, totalMs: Long, speech: BooleanArray): DuckEnvelope {
            val n = (totalMs / 10).toInt().coerceAtLeast(1)
            val base = db(m.volumeDb)
            val duck = db(m.volumeDb + m.duckDb)
            // antecipa a fala em 200 ms
            val lead = 20
            val target = FloatArray(n) { i ->
                var talk = false
                for (k in i..minOf(speech.lastIndex, i + lead)) if (k >= 0 && speech[k]) { talk = true; break }
                if (talk) duck else base
            }
            val g = FloatArray(n)
            var cur = base
            val attack = 1f - (-10f / 120f).let { kotlin.math.exp(it) }
            val release = 1f - (-10f / 450f).let { kotlin.math.exp(it) }
            for (i in 0 until n) {
                val t = target[i]
                cur += (t - cur) * if (t < cur) attack else release
                g[i] = cur
            }
            // janela da música no vídeo: entra em inMs, sai no fim escolhido; fades nas bordas
            val a = (m.inMs / 10).toInt()
            val b = (m.endIn(totalMs) / 10).toInt()
            val fi = max(1, m.fadeInMs / 10)
            val fo = max(1, m.fadeOutMs / 10)
            for (i in 0 until n) {
                if (i < a || i >= b) { g[i] = 0f; continue }
                var f = 1f
                if (i - a < fi) f = (i - a) / fi.toFloat()
                if (b - i < fo) f = minOf(f, (b - i) / fo.toFloat())
                g[i] *= f.coerceIn(0f, 1f)
            }
            return DuckEnvelope(g)
        }

        /** Fala no tempo final, a partir da análise (nível a cada 10 ms) ou das palavras. */
        fun speechTimeline(keep: List<LongRange>, analysis: Analysis?, words: List<SubWord>?, thresholdDb: Float = -42f): BooleanArray {
            val total = keep.sumOf { it.last - it.first }
            val n = (total / 10).toInt().coerceAtLeast(1)
            val out = BooleanArray(n)
            var acc = 0L
            val sorted = words?.sortedBy { it.startMs }
            var wi = 0
            for (seg in keep) {
                var ms = seg.first
                while (ms < seg.last) {
                    val o = ((acc + ms - seg.first) / 10).toInt()
                    if (o in 0 until n) {
                        out[o] = when {
                            analysis != null -> {
                                val f = ((ms - analysis.offsetMs) / 10).toInt()
                                f in analysis.frameDb.indices && analysis.frameDb[f] > thresholdDb
                            }
                            sorted != null -> {
                                while (wi < sorted.size && sorted[wi].endMs <= ms) wi++
                                wi < sorted.size && ms >= sorted[wi].startMs
                            }
                            else -> false
                        }
                    }
                    ms += 10
                }
                acc += seg.last - seg.first
            }
            return out
        }
    }
}
