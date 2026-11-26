package com.soundless.app.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.net.Uri
import com.soundless.app.core.MediaInfo
import com.soundless.app.media.AudioDecoder
import com.soundless.app.media.HeavyWork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.tanh

/** Ajustes da IA de áudio de um projeto. */
data class AiSettings(
    /** Voz de estúdio (rede neural de realce de voz). */
    val studio: Boolean = false,
    /** Quanto do ruído pode sair, em dB (40 = máximo). */
    val strengthDb: Float = 40f,
    /** Separar voz e música/fundo. */
    val separate: Boolean = false,
    /** Volume da voz na mistura final (0..1.5). */
    val voice: Float = 1f,
    /** Volume da música/fundo na mistura final (0..1.5). */
    val music: Float = 0f,
) {
    val active get() = studio || separate

    /** Com fundo na mistura, a limpeza de ruído normal fica desligada (senão apagaria a música). */
    val bypassCleaner get() = separate && music > 0.01f

    fun toJson(): JSONObject = JSONObject()
        .put("studio", studio).put("strengthDb", strengthDb.toDouble())
        .put("separate", separate).put("voice", voice.toDouble()).put("music", music.toDouble())

    companion object {
        fun fromJson(o: JSONObject) = AiSettings(
            o.optBoolean("studio"), o.optDouble("strengthDb", 40.0).toFloat(),
            o.optBoolean("separate"), o.optDouble("voice", 1.0).toFloat(), o.optDouble("music", 0.0).toFloat(),
        )
    }
}

/** Ajustes de IA salvos por arquivo. */
class AiStore(context: Context) {
    private val prefs = context.getSharedPreferences("ai_audio", Context.MODE_PRIVATE)
    fun get(uri: Uri): AiSettings = prefs.getString(uri.toString(), null)
        ?.let { runCatching { AiSettings.fromJson(JSONObject(it)) }.getOrNull() } ?: AiSettings()

    fun put(uri: Uri, s: AiSettings) {
        prefs.edit().putString(uri.toString(), s.toJson().toString()).apply()
    }
}

/** Modelos baixados sob demanda. */
enum class AiModel(val file: String, val url: String, val sizeMb: Int, val label: String) {
    Studio(
        "dpdfnet2_48khz_hr.onnx",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/dpdfnet2_48khz_hr.onnx",
        10, "voz de estúdio",
    ),
    // versão mais leve do UVR: ~2,5× mais rápida e 1/4 da memória do Voc_FT, qualidade parecida
    Separator(
        "UVR_MDXNET_3_9662.onnx",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/source-separation-models/UVR_MDXNET_3_9662.onnx",
        28, "separação de voz",
    ),
}

// ---------------------------------------------------------------- arquivos PCM 16 bits

/** Grava PCM 16 bits (little-endian) intercalado. */
private class PcmWriter(file: File, private val channels: Int, append: Boolean = false) : AutoCloseable {
    private val out = BufferedOutputStream(FileOutputStream(file, append), 1 shl 16)
    private val bb = ByteBuffer.allocate(8192 * 2).order(ByteOrder.LITTLE_ENDIAN)
    var frames = 0L; private set

    fun write(buf: FloatArray, frames: Int, gain: Float = 1f) {
        val n = frames * channels
        var i = 0
        while (i < n) {
            bb.clear()
            val m = minOf(n - i, bb.capacity() / 2)
            for (k in 0 until m) bb.putShort(toShort(buf[i + k] * gain))
            out.write(bb.array(), 0, m * 2)
            i += m
        }
        this.frames += frames
    }

    override fun close() = out.close()
}

private fun toShort(v: Float): Short = (v.coerceIn(-1f, 1f) * 32767f).toInt().toShort()

/** Leitura mapeada em memória de um PCM 16 bits. */
private class PcmFile(file: File, override val channels: Int) : PcmSource, AutoCloseable {
    private val raf = RandomAccessFile(file, "r")
    private val sb: ShortBuffer = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length())
        .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    override val frames: Long = (sb.limit() / channels).toLong()
    override fun get(frame: Long, ch: Int): Float = sb.get((frame * channels + ch).toInt()) * (1f / 32768f)
    override fun close() = raf.close()
}

// ---------------------------------------------------------------- modelos ONNX

