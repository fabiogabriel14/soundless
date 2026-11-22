package com.soundless.app.media

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Gravador de WAV PCM (16 ou 24-bit) com cabeçalho corrigido no [close]. */
class WavWriter(
    private val file: File,
    private val sampleRate: Int,
    private val channels: Int,
    private val bits: Int = 24,
) : AutoCloseable {
    private val raf = RandomAccessFile(file, "rw").apply { setLength(0) }
    private val bytesPerSample = bits / 8
    private var dataBytes = 0L
    private var scratch = ByteBuffer.allocate(0)

    init {
        raf.write(ByteArray(44))
    }

    /** [frames] quadros intercalados, float −1..1. */
    fun write(buf: FloatArray, frames: Int, offset: Int = 0) {
        val n = frames * channels
        val bytes = n * bytesPerSample
        if (scratch.capacity() < bytes) scratch = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN)
        scratch.clear()
        for (i in 0 until n) {
            val v = buf[offset + i].coerceIn(-1f, 1f)
            if (bits == 24) {
                val s = (v * 8_388_607f).toInt()
                scratch.put((s and 0xFF).toByte())
                scratch.put((s shr 8 and 0xFF).toByte())
                scratch.put((s shr 16 and 0xFF).toByte())
            } else {
                scratch.putShort((v * 32_767f).toInt().toShort())
            }
        }
        raf.write(scratch.array(), 0, bytes)
        dataBytes += bytes
    }

    override fun close() {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt((36 + dataBytes).toInt())
        h.put("WAVE".toByteArray()); h.put("fmt ".toByteArray())
        h.putInt(16); h.putShort(1); h.putShort(channels.toShort())
        h.putInt(sampleRate); h.putInt(sampleRate * channels * bytesPerSample)
        h.putShort((channels * bytesPerSample).toShort()); h.putShort(bits.toShort())
        h.put("data".toByteArray()); h.putInt(dataBytes.toInt())
        raf.seek(0)
        raf.write(h.array())
        raf.close()
    }
}
