package com.soundless.app.export

import android.graphics.Bitmap
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.subtitles.SubtitleRenderer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Vídeo com letra feito "à mão", sem o Transformer: o fundo e a letra são desenhados
 * quadro a quadro na superfície do codificador H.264 do aparelho, e o áudio (WAV já
 * processado) vira AAC. Funciona igual em qualquer celular e não trava no muxer.
 */
object LyricVideoEncoder {
    private const val FPS = 30
    private const val TIMEOUT_US = 10_000L

    /** Quadros do vídeo final → instante da fala no arquivo original (pula os cortes). */
    private fun sourceMs(outMs: Long, segments: List<LongRange>): Long {
        var acc = 0L
        for (s in segments) {
            val len = s.last - s.first
            if (outMs < acc + len) return s.first + (outMs - acc)
            acc += len
        }
        return segments.lastOrNull()?.last ?: outMs
    }

    private class Sample(val data: ByteArray, val ptsUs: Long, val flags: Int)

    suspend fun encode(
        wav: File,
        background: Bitmap,
        renderer: SubtitleRenderer?,
        doc: SubtitleDoc?,
        segments: List<LongRange>,
        width: Int,
        height: Int,
        out: File,
        onProgress: (Float) -> Unit,
    ) {
        val pcm = WavPcm(wav)
        val durationUs = pcm.frames * 1_000_000L / pcm.rate
        // 1) áudio → AAC (guardado na memória: ~1,5 MB por minuto)
        val (audioFormat, audioSamples) = encodeAudio(pcm) { onProgress(it * 0.15f) }
        currentCoroutineContext().ensureActive()

        // 2) vídeo
        val mime = MediaFormat.MIMETYPE_VIDEO_AVC
        val fmt = MediaFormat.createVideoFormat(mime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            // fundo parado comprime muito: 6 Mbps sobra para letra nítida em 1080p
            setInteger(MediaFormat.KEY_BIT_RATE, if (width * height >= 1920 * 1080) 6_000_000 else 4_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        val enc = MediaCodec.createEncoderByType(mime)
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = enc.createInputSurface()
        enc.start()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var videoTrack = -1
        var audioTrack = -1
        var started = false
        var framesOut = 0L
        val info = MediaCodec.BufferInfo()
        val cues = doc?.cues().orEmpty()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val totalFrames = (durationUs * FPS / 1_000_000L).coerceAtLeast(1)

        fun drain(endOfStream: Boolean) {
            while (true) {
                val idx = enc.dequeueOutputBuffer(info, if (endOfStream) TIMEOUT_US else 0)
                when {
                    idx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        videoTrack = muxer.addTrack(enc.outputFormat)
                        audioTrack = muxer.addTrack(audioFormat)
                        muxer.start()
                        started = true
                        // o áudio inteiro vai primeiro; o muxer intercala ao gravar
                        val ab = ByteBuffer.allocateDirect(64 * 1024)
                        val ai = MediaCodec.BufferInfo()
                        for (s in audioSamples) {
                            val buf = if (s.data.size <= ab.capacity()) ab else ByteBuffer.allocateDirect(s.data.size)
                            buf.clear(); buf.put(s.data); buf.flip()
                            ai.set(0, s.data.size, s.ptsUs, s.flags)
                            muxer.writeSampleData(audioTrack, buf, ai)
                        }
                    }
                    idx >= 0 -> {
                        val b = enc.getOutputBuffer(idx)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && started) {
                            // tempo pelo número do quadro (a superfície carimba a hora do relógio)
                            info.presentationTimeUs = framesOut * 1_000_000L / FPS
                            b.position(info.offset); b.limit(info.offset + info.size)
                            muxer.writeSampleData(videoTrack, b, info)
                            framesOut++
                        }
                        enc.releaseOutputBuffer(idx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        try {
            for (f in 0 until totalFrames) {
                currentCoroutineContext().ensureActive()
                val outMs = f * 1000L / FPS
                val c = surface.lockHardwareCanvas()
                try {
                    c.drawBitmap(background, null, android.graphics.Rect(0, 0, width, height), paint)
                    if (renderer != null && doc != null) renderer.draw(c, width, height, doc, cues, sourceMs(outMs, segments), outputMs = outMs)
                } finally {
                    surface.unlockCanvasAndPost(c)
                }
                drain(false)
                if (f % 15 == 0L) onProgress(0.15f + 0.85f * f / totalFrames)
            }
            enc.signalEndOfInputStream()
            drain(true)
        } finally {
            runCatching { enc.stop() }
            enc.release()
            surface.release()
            runCatching { if (started) muxer.stop() }
            muxer.release()
        }
        if (!started || framesOut == 0L) error("O codificador de vídeo não gerou quadros.")
        onProgress(1f)
    }

    /** PCM 16/24 bits de um WAV (o renderizador grava 24 bits). */
    private class WavPcm(file: File) {
        val raf = RandomAccessFile(file, "r")
        var rate = 48000; var channels = 2; var bits = 16
        var dataStart = 44L; var dataLen = 0L

        init {
            val h = ByteArray(12); raf.readFully(h)
            var pos = 12L
            while (pos + 8 <= raf.length()) {
                raf.seek(pos)
                val id = ByteArray(4); raf.readFully(id)
                val len = Integer.reverseBytes(raf.readInt()).toLong() and 0xffffffffL
                val name = String(id)
                if (name == "fmt ") {
                    val b = ByteArray(16); raf.readFully(b)
                    val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
                    bb.short; channels = bb.short.toInt(); rate = bb.int; bb.int; bb.short; bits = bb.short.toInt()
                } else if (name == "data") {
                    dataStart = pos + 8
                    dataLen = minOf(len, raf.length() - dataStart)
                    break
                }
                pos += 8 + len + (len and 1)
            }
        }

        val frames get() = dataLen / (channels * bits / 8)
    }

    private suspend fun encodeAudio(p: WavPcm, onProgress: (Float) -> Unit): Pair<MediaFormat, List<Sample>> {
        val outCh = p.channels.coerceIn(1, 2)
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, p.rate, outCh).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, if (outCh == 2) 192_000 else 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        enc.start()
        val samples = ArrayList<Sample>()
        var outFormat: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        val bytesIn = p.bits / 8
        val frameBytes = p.channels * bytesIn
        val chunkFrames = 2048
        val raw = ByteArray(chunkFrames * frameBytes)
        var frame = 0L
        var inputDone = false
        p.raf.seek(p.dataStart)
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val ii = enc.dequeueInputBuffer(TIMEOUT_US)
                    if (ii >= 0) {
                        val ib = enc.getInputBuffer(ii)!!
                        ib.clear()
                        val n = minOf(chunkFrames.toLong(), p.frames - frame, (ib.capacity() / (outCh * 2)).toLong()).toInt()
                        if (n <= 0) {
                            enc.queueInputBuffer(ii, 0, 0, frame * 1_000_000L / p.rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            p.raf.readFully(raw, 0, n * frameBytes)
                            ib.order(ByteOrder.LITTLE_ENDIAN)
                            for (i in 0 until n) {
                                for (c in 0 until outCh) {
                                    val o = i * frameBytes + c * bytesIn
                                    val v = when (bytesIn) {
                                        3 -> ((raw[o].toInt() and 0xff) shl 8) or ((raw[o + 1].toInt() and 0xff) shl 16) or (raw[o + 2].toInt() shl 24)
                                        else -> ((raw[o].toInt() and 0xff) or (raw[o + 1].toInt() shl 8)) shl 16
                                    }
                                    ib.putShort((v shr 16).toShort())
                                }
                            }
                            enc.queueInputBuffer(ii, 0, n * outCh * 2, frame * 1_000_000L / p.rate, 0)
                            frame += n
                            if (frame % (chunkFrames * 20) == 0L) onProgress(frame.toFloat() / p.frames)
                        }
                    }
                }
                val oi = enc.dequeueOutputBuffer(info, TIMEOUT_US)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) outFormat = enc.outputFormat
                else if (oi >= 0) {
                    val ob = enc.getOutputBuffer(oi)!!
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val d = ByteArray(info.size)
                        ob.position(info.offset); ob.get(d)
                        samples += Sample(d, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    }
                    enc.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { enc.stop() }
            enc.release()
            p.raf.close()
        }
        return (outFormat ?: error("O codificador de áudio não iniciou.")) to samples
    }
}