/**
 * Deixa um núcleo livre para a prévia continuar tocando enquanto a IA trabalha, e
 * desliga o "arena" de memória (o pico de RAM cai pela metade).
 */
private fun sessionOptions(xnnpack: Boolean = false): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
    val n = (com.soundless.app.subtitles.Cpu.fastCores() - 1).coerceIn(1, 4)
    // XNNPACK: núcleo otimizado para convoluções em ARM (a separação é quase só convolução);
    // se o aparelho não suportar, fica no CPU padrão
    val xnn = xnnpack && runCatching { addXnnpack(mapOf("intra_op_num_threads" to n.toString())) }.isSuccess
    setIntraOpNumThreads(if (xnn) 1 else n)
    setInterOpNumThreads(1)
    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    setCPUArenaAllocator(false)
    setMemoryPatternOptimization(false)
}

/**
 * Roda [block] com prioridade baixa: as threads do ONNX criadas aqui herdam a
 * prioridade, então o áudio/vídeo da prévia sempre ganha a CPU.
 */
private inline fun <T> background(block: () -> T): T {
    val tid = android.os.Process.myTid()
    val old = runCatching { android.os.Process.getThreadPriority(tid) }.getOrDefault(0)
    runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
    try {
        return block()
    } finally {
        runCatching { android.os.Process.setThreadPriority(old) }
    }
}

private fun directFloats(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

/** DPDFNet com estado: um quadro de STFT por chamada. */
private class DpdfModel(path: String) : FrameModel, AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = env.createSession(path, sessionOptions())
    private val meta = session.metadata.customMetadata
    val sampleRate = meta["sample_rate"]!!.toInt()
    val nFft = meta["n_fft"]!!.toInt()
    val hop = meta["hop_length"]!!.toInt()
    val winLen = meta["window_length"]!!.toInt()
    private val bins = meta["freq_bins"]!!.toInt()
    private val stateSize = meta["state_size"]!!.toInt()
    private val names = session.inputNames.toList()
    private val specBuf = directFloats(bins * 2)
    private val stateBuf = directFloats(stateSize)
    private val specT = OnnxTensor.createTensor(env, specBuf, longArrayOf(1, 1, bins.toLong(), 2))
    private val stateT = OnnxTensor.createTensor(env, stateBuf, longArrayOf(stateSize.toLong()))

    init {
        val erb = meta["erb_norm_init"]!!.split(',').map { it.trim().toFloat() }
        val spec = meta["spec_norm_init"]!!.split(',').map { it.trim().toFloat() }
        for (i in 0 until stateSize) stateBuf.put(i, 0f)
        erb.forEachIndexed { i, v -> stateBuf.put(i, v) }
        spec.forEachIndexed { i, v -> stateBuf.put(erb.size + i, v) }
    }

    override fun run(spec: FloatArray, out: FloatArray) {
        specBuf.rewind(); specBuf.put(spec); specBuf.rewind()
        session.run(mapOf(names[0] to specT, names[1] to stateT)).use { r ->
            val o = (r.get(0) as OnnxTensor).floatBuffer
            o.get(out, 0, minOf(out.size, o.remaining()))
            val ns = (r.get(1) as OnnxTensor).floatBuffer
            stateBuf.rewind(); stateBuf.put(ns); stateBuf.rewind()
        }
    }

    override fun close() {
        specT.close(); stateT.close(); session.close()
    }
}

/** UVR MDX-Net: espectro de 2 canais → espectro da voz. */
private class UvrModel(path: String) : SpecModel, AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = runCatching { env.createSession(path, sessionOptions(xnnpack = true)) }
        .getOrElse { env.createSession(path, sessionOptions()) }
    private val meta = session.metadata.customMetadata
    val sampleRate = meta["sample_rate"]?.toInt() ?: 44100
    val nFft = meta["n_fft"]!!.toInt()
    val hop = meta["hop_length"]?.toInt() ?: 1024
    val dimF = meta["dim_f"]!!.toInt()
    val dimT = meta["dim_t"]!!.toInt()
    private val name = session.inputNames.first()
    private val buf = directFloats(4 * dimF * dimT)
    private val tensor = OnnxTensor.createTensor(env, buf, longArrayOf(1, 4, dimF.toLong(), dimT.toLong()))

    override fun run(input: FloatArray, output: FloatArray) {
        buf.rewind(); buf.put(input); buf.rewind()
        session.run(mapOf(name to tensor)).use { r ->
            val o = (r.get(0) as OnnxTensor).floatBuffer
            o.get(output, 0, minOf(output.size, o.remaining()))
        }
    }

    override fun close() {
        tensor.close(); session.close()
    }
}

