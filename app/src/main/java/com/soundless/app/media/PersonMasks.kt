package com.soundless.app.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.soundless.app.core.Camera
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.MotionPlan
import com.soundless.app.core.MotionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Máscara da pessoa em cada instante do vídeo, para o efeito "texto atrás de você".
 * Calculada no aparelho (ML Kit, segmentação de pessoa) uma vez por vídeo e guardada em
 * arquivo: ~10 máscaras por segundo em baixa resolução; entre duas máscaras, mistura.
 */
class PersonMaskFile(private val file: File) {
    val width: Int
    val height: Int
    val stepMs: Int
    val count: Int
    private val raf = RandomAccessFile(file, "r")
    private val frameBytes: Int
    private val a: ByteArray
    private val b: ByteArray
    private var bmp: Bitmap? = null
    private var buf: ByteBuffer? = null
    private var lastMs = Long.MIN_VALUE

    /** Formato comprimido: posição de cada quadro (count + 1 entradas) a partir de [dataStart]. */
    private val offsets: LongArray?
    private val dataStart: Long
    private val inflater = java.util.zip.Inflater()
    private var zbuf = ByteArray(0)

    init {
        var offs: LongArray? = null
        DataInputStream(file.inputStream().buffered()).use { d ->
            val magic = d.readInt()
            require(magic == MAGIC || magic == MAGIC_Z)
            width = d.readInt(); height = d.readInt(); stepMs = d.readInt(); count = d.readInt()
            if (magic == MAGIC_Z) offs = LongArray(count + 1) { d.readLong() }
        }
        offsets = offs
        dataStart = if (offs != null) HEADER + (count + 1) * 8L else HEADER
        frameBytes = width * height
        a = ByteArray(frameBytes)
        b = ByteArray(frameBytes)
    }

    /** Máscara (ALPHA_8, alfa = pessoa) no instante [ms] do original; reaproveita o mesmo bitmap. */
    @Synchronized
    fun at(ms: Long): Bitmap? {
        if (count == 0) return null
        val bm = bmp ?: Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8).also {
            bmp = it
            buf = ByteBuffer.allocate(it.rowBytes * height)
        }
        val key = ms / 15
        if (key == lastMs) return bm
        lastMs = key
        val pos = ms.toFloat() / stepMs
        if (stepMs <= 50) {
            // uma máscara por quadro: usa a do quadro (misturar dois instantes cria fantasmas)
            read(Math.round(pos).coerceIn(0, count - 1), a)
        }
        val i0 = pos.toInt().coerceIn(0, count - 1)
        val i1 = (i0 + 1).coerceAtMost(count - 1)
        val f = (pos - i0).coerceIn(0f, 1f)
        if (stepMs > 50) read(i0, a)
        if (stepMs > 50 && i1 != i0 && f > 0.02f) {
            read(i1, b)
            val k = (f * 256).toInt()
            for (j in 0 until frameBytes) a[j] = (((a[j].toInt() and 0xFF) * (256 - k) + (b[j].toInt() and 0xFF) * k) shr 8).toByte()
        }
        val bb = buf!!
        bb.clear()
        val row = bm.rowBytes
        for (y in 0 until height) {
            bb.position(y * row)
            bb.put(a, y * width, width)
        }
        bb.rewind()
        bm.copyPixelsFromBuffer(bb)
        return bm
    }

    private fun read(i: Int, into: ByteArray) {
        val o = offsets
        if (o == null) {
            raf.seek(HEADER + i.toLong() * frameBytes)
            raf.readFully(into)
            return
        }
        val len = (o[i + 1] - o[i]).toInt()
        if (zbuf.size < len) zbuf = ByteArray(len)
        raf.seek(dataStart + o[i])
        raf.readFully(zbuf, 0, len)
        inflater.reset()
        inflater.setInput(zbuf, 0, len)
        var n = 0
        while (n < into.size && !inflater.finished()) { val k = inflater.inflate(into, n, into.size - n); if (k == 0 && inflater.needsInput()) break; n += k }
    }

    fun close() = runCatching { raf.close() }

    /**
     * Movimento acumulado do CENÁRIO (sem a pessoa) no instante [ms], em frações da largura e
     * altura do quadro: é o quanto a parede andou desde o início. Null se não foi calculado.
     */
    fun sceneAt(ms: Long, out: FloatArray): Boolean {
        val t = track ?: return false
        if (t.size < 4) return false
        val n = t.size / 2
        val f = (ms.toFloat() / stepMs).coerceIn(0f, (n - 1).toFloat())
        val i = f.toInt().coerceAtMost(n - 2); val k = f - i
        out[0] = t[i * 2] + (t[i * 2 + 2] - t[i * 2]) * k
        out[1] = t[i * 2 + 1] + (t[i * 2 + 3] - t[i * 2 + 1]) * k
        return true
    }

    private val track: FloatArray? = runCatching {
        val tf = File(file.parentFile, file.nameWithoutExtension + ".cmot")
        if (!tf.exists()) null else java.io.DataInputStream(tf.inputStream().buffered()).use { i ->
            if (i.readInt() != MOT_MAGIC) null else FloatArray(i.readInt() * 2) { i.readFloat() }
        }
    }.getOrNull()

    companion object {
        const val MAGIC = 0x504D534B // "PMSK"
        const val MOT_MAGIC = 0x434D4F54 // "CMOT"
        const val HEADER = 20L
        const val MAGIC_Z = 0x504D535A // "PMSZ": quadros comprimidos
    }
}

