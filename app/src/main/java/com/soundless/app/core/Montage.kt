package com.soundless.app.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Um clipe da montagem: um pedaço de um arquivo de origem.
 *
 * [srcStart]..[srcEnd] é o trecho do original que está dentro do arquivo montado (muda só ao
 * dividir). [inMs]..[outMs] é o que fica no vídeo (aparar): mexer nisso é instantâneo, vira
 * um corte como os de pausa. Tudo em milissegundos do ORIGINAL.
 */
data class MontageClip(
    val id: String,
    val uri: String,
    val name: String,
    val sourceMs: Long,
    val srcStart: Long,
    val srcEnd: Long,
    val inMs: Long = srcStart,
    val outMs: Long = srcEnd,
    /** Excluído: some na hora (vira corte) e sai do arquivo na próxima montagem. */
    val removed: Boolean = false,
    /** Transição na entrada deste clipe (emenda com o anterior). Null = a mesma dos cortes. */
    val transitionIn: Transition? = null,
) {
    val length get() = srcEnd - srcStart
    val keptMs get() = (outMs - inMs).coerceAtLeast(0)
}

/** Onde cada clipe está no arquivo montado. */
data class Placed(val clip: MontageClip, val atMs: Long) {
    val endMs get() = atMs + clip.length
    /** Trecho que fica, em tempo do arquivo montado. */
    val kept get() = (atMs + clip.inMs - clip.srcStart)..(atMs + clip.outMs - clip.srcStart)
}

/**
 * Montagem de vários clipes. O arquivo montado tem os clipes em sequência (cada um com o
 * seu [MontageClip.srcStart]..[MontageClip.srcEnd]); aparar e excluir são cortes por cima
 * dele, então aparecem na hora. Só reordenar e adicionar exigem montar o arquivo de novo.
 *
 * As legendas e os cortes manuais ficam presos ao clipe de origem: ao montar de novo, cada
 * palavra vai para onde o clipe dela foi parar ([mapper]); nada é transcrito outra vez.
 */
data class Montage(val clips: List<MontageClip>) {
    val placed: List<Placed> by lazy {
        var at = 0L
        clips.map { c -> Placed(c, at).also { at += c.length } }
    }
    val durationMs: Long get() = clips.sumOf { it.length }
    val visible: List<Placed> get() = placed.filterNot { it.clip.removed }

    /** O arquivo montado tem só [clips] na ordem, sem excluídos (não precisa montar de novo). */
    fun sameFileAs(other: Montage): Boolean =
        clips.map { Triple(it.uri, it.srcStart, it.srcEnd) }.let { a ->
            // dividir não muda o arquivo: junta as divisões contíguas antes de comparar
            merged(a) == merged(other.clips.map { Triple(it.uri, it.srcStart, it.srcEnd) })
        }

    /** Trechos que não entram no vídeo: pontas aparadas e clipes excluídos (tempo do arquivo). */
    fun clipCuts(): List<LongRange> = placed.flatMap { p ->
        val c = p.clip
        if (c.removed || c.keptMs <= 0) listOf(p.atMs..p.endMs)
        else listOfNotNull(
            (p.atMs..p.kept.first).takeIf { it.last - it.first > 0 },
            (p.kept.last..p.endMs).takeIf { it.last - it.first > 0 },
        )
    }

    /** Começo de cada clipe depois do primeiro (as emendas), em tempo do arquivo. */
    fun junctions(): List<Long> = visible.drop(1).map { it.kept.first }

    /** Transição escolhida em cada emenda (só as que têm escolha própria). */
    fun junctionKinds(): Map<Long, Transition> = visible.drop(1).mapNotNull { p -> p.clip.transitionIn?.let { p.kept.first to it } }.toMap()

    fun locate(ms: Long): Pair<MontageClip, Long>? {
        val p = placed.firstOrNull { ms >= it.atMs && ms < it.endMs } ?: placed.lastOrNull()?.takeIf { ms == it.endMs } ?: return null
        return p.clip to (p.clip.srcStart + (ms - p.atMs))
    }

    fun timeOf(clipId: String, srcMs: Long): Long? {
        val p = placed.firstOrNull { it.clip.id == clipId && srcMs >= it.clip.srcStart && srcMs <= it.clip.srcEnd } ?: return null
        return p.atMs + (srcMs - p.clip.srcStart)
    }

    fun indexOf(id: String) = clips.indexOfFirst { it.id == id }

    /** Divide o clipe no instante [ms] (tempo do arquivo). Não muda o arquivo. */
    fun splitAt(ms: Long, newId: String): Montage? {
        val p = visible.firstOrNull { ms > it.kept.first + 150 && ms < it.kept.last - 150 } ?: return null
        val c = p.clip
        val src = c.srcStart + (ms - p.atMs)
        val a = c.copy(srcEnd = src, outMs = minOf(c.outMs, src))
        val b = c.copy(id = newId, srcStart = src, inMs = maxOf(c.inMs, src))
        val i = clips.indexOf(c)
        return Montage(clips.toMutableList().apply { set(i, a); add(i + 1, b) })
    }