// ---------------------------------------------------------------- motor

/**
 * Pipeline: decodifica → 48 kHz → (separação de voz) → (voz de estúdio) → mistura → WAV.
 * Cada etapa fica em cache por arquivo; mexer só nos volumes refaz apenas a mistura.
 */
class AiAudioEngine(private val context: Context) {
    private val modelDir = File(context.filesDir, "models").apply { mkdirs() }
    private val root = File(context.cacheDir, "ai").apply { mkdirs() }

    fun modelFile(m: AiModel) = File(modelDir, m.file)
    fun isReady(m: AiModel) = modelFile(m).let { it.exists() && it.length() > m.sizeMb * 900_000L }
    fun needed(s: AiSettings): List<AiModel> = buildList {
        if (s.separate) add(AiModel.Separator)
        if (s.studio) add(AiModel.Studio)
    }

    private fun keyOf(m: MediaInfo): String {
        val raw = "v2|${m.uri}|${m.sizeBytes}|${m.durationMs}"
        val md = java.security.MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
        return md.take(8).joinToString("") { "%02x".format(it) }
    }

    /** true se faltar alguma etapa pesada (decodificar, separar ou realçar). */
    fun needsHeavy(m: MediaInfo, s: AiSettings): Boolean {
        val dir = File(root, keyOf(m))
        if (!File(dir, "src48.pcm").exists()) return true
        if (s.separate && !File(dir, "voc48.pcm").exists()) return true
        if (s.studio && !File(dir, if (s.separate) "studio_voc.pcm" else "studio_src.pcm").exists()) return true
        return false
    }

    /** Arquivo final pronto para estes ajustes, se já existir (abre na hora, sem processar). */
    fun cached(m: MediaInfo, s: AiSettings): File? {
        if (!s.active) return null
        return File(File(root, keyOf(m)), mixName(s)).takeIf { it.exists() && it.length() > 44 }
    }

    private fun mixName(s: AiSettings): String {
        fun q(v: Float) = (v * 100).toInt()
        return "mix_${if (s.studio) 1 else 0}_${q(s.strengthDb)}_${if (s.separate) 1 else 0}_${q(s.voice)}_${q(s.music)}.wav"
    }

