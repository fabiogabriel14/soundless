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
    /** Instantes (no vídeo final, ms) em que cada legenda aparece. */
    fun cueTimes(subs: SubtitleDoc, segments: List<LongRange>): List<Long> {
        val out = ArrayList<Long>()
        val cues = subs.cues()
        for (c in SfxSynth.events(subs, cues).map { cues[it] }) {
            var offset = 0L
            var mapped: Long? = null
            for (seg in segments) {
                if (c.startMs < seg.first) { mapped = offset; break }
                if (c.startMs <= seg.last) { mapped = offset + (c.startMs - seg.first); break }
                offset += seg.last - seg.first
            }
            mapped?.let { if (out.isEmpty() || it - out.last() > 60) out += it }
        }
        return out
    }

    private fun clips(kind: SubSfx, rate: Int, n: Int): List<FloatArray> = (0 until 6).map { SfxSynth.render(kind, rate, SfxSynth.pitchFor(it + n)) }

    /** Trilha só com os sons, do tamanho exato do vídeo final (mono, 22 kHz: leve até em vídeos longos). */
    fun writeTrack(file: File, kind: SubSfx, db: Float, times: List<Long>, totalMs: Long, rate: Int = 32_000) {
        val g = SfxSynth.gain(db)
        val sounds = clips(kind, rate, 0)
        val total = (totalMs * rate / 1000).toInt().coerceAtLeast(1)
        val starts = times.map { (it * rate / 1000).toInt() }
        WavWriter(file, rate, 1, bits = 16).use { w ->
            val chunk = FloatArray(rate)
            var pos = 0
            var first = 0
            while (pos < total) {
                val len = minOf(chunk.size, total - pos)
                java.util.Arrays.fill(chunk, 0f)
                // eventos que tocam neste pedaço
                while (first < starts.size && starts[first] + sounds[first % sounds.size].size < pos) first++
                var k = first
                while (k < starts.size && starts[k] < pos + len) {
                    val s = sounds[k % sounds.size]
                    val from = maxOf(pos, starts[k])
                    val to = minOf(pos + len, starts[k] + s.size)
                    for (i in from until to) chunk[i - pos] += s[i - starts[k]] * g
                    k++
                }
                w.write(chunk, len)
                pos += len
            }
        }
    }

    /** Mistura os sons dentro de um WAV PCM existente (16 ou 24 bits), no lugar. */
    fun mixInto(wav: File, kind: SubSfx, db: Float, times: List<Long>) {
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
            val g = SfxSynth.gain(db)
            val sounds = clips(kind, rate, 0)
            times.forEachIndexed { k, ms ->
                val s = sounds[k % sounds.size]
                val start = ms * rate / 1000 * frameBytes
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