    fun update(id: String, f: (MontageClip) -> MontageClip) = Montage(clips.map { if (it.id == id) f(it) else it })

    /** Montagem que vai para o próximo arquivo: sem os excluídos. */
    fun compacted() = Montage(clips.filterNot { it.removed })

    fun toJson(): JSONObject = JSONObject().put("clips", JSONArray().apply {
        clips.forEach { c ->
            put(
                JSONObject().put("id", c.id).put("uri", c.uri).put("name", c.name).put("sourceMs", c.sourceMs)
                    .put("srcStart", c.srcStart).put("srcEnd", c.srcEnd).put("in", c.inMs).put("out", c.outMs).put("removed", c.removed).put("tr", c.transitionIn?.name ?: ""),
            )
        }
    })

    companion object {
        fun fromJson(o: JSONObject): Montage {
            val a = o.getJSONArray("clips")
            return Montage(
                (0 until a.length()).map { i ->
                    val c = a.getJSONObject(i)
                    MontageClip(
                        c.getString("id"), c.getString("uri"), c.optString("name"), c.getLong("sourceMs"),
                        c.getLong("srcStart"), c.getLong("srcEnd"), c.getLong("in"), c.getLong("out"), c.optBoolean("removed"),
                        c.optString("tr").takeIf { it.isNotBlank() }?.let { n -> runCatching { Transition.valueOf(n) }.getOrNull() },
                    )
                },
            )
        }

        fun newId(): String = java.util.UUID.randomUUID().toString().take(8)

        private fun merged(list: List<Triple<String, Long, Long>>): List<Triple<String, Long, Long>> {
            val out = mutableListOf<Triple<String, Long, Long>>()
            for (t in list) {
                val l = out.lastOrNull()
                if (l != null && l.first == t.first && l.third == t.second) out[out.lastIndex] = Triple(l.first, l.second, t.third) else out += t
            }
            return out
        }

        /** Tempo do arquivo antigo → tempo do novo, seguindo o clipe de cada instante (null = saiu). */
        fun mapper(old: Montage, new: Montage): (Long) -> Long? = { t -> old.locate(t)?.let { (c, src) -> new.timeOf(c.id, src) } }

        /** Um trecho inteiro, só se continuar inteiro e contínuo no novo arquivo. */
        fun mapRange(r: LongRange, f: (Long) -> Long?): LongRange? {
            val a = f(r.first) ?: return null
            val b = f((r.last - 1).coerceAtLeast(r.first))?.plus(if (r.last > r.first) 1 else 0) ?: return null
            if (b < a || kotlin.math.abs((b - a) - (r.last - r.first)) > 5) return null
            return a..b
        }

        /** Trechos (tempo do novo arquivo) dos clipes que não estavam na montagem antiga: precisam de transcrição. */
        fun newRanges(old: Montage, new: Montage): List<LongRange> {
            val known = old.clips.map { it.id }.toSet()
            return new.placed.filter { it.clip.id !in known && !it.clip.removed }.map { it.atMs..it.endMs }
        }
    }
}

/** Legendas levadas para o novo arquivo: cada palavra acompanha o clipe dela; quebra de bloco em cada emenda. */
fun SubtitleDoc.remapped(f: (Long) -> Long?, junctions: List<Long>): SubtitleDoc {
    fun r(x: LongRange) = Montage.mapRange(x, f)
    val ws = words.mapNotNull { w -> r(w.startMs..w.endMs)?.let { w.copy(startMs = it.first, endMs = it.last) } }.sortedBy { it.startMs }
    return copy(
        words = ws.breakAt(junctions),
        translation = translation.mapNotNull { l -> r(l.startMs..l.endMs)?.let { l.copy(startMs = it.first, endMs = it.last) } }.sortedBy { it.startMs },
        vocalizations = vocalizations.mapNotNull { r(it) }.sortedBy { it.first },
        sourceWords = sourceWords.mapNotNull { w -> r(w.startMs..w.endMs)?.let { w.copy(startMs = it.first, endMs = it.last) } }.sortedBy { it.startMs },
    )
}

/** Um bloco de legenda nunca atravessa a emenda de dois clipes. */
fun List<SubWord>.breakAt(junctions: List<Long>): List<SubWord> = mapIndexed { i, w ->
    val next = getOrNull(i + 1)
    if (next != null && !w.breakAfter && junctions.any { j -> w.startMs < j && next.startMs >= j }) w.copy(breakAfter = true, joinNext = false) else w
}

/** Cortes feitos à mão (texto, "manter") levados para o novo arquivo. */
fun VideoEdit.remapped(f: (Long) -> Long?): VideoEdit = copy(
    textCuts = textCuts.mapNotNull { Montage.mapRange(it, f) },
    restored = restored.mapNotNull { Montage.mapRange(it, f) },
    keep = keep.mapNotNull(f).toSet(),
)