    /** Gera (ou reaproveita) o áudio processado. [onPhase] recebe rótulo e progresso 0..1. */
    suspend fun render(m: MediaInfo, s: AiSettings, onPhase: (String, Float) -> Unit): File = withContext(Dispatchers.Default) {
        require(s.active)
        cached(m, s)?.let { return@withContext it }
        HeavyWork.mutex.withLock {
            val dir = File(root, keyOf(m)).apply { mkdirs() }
            cleanupOthers(dir)
            val job = currentCoroutineContext()
            val cancelled = { !job.isActive }

            // 1. áudio original em 48 kHz estéreo
            val src48 = File(dir, "src48.pcm")
            if (!src48.exists()) {
                val native = File(dir, "native.pcm")
                var rate = 48000
                onPhase("Lendo o áudio", 0f)
                PcmWriter(native, 2).use { w ->
                    var buf = FloatArray(0)
                    AudioDecoder.decode(context, m.uri, onFormat = { f -> rate = f.sampleRate }) { bb, f ->
                        val frames = bb.remaining() / f.bytesPerFrame
                        if (buf.size < frames * 2) buf = FloatArray(frames * 2)
                        for (i in 0 until frames) {
                            for (c in 0 until 2) {
                                val sc = if (f.channels > 1) c else 0
                                val idx = (i * f.channels + sc)
                                buf[i * 2 + c] = if (f.float) bb.getFloat(idx * 4) else bb.getShort(idx * 2) / 32768f
                            }
                        }
                        w.write(buf, frames)
                    }
                }
                job.ensureActive()
                // confere se o áudio foi lido inteiro (evita gerar um arquivo vazio)
                val got = native.length() / 4.0 / rate * 1000
                if (m.durationMs > 2000 && got < m.durationMs * 0.5) {
                    native.delete()
                    error("Não consegui ler o áudio deste arquivo (${(got / 1000).toInt()} s de ${m.durationMs / 1000} s).")
                }
                if (rate == 48000) native.renameTo(src48) else {
                    background { resample(native, 2, rate, 48000, src48, "Preparando o áudio", onPhase, cancelled) }
                    native.delete()
                }
            }
            job.ensureActive()

            // 2. separação de voz
            val voc48 = File(dir, "voc48.pcm")
            if (s.separate && !voc48.exists()) background {
                // modelo antigo (mais pesado) de versões anteriores: libera espaço
                File(modelDir, "UVR-MDX-NET-Voc_FT.onnx").delete()
                val sep = UvrModel(modelFile(AiModel.Separator).absolutePath)
                try {
                    val in44 = File(dir, "in44.tmp")
                    val voc44 = File(dir, "voc44.tmp")
                    resample(src48, 2, 48000, sep.sampleRate, in44, "Preparando a separação", onPhase, cancelled)
                    job.ensureActive()
                    PcmFile(in44, 2).use { src ->
                        PcmWriter(voc44, 2).use { w ->
                            SeparatorCore(sep.nFft, sep.hop, sep.dimF, sep.dimT, sep.sampleRate, sep)
                                .process(src, { b, n -> w.write(b, n) }, { onPhase("Separando voz e música", it) }, cancelled)
                        }
                    }
                    job.ensureActive()
                    resample(voc44, 2, sep.sampleRate, 48000, voc48, "Finalizando a separação", onPhase, cancelled)
                    in44.delete(); voc44.delete()
                } finally {
                    sep.close()
                }
            }
            job.ensureActive()

            // 3. voz de estúdio (sobre a voz separada, se houver)
            val studio = File(dir, if (s.separate) "studio_voc.pcm" else "studio_src.pcm")
            if (s.studio && !studio.exists()) background {
                val model = DpdfModel(modelFile(AiModel.Studio).absolutePath)
                val tmp = File(dir, "studio.tmp")
                try {
                    PcmFile(if (s.separate) voc48 else src48, 2).use { src ->
                        PcmWriter(tmp, 1).use { w ->
                            StudioVoiceCore(model.nFft, model.hop, model.winLen, model)
                                .process(MonoOf(src), { b, n -> w.write(b, n) }, { onPhase("Voz de estúdio", it) }, cancelled)
                        }
                    }
                    job.ensureActive()
                    tmp.renameTo(studio)
                } finally {
                    model.close()
                    tmp.delete()
                }
            }
            job.ensureActive()

            // 4. mistura final
            onPhase("Mixando", 0f)
            val out = File(dir, mixName(s))
            val tmp = File(dir, "mix.tmp")
            background { mix(src48, voc48.takeIf { s.separate }, studio.takeIf { s.studio }, s, tmp, onPhase, cancelled) }
            job.ensureActive()
            // guarda as 3 misturas mais recentes (uma exportação na fila pode estar usando outra)
            dir.listFiles()?.filter { it.name.startsWith("mix_") }?.sortedByDescending { it.lastModified() }?.drop(2)?.forEach { it.delete() }
            tmp.renameTo(out)
            onPhase("Pronto", 1f)
            out
        }
    }

    private fun resample(src: File, ch: Int, from: Int, to: Int, dst: File, label: String, onPhase: (String, Float) -> Unit, cancelled: () -> Boolean) {
        PcmFile(src, ch).use { s ->
            PcmWriter(dst, ch).use { w ->
                if (from == to) {
                    val b = FloatArray(8192 * ch)
                    var f = 0L
                    while (f < s.frames) {
                        val n = minOf(8192L, s.frames - f).toInt()
                        for (i in 0 until n) for (c in 0 until ch) b[i * ch + c] = s.get(f + i, c)
                        w.write(b, n); f += n
                    }
                } else {
                    SincResampler(from, to, ch).process(s, { b, n -> w.write(b, n) }, { onPhase(label, it) }, cancelled)
                }
            }
        }
    }