/** Grava as máscaras comprimidas (máscaras de recorte encolhem ~10x). */
private class MaskWriter(private val dest: File, private val w: Int, private val h: Int, private val step: Int, private val count: Int) : AutoCloseable {
    private val blobs = File(dest.parentFile, dest.name + ".z")
    private val out = blobs.outputStream().buffered(1 shl 16)
    private val offs = LongArray(count + 1)
    private var n = 0
    private var pos = 0L
    private val def = java.util.zip.Deflater(3)
    private val buf = ByteArray(w * h + 1024)

    fun write(frame: ByteArray) {
        if (n >= count) return
        def.reset(); def.setInput(frame); def.finish()
        var len = 0
        while (!def.finished()) {
            val k = def.deflate(buf, 0, buf.size)
            out.write(buf, 0, k); len += k
        }
        offs[n] = pos; pos += len; n++
        offs[n] = pos
    }

    override fun close() {
        out.close()
        def.end()
        try {
            if (n < count) return
            DataOutputStream(dest.outputStream().buffered(1 shl 16)).use { o ->
                o.writeInt(PersonMaskFile.MAGIC_Z); o.writeInt(w); o.writeInt(h); o.writeInt(step); o.writeInt(count)
                for (v in offs) o.writeLong(v)
                blobs.inputStream().use { it.copyTo(o) }
            }
        } finally { blobs.delete() }
    }
}

/**
 * Estima o deslocamento do cenário entre quadros seguidos (casamento de blocos em duas
 * escalas, só com pixels fora da pessoa). Rápido: ~0,5 M operações por quadro.
 */
internal class SceneMotion(private val w: Int, private val h: Int) {
    private var prev: ByteArray? = null
    private val cur = ByteArray(w * h)
    private val hw = w / 2; private val hh = h / 2
    private var prevHalf: ByteArray? = null
    private val curHalf = ByteArray(hw * hh)
    private val use = BooleanArray(w * h)

