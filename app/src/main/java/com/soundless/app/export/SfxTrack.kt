package com.soundless.app.export

import com.soundless.app.core.SfxSynth
import com.soundless.app.core.SubSfx
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.media.WavWriter
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Sons de entrada das legendas no vídeo exportado. */
object SfxTrack {
    /** Um som na trilha final: instante (ms, no vídeo final), tipo, duração e volume. */
    data class Ev(val ms: Long, val kind: SubSfx, val durMs: Int, val db: Float, val src: String? = null)

    /** Instante no vídeo final de um tempo do original; null se caiu num trecho cortado. */
    private fun mapTime(ms: Long, segments: List<LongRange>, snapForward: Boolean): Long? {
        var offset = 0L
        for (seg in segments) {
            if (ms < seg.first) return if (snapForward) offset else null
            if (ms <= seg.last) return offset + (ms - seg.first)
            offset += seg.last - seg.first
        }
        return null
    }

    /** Todos os sons: os automáticos (se ligados) e os colocados à mão, já no tempo final. */
    fun events(subs: SubtitleDoc, segments: List<LongRange>): List<Ev> {
        val out = ArrayList<Ev>()
        if (subs.style.sfx != SubSfx.None) {
            val cues = subs.cues()
            var last = Long.MIN_VALUE / 2
            for (c in SfxSynth.events(subs, cues).map { cues[it] }) {
                val m = mapTime(c.startMs, segments, true) ?: continue
                if (m - last > 60) { out += Ev(m, subs.style.sfx, 0, subs.style.sfxDb); last = m }
            }
        }
        for (s in subs.sounds) {
            // som que começa antes do vídeo (ex.: whoosh antes da 1ª palavra) entra no início
            val m = mapTime(s.atMs, segments, s.atMs < (segments.firstOrNull()?.first ?: 0L)) ?: continue
            out += Ev(m, s.kind, if (s.src != null && s.durMs in 1 until s.srcMs) s.durMs else if (s.src != null) 0 else s.durMs, s.db, s.src)
        }
        return out.sortedBy { it.ms }
    }

    private val cache = HashMap<String, FloatArray>()
    private fun clip(e: Ev, rate: Int, k: Int): FloatArray {
        if (e.src != null) return cache.getOrPut("${e.src}_${e.durMs}_$rate") { com.soundless.app.media.UserSounds.pcm(e.src, rate, e.durMs) }
        val d = if (e.kind.stretch) e.durMs else 0
        val v = k % 6
        return cache.getOrPut("${e.kind}_${d}_${rate}_$v") { SfxSynth.render(e.kind, rate, SfxSynth.pitchFor(v), d) }
    }

    /** Trilha só com os sons, do tamanho exato do vídeo final (mono, 32 kHz: leve até em vídeos longos). */
    fun writeTrack(file: File, events: List<Ev>, totalMs: Long, rate: Int = 32_000) {
        val total = (totalMs * rate / 1000).toInt().coerceAtLeast(1)
        val sounds = events.mapIndexed { k, e -> clip(e, rate, k) }
        val gains = events.map { SfxSynth.gain(it.db) }
        val starts = events.map { (it.ms * rate / 1000).toInt() }
        WavWriter(file, rate, 1, bits = 16).use { w ->
            val chunk = FloatArray(rate)
            var pos = 0
            while (pos < total) {
                val len = minOf(chunk.size, total - pos)
                java.util.Arrays.fill(chunk, 0f)
                for (k in starts.indices) {
                    val s = sounds[k]
                    if (starts[k] >= pos + len || starts[k] + s.size <= pos) continue
                    val from = maxOf(pos, starts[k])
                    val to = minOf(pos + len, starts[k] + s.size)
                    for (i in from until to) chunk[i - pos] += s[i - starts[k]] * gains[k]
                }
                for (i in 0 until len) chunk[i] = chunk[i].coerceIn(-1f, 1f)
                w.write(chunk, len)
                pos += len
            }
        }
    }

    /** Mistura os sons dentro de um WAV PCM existente (16 ou 24 bits), no lugar. */
    fun mixInto(wav: File, events: List<Ev>) {
        RandomAccessFile(wav, "rw").use { raf ->
            val hdr = ByteArray(44)
            raf.readFully(hdr)
            val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
            val channels = bb.getShort(22).toInt()
            val rate = bb.getInt(24)
            val bits = bb.getShort(34).toInt()
            if (bits != 16 && bits != 24 || channels < 1) return
            val bps = bits / 8
            val frameBytes = bps * channels
            val dataLen = raf.length() - 44
            events.forEachIndexed { k, e ->
                val s = clip(e, rate, k)
                val g = SfxSynth.gain(e.db)
                val start = e.ms * rate / 1000 * frameBytes
                if (start >= dataLen) return@forEachIndexed
                val bytes = minOf(s.size.toLong() * frameBytes, dataLen - start).toInt()
                val buf = ByteArray(bytes)
                raf.seek(44 + start)
                raf.readFully(buf)
                val b = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
                val frames = bytes / frameBytes
                for (f in 0 until frames) for (ch in 0 until channels) {
                    val at = f * frameBytes + ch * bps
                    val v = if (bits == 16) b.getShort(at) / 32768f
                    else ((buf[at].toInt() and 0xFF) or ((buf[at + 1].toInt() and 0xFF) shl 8) or (buf[at + 2].toInt() shl 16)) / 8_388_608f
                    val m = (v + s[f] * g).coerceIn(-1f, 1f)
                    if (bits == 16) b.putShort(at, (m * 32767f).toInt().toShort())
                    else {
                        val q = (m * 8_388_607f).toInt()
                        buf[at] = (q and 0xFF).toByte(); buf[at + 1] = (q shr 8 and 0xFF).toByte(); buf[at + 2] = (q shr 16 and 0xFF).toByte()
                    }
                }
                raf.seek(44 + start)
                raf.write(buf)
            }
        }
    }
}