    private fun mix(src48: File, voc48: File?, studio: File?, s: AiSettings, out: File, onPhase: (String, Float) -> Unit, cancelled: () -> Boolean) {
        val alpha = if (s.strengthDb >= 39.5f) 0f else 10f.pow(-s.strengthDb / 20f)
        val src = PcmFile(src48, 2)
        val voc = voc48?.let { PcmFile(it, 2) }
        val st = studio?.let { PcmFile(it, 1) }
        try {
            val frames = src.frames
            val vGain = if (s.separate) s.voice else 1f
            val mGain = if (s.separate) s.music else 0f
            WavOut(out, 48000, 2).use { w ->
                val block = 8192
                val buf = FloatArray(block * 2)
                var f = 0L
                while (f < frames) {
                    if (cancelled()) return
                    val n = minOf(block.toLong(), frames - f).toInt()
                    for (i in 0 until n) {
                        val t = f + i
                        val stv = if (st != null && t < st.frames) st.get(t, 0) else 0f
                        for (c in 0 until 2) {
                            val x = src.get(t, c)
                            val v = if (voc != null && t < voc.frames) voc.get(t, c) else if (voc != null) 0f else x
                            val bg = if (voc != null) x - v else 0f
                            val voice = if (st != null) alpha * v + (1f - alpha) * stv else v
                            buf[i * 2 + c] = softClip(vGain * voice + mGain * bg)
                        }
                    }
                    w.write(buf, n)
                    f += n
                    if ((f / block) % 16 == 0L) onPhase("Mixando", f.toFloat() / frames)
                }
            }
        } finally {
            src.close(); voc?.close(); st?.close()
        }
    }

    /** Mantém no cache só o arquivo atual e o anterior (cada vídeo ocupa ~100 MB a cada 10 min). */
    private fun cleanupOthers(keep: File) {
        val dirs = root.listFiles()?.filter { it.isDirectory && it != keep }?.sortedByDescending { it.lastModified() } ?: return
        dirs.drop(1).forEach { it.deleteRecursively() }
        keep.setLastModified(System.currentTimeMillis())
    }

    // ------------------------------------------------------------ download

    suspend fun download(m: AiModel, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val dest = modelFile(m)
        val part = File(modelDir, m.file + ".part")
        var url = URL(m.url)
        var conn: HttpURLConnection
        var redirects = 0
        while (true) {
            conn = url.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            if (part.exists()) conn.setRequestProperty("Range", "bytes=${part.length()}-")
            val code = conn.responseCode
            if (code in 300..399 && redirects++ < 8) {
                url = URL(url, conn.getHeaderField("Location"))
                conn.disconnect()
                continue
            }
            break
        }
        try {
            val code = conn.responseCode
            if (code !in listOf(200, 206)) error("Falha ao baixar o modelo de ${m.label} (HTTP $code). Verifique a internet.")
            val append = code == 206
            if (!append) part.delete()
            val already = if (append) part.length() else 0L
            val total = already + conn.contentLengthLong.coerceAtLeast(0)
            conn.inputStream.use { input ->
                FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var done = already
                    var last = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - last > 256 * 1024) { last = done; if (total > 0) onProgress(done.toFloat() / total) }
                    }
                }
            }
            if (!part.renameTo(dest)) error("Não consegui salvar o modelo.")
            onProgress(1f)
        } finally {
            conn.disconnect()
        }
    }
}

private fun softClip(x: Float): Float {
    val a = abs(x)
    if (a <= 0.9f) return x
    val y = 0.9f + 0.1f * tanh((a - 0.9f) / 0.1f)
    return if (x < 0) -y else y
}

/** WAV PCM 16 bits; o cabeçalho é completado no fechamento. */
private class WavOut(private val file: File, private val rate: Int, private val channels: Int) : AutoCloseable {
    private val w: PcmWriter
    init {
        FileOutputStream(file).use { it.write(ByteArray(44)) }
        w = PcmWriterAppend(file, channels)
    }

    fun write(buf: FloatArray, frames: Int) = w.write(buf, frames)

    override fun close() {
        w.close()
        val dataBytes = w.frames * channels * 2
        RandomAccessFile(file, "rw").use { raf ->
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt((36 + dataBytes).toInt()).put("WAVE".toByteArray())
            h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort())
            h.putInt(rate).putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
            h.put("data".toByteArray()).putInt(dataBytes.toInt())
            raf.seek(0); raf.write(h.array())
        }
    }
}

@Suppress("FunctionName")
private fun PcmWriterAppend(file: File, channels: Int): PcmWriter = PcmWriter(file, channels, append = true)