    /** Devolve (dx, dy) em frações do quadro: quanto o cenário andou desde o quadro anterior. */
    fun feed(argb: IntArray, mask: ByteArray?, mw: Int, mh: Int): Pair<Float, Float>? {
        for (i in 0 until w * h) {
            val c = argb[i]
            cur[i] = (((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8).toByte()
            val x = i % w; val y = i / w
            val inPerson = mask != null && (mask[(y * mh / h) * mw + (x * mw / w)].toInt() and 255) > 90
            use[i] = !inPerson && x > 8 && y > 8 && x < w - 8 && y < h - 8
        }
        for (y in 0 until hh) for (x in 0 until hw) {
            val a = cur[(y * 2) * w + x * 2].toInt() and 255; val b = cur[(y * 2) * w + x * 2 + 1].toInt() and 255
            val c = cur[(y * 2 + 1) * w + x * 2].toInt() and 255; val d = cur[(y * 2 + 1) * w + x * 2 + 1].toInt() and 255
            curHalf[y * hw + x] = ((a + b + c + d) shr 2).toByte()
        }
        val p = prev; val ph = prevHalf
        val r = if (p == null || ph == null) null else {
            // escala reduzida: busca ±7 px (≈ ±10% do quadro)
            var best = Long.MAX_VALUE; var bx = 0; var by = 0
            for (dy in -7..7) for (dx in -7..7) {
                val s = sad(curHalf, ph, hw, hh, dx, dy, 2, true)
                if (s < best) { best = s; bx = dx; by = dy }
            }
            // refino na escala cheia
            var best2 = Long.MAX_VALUE; var fx = bx * 2; var fy = by * 2
            for (dy in by * 2 - 1..by * 2 + 1) for (dx in bx * 2 - 1..bx * 2 + 1) {
                val s = sad(cur, p, w, h, dx, dy, 3, false)
                if (s < best2) { best2 = s; fx = dx; fy = dy }
            }
            fx.toFloat() / w to fy.toFloat() / h
        }
        prev = (prev ?: ByteArray(w * h)).also { cur.copyInto(it) }
        prevHalf = (prevHalf ?: ByteArray(hw * hh)).also { curHalf.copyInto(it) }
        return r
    }

    /** Média do erro quando o quadro atual em (x) casa com o anterior em (x − d). */
    private fun sad(a: ByteArray, b: ByteArray, ww: Int, hh2: Int, dx: Int, dy: Int, step: Int, half: Boolean): Long {
        var sum = 0L; var n = 0L
        var y = 4
        while (y < hh2 - 4) {
            val sy = y - dy
            if (sy in 0 until hh2) {
                var x = 4
                while (x < ww - 4) {
                    val sx = x - dx
                    val ok = if (half) use[(y * 2).coerceAtMost(h - 1) * w + (x * 2).coerceAtMost(w - 1)] else use[y * w + x]
                    if (ok && sx in 0 until ww) {
                        sum += kotlin.math.abs((a[y * ww + x].toInt() and 255) - (b[sy * ww + sx].toInt() and 255)); n++
                    }
                    x += step
                }
            }
            y += step
        }
        return if (n < 50) Long.MAX_VALUE else sum * 1024 / n
    }

    companion object {
        /** Média móvel centrada (≈ 0,4 s) na trajetória (x, y intercalados). */
        fun smooth(t: FloatArray, n: Int, stepMs: Int = 125): FloatArray {
            // janela de ~±250 ms, qualquer que seja o passo
            val out = FloatArray(n * 2); val r = (250 / stepMs.coerceAtLeast(1)).coerceAtLeast(1)
            for (i in 0 until n) for (c in 0..1) {
                var s = 0f; var k = 0
                for (j in (i - r).coerceAtLeast(0)..(i + r).coerceAtMost(n - 1)) { s += t[j * 2 + c]; k++ }
                out[i * 2 + c] = s / k
            }
            return out
        }
    }
}

/** Máscara pronta para desenhar: bitmap + matriz (pixels da máscara → pixels do quadro). */
class BehindMask(val bitmap: Bitmap, val matrix: Matrix)

object PersonMasks {
    private const val LONG_SIDE = 256
    private const val STEP_MS = 100 // 10 por segundo

    fun fileFor(context: Context, media: MediaInfo): File {
        val key = MessageDigest.getInstance("SHA-1").digest("v5|${media.uri}|${media.sizeBytes}|${media.durationMs}".toByteArray())
            .joinToString("") { "%02x".format(it) }.take(24)
        return File(File(context.filesDir, "masks").apply { mkdirs() }, "$key.pmsk")
    }

    /**
     * Matriz que leva a máscara (espaço do vídeo exibido) ao quadro de saída de [w]x[h],
     * aplicando o mesmo enquadramento/zoom da câmera virtual quando há.
     */
    fun matrix(mw: Int, mh: Int, w: Int, h: Int, srcAspect: Float, dstAspect: Float?, plan: MotionPlan?, sourceMs: Long): Matrix {
        val inM = Matrix().apply { setValues(floatArrayOf(2f / mw, 0f, -1f, 0f, -2f / mh, 1f, 0f, 0f, 1f)) }
        if (plan != null || dstAspect != null) {
            val st = MotionState()
            plan?.at(sourceMs, st)
            val m = FloatArray(9)
            Camera.matrix(srcAspect, dstAspect, st, m)
            inM.postConcat(Matrix().apply { setValues(m) })
        }
        inM.postConcat(Matrix().apply { setValues(floatArrayOf(w / 2f, 0f, w / 2f, 0f, -h / 2f, h / 2f, 0f, 0f, 1f)) })
        return inM
    }

    /**
     * Calcula as máscaras do vídeo todo: decodifica na sequência (rápido, pelo hardware),
     * reduz cada quadro usado para ~256 px e roda a segmentação de pessoa.
     */
    suspend fun compute(context: Context, media: MediaInfo, out: File, onProgress: (Float) -> Unit) = HeavyWork.mutex.withLock {
        kotlinx.coroutines.withContext(Dispatchers.Default) { computeLocked(context, media, out, onProgress) }
    }

    private suspend fun computeLocked(context: Context, media: MediaInfo, out: File, onProgress: (Float) -> Unit) {
        val dw = media.displayWidth.coerceAtLeast(2)
        val dh = media.displayHeight.coerceAtLeast(2)
        // recorte fino (MODNet) quando o modelo está (ou fica) disponível; sem internet, o rápido do ML Kit
        var base = 0f
        val matting = runCatching {
            if (!PersonMatting.isReady(context)) { base = 0.12f; PersonMatting.ensure(context) { p -> onProgress(p * base) } }
            PersonMatting.open(context)
        }.onFailure { com.soundless.app.data.ErrorLog.record("Modelo de recorte", it) }.getOrNull()
        val mw: Int
        val mh: Int
        val iw: Int
        val ih: Int
        if (matting != null) {
            val d = PersonMatting.dims(dw, dh)
            mw = d.first; mh = d.second; iw = mw; ih = mh
        } else {
            if (dw >= dh) { mw = LONG_SIDE; mh = (LONG_SIDE * dh / dw).coerceAtLeast(16) } else { mh = LONG_SIDE; mw = (LONG_SIDE * dw / dh).coerceAtLeast(16) }
            // entrada da segmentação: ~256 px no lado maior
            iw = if (dw >= dh) 256 else (256 * dw / dh)
            ih = if (dw >= dh) (256 * dh / dw) else 256
        }
        // com o recorte fino, uma máscara por quadro (30 por segundo): nada de misturar instantes
        // diferentes (o recorte ficava atrasado em movimento rápido e misturava cenas nos cortes)
        val step = if (matting != null) 33 else STEP_MS
        // segundo modelo: "objeto principal" (U²-Net pequeno), pega o que a pessoa veste ou segura
        // (fantasia, caixa, chapéu, instrumento) e que o modelo de pessoa deixa de fora
        val subject = if (matting == null) null else runCatching {
            SubjectMatting.ensure(context)
            SubjectMatting.open(context)
        }.onFailure { com.soundless.app.data.ErrorLog.record("Modelo de objeto", it) }.getOrNull()
        val subjMask = ByteArray(mw * mh)
        var hasSubj = false
        var frameNo = 0
        val total = (media.durationMs / step).toInt() + 1
        val part = File(out.parentFile, out.name + ".part")
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.STREAM_MODE).enableRawSizeMask().build(),
        )
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        val pixels = IntArray(iw * ih)
        val small = Bitmap.createBitmap(iw, ih, Bitmap.Config.ARGB_8888)
        val maskBytes = ByteArray(mw * mh)
        var written = 0
        // movimento da câmera (cenário sem a pessoa), estimado nos mesmos quadros
        val mot = SceneMotion(iw, ih)
        val scene = FloatArray(total * 2)
        var tx = 0f; var ty = 0f
        try {
            ex.setDataSource(context, media.uri, null)
            val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()
            MaskWriter(part, mw, mh, step, total).use { o ->
                val prev = ByteArray(mw * mh)
                var hasPrev = false
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var nextMs = 0L
                var lastMask: ByteArray? = null
                while (written < total) {
                    currentCoroutineContext().ensureActive()
                    if (!inputDone) {
                        val ii = c.dequeueInputBuffer(5_000)
                        if (ii >= 0) {
                            val n = ex.readSampleData(c.getInputBuffer(ii)!!, 0)
                            if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                            else { c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val oi = c.dequeueOutputBuffer(info, 5_000)
                    if (oi >= 0) {
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val ms = info.presentationTimeUs / 1000
                        if (ms >= nextMs && info.size > 0) {
                            val img = c.getOutputImage(oi)
                            if (img != null) {
                                yuvToSmall(img, media.rotation, iw, ih, pixels)
                                img.close()
                                if (matting != null) {
                                    val ok = runCatching { matting.run(pixels, iw, ih, maskBytes) }.isSuccess
                                    if (ok && subject != null) {
                                        // o objeto muda de forma devagar: a cada 3 quadros basta
                                        if (frameNo % 3 == 0) hasSubj = runCatching { subject.run(pixels, iw, ih, subjMask) }.isSuccess
                                        if (hasSubj) SubjectMatting.unionAttached(maskBytes, subjMask, mw, mh)
                                    }
                                    frameNo++
                                    if (ok) {
                                        // tira o tremido entre quadros sem atrasar o movimento: só mistura onde mudou pouco
                                        if (hasPrev) for (j in maskBytes.indices) {
                                            val a = maskBytes[j].toInt() and 255; val b = prev[j].toInt() and 255
                                            if (kotlin.math.abs(a - b) < 28) maskBytes[j] = ((a + b + 1) shr 1).toByte()
                                        }
                                        maskBytes.copyInto(prev); hasPrev = true
                                        lastMask = maskBytes.copyOf()
                                    }
                                } else {
                                    small.setPixels(pixels, 0, iw, 0, 0, iw, ih)
                                    val seg = runCatching { Tasks.await(segmenter.process(InputImage.fromBitmap(small, 0))) }.getOrNull()
                                    if (seg != null) {
                                        resample(seg.buffer, seg.width, seg.height, mw, mh, maskBytes)
                                        lastMask = maskBytes.copyOf()
                                    }
                                }
                                mot.feed(pixels, lastMask, mw, mh)?.let { (dx, dy) -> tx += dx; ty += dy }
                            }
                            // um quadro de máscara para cada passo até este instante
                            while (nextMs <= ms && written < total) {
                                o.write(lastMask ?: ByteArray(mw * mh))
                                scene[written * 2] = tx; scene[written * 2 + 1] = ty
                                written++
                                nextMs += step
                            }
                            onProgress(base + (1f - base) * written.toFloat() / total)
                        }
                        c.releaseOutputBuffer(oi, false)
                        if (eos) break
                    }
                }
                // completa até o fim (vídeo com áudio mais longo que a imagem)
                while (written < total) { o.write(lastMask ?: ByteArray(mw * mh)); scene[written * 2] = tx; scene[written * 2 + 1] = ty; written++ }
            }
            // trajetória suavizada (tira o tremido da estimativa, mantém o movimento real)
            val sm = SceneMotion.smooth(scene, total, step)
            java.io.DataOutputStream(File(out.parentFile, out.nameWithoutExtension + ".cmot").outputStream().buffered()).use { o ->
                o.writeInt(PersonMaskFile.MOT_MAGIC); o.writeInt(total); for (v in sm) o.writeFloat(v)
            }
            part.renameTo(out)
        } finally {
            matting?.close()
            subject?.close()
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
            runCatching { segmenter.close() }
            small.recycle()
            if (part.exists()) part.delete()
        }
    }

    /** Converte o quadro YUV em RGB pequeno, já na orientação de exibição. */
    private fun yuvToSmall(img: android.media.Image, rotation: Int, iw: Int, ih: Int, out: IntArray) {
        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        val yB = yP.buffer; val uB = uP.buffer; val vB = vP.buffer
        val fw = img.width; val fh = img.height
        val rot = ((rotation % 360) + 360) % 360
        for (y in 0 until ih) for (x in 0 until iw) {
            // ponto (x, y) da imagem exibida → ponto no quadro decodificado
            val nx = (x + 0.5f) / iw
            val ny = (y + 0.5f) / ih
            val (sx, sy) = when (rot) {
                90 -> ny to (1f - nx)
                180 -> (1f - nx) to (1f - ny)
                270 -> (1f - ny) to nx
                else -> nx to ny
            }
            val px = (sx * fw).toInt().coerceIn(0, fw - 1)
            val py = (sy * fh).toInt().coerceIn(0, fh - 1)
            val yy = (yB.get(py * yP.rowStride + px * yP.pixelStride).toInt() and 0xFF) - 16
            val ci = (py / 2) * uP.rowStride + (px / 2) * uP.pixelStride
            val u = (uB.get(ci).toInt() and 0xFF) - 128
            val v = (vB.get((py / 2) * vP.rowStride + (px / 2) * vP.pixelStride).toInt() and 0xFF) - 128
            val c = 1.164f * yy
            val r = (c + 1.596f * v).toInt().coerceIn(0, 255)
            val g = (c - 0.392f * u - 0.813f * v).toInt().coerceIn(0, 255)
            val b = (c + 2.017f * u).toInt().coerceIn(0, 255)
            out[y * iw + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    /** Máscara da segmentação (floats) → bytes do tamanho da nossa máscara, com borda suave. */
    private fun resample(src: ByteBuffer, sw: Int, sh: Int, mw: Int, mh: Int, out: ByteArray) {
        val fb = src.asFloatBuffer()
        for (y in 0 until mh) for (x in 0 until mw) {
            val fx = (x + 0.5f) / mw * sw - 0.5f
            val fy = (y + 0.5f) / mh * sh - 0.5f
            val x0 = fx.toInt().coerceIn(0, sw - 1); val y0 = fy.toInt().coerceIn(0, sh - 1)
            val x1 = (x0 + 1).coerceAtMost(sw - 1); val y1 = (y0 + 1).coerceAtMost(sh - 1)
            val tx = (fx - x0).coerceIn(0f, 1f); val ty = (fy - y0).coerceIn(0f, 1f)
            val v = (fb.get(y0 * sw + x0) * (1 - tx) + fb.get(y0 * sw + x1) * tx) * (1 - ty) +
                (fb.get(y1 * sw + x0) * (1 - tx) + fb.get(y1 * sw + x1) * tx) * ty
            // limiar suave: borda limpa sem serrilhado
            val k = ((v - 0.35f) / 0.4f).coerceIn(0f, 1f)
            out[y * mw + x] = (k * k * (3 - 2 * k) * 255).toInt().toByte()
        }
    }
}

/** Estado do cálculo da máscara para o vídeo aberto. */
sealed interface MaskState {
    data object None : MaskState
    data class Running(val progress: Float) : MaskState
    data class Ready(val file: PersonMaskFile) : MaskState
    data class Failed(val message: String) : MaskState
}

/** Calcula/abre a máscara do vídeo atual (compartilhado entre prévia e exportação). */
class PersonMaskService(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<MaskState>(MaskState.None)
    val state: StateFlow<MaskState> = _state.asStateFlow()
    private var media: MediaInfo? = null
    private var job: Job? = null

    /** Troca de vídeo: abre a máscara se já existir. */
    @Synchronized
    fun attach(m: MediaInfo?) {
        if (m?.uri == media?.uri) return
        job?.cancel()
        (state.value as? MaskState.Ready)?.file?.close()
        media = m
        _state.value = if (m != null && m.hasVideo) PersonMasks.fileFor(context, m).takeIf { it.exists() }
            ?.let { f -> runCatching { MaskState.Ready(PersonMaskFile(f)) }.getOrNull() } ?: MaskState.None else MaskState.None
    }

    /** Garante a máscara (calcula em segundo plano se preciso). */
    @Synchronized
    fun ensure() {
        val m = media ?: return
        if (!m.hasVideo || state.value is MaskState.Ready || state.value is MaskState.Running) return
        val f = PersonMasks.fileFor(context, m)
        _state.value = MaskState.Running(0f)
        job = scope.launch {
            val r = runCatching {
                PersonMasks.compute(context, m, f) { p -> _state.value = MaskState.Running(p) }
                PersonMaskFile(f)
            }
            _state.value = r.fold({ MaskState.Ready(it) }, { MaskState.Failed(it.message ?: "Não consegui analisar o vídeo.") })
        }
    }

    /** Para a exportação: espera a máscara ficar pronta (calcula se preciso). */
    suspend fun await(m: MediaInfo, onProgress: (Float) -> Unit): PersonMaskFile? {
        val f = PersonMasks.fileFor(context, m)
        if (!f.exists()) runCatching { PersonMasks.compute(context, m, f, onProgress) }
        return runCatching { PersonMaskFile(f) }.getOrNull()
    }
}
