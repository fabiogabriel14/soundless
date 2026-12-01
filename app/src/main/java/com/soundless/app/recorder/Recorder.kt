package com.soundless.app.recorder

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.google.common.collect.ImmutableList
import com.soundless.app.core.CleanSettings
import com.soundless.app.engine.CleanerProcessor
import com.soundless.app.engine.LiveState
import com.soundless.app.media.WavWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

data class RecorderUi(
    val recording: Boolean = false,
    val paused: Boolean = false,
    val elapsedMs: Long = 0,
    val levelDb: Float = -90f,
    val monitoring: Boolean = false,
    /** Picos recentes (0..1) para a onda ao vivo. */
    val peaks: FloatArray = FloatArray(0),
) {
    override fun equals(other: Any?) = this === other
    override fun hashCode() = System.identityHashCode(this)
}

/**
 * Gravador de voz. Grava SEMPRE o sinal bruto em WAV (não destrutivo: a limpeza é
 * aplicada depois, no editor, onde dá para ajustar). Opcionalmente toca no fone o
 * sinal já limpo, ao vivo, com os ajustes atuais.
 */
@UnstableApi
class Recorder(private val context: Context) {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val _ui = MutableStateFlow(RecorderUi())
    val ui: StateFlow<RecorderUi> = _ui.asStateFlow()
    private var job: Job? = null
    @Volatile private var paused = false
    @Volatile private var monitor = false
    val live = LiveState(CleanSettings(), live = true)

    var file: File? = null
        private set

    fun setMonitoring(on: Boolean) {
        monitor = on
        _ui.value = _ui.value.copy(monitoring = on)
    }

    fun setPaused(on: Boolean) {
        paused = on
        _ui.value = _ui.value.copy(paused = on)
    }

    @SuppressLint("MissingPermission")
    fun start(settings: CleanSettings) {
        if (job?.isActive == true) return
        live.settings = settings
        val sr = 48_000
        val dir = File(context.filesDir, "recordings").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val out = File(dir, "Gravação_$stamp.wav")
        file = out
        paused = false
        job = scope.launch {
            val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val source = if ((context.getSystemService(AudioManager::class.java)
                    .getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)) == "true"
            ) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC
            val rec = AudioRecord(source, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, 4800 * 2))
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            val pipeline = AudioProcessingPipeline(ImmutableList.copyOf<AudioProcessor>(CleanerProcessor.chain(live)))
            pipeline.configure(AudioProcessor.AudioFormat(sr, 1, C.ENCODING_PCM_16BIT))
            pipeline.flush()
            // 16 bits, como o microfone entrega e como o áudio de um vídeo: o arquivo segue
            // exatamente o mesmo caminho de limpeza do vídeo ao abrir no editor
            val writer = WavWriter(out, sr, 1, 16)
            val shorts = ShortArray(960) // 20 ms
            val floats = FloatArray(960)
            val bb = ByteBuffer.allocateDirect(960 * 2).order(ByteOrder.nativeOrder())
            val peaks = ArrayDeque<Float>()
            var frames = 0L
            try {
                rec.startRecording()
                track.play()
                _ui.value = RecorderUi(recording = true, monitoring = monitor)
                while (isActive) {
                    val n = rec.read(shorts, 0, shorts.size)
                    if (n <= 0) continue
                    if (paused) { _ui.value = _ui.value.copy(levelDb = -90f); continue }
                    var pk = 0f
                    for (i in 0 until n) { floats[i] = shorts[i] / 32768f; pk = max(pk, abs(floats[i])) }
                    writer.write(floats, n)
                    frames += n
                    peaks.addLast(pk)
                    if (peaks.size > 400) peaks.removeFirst()
                    if (monitor) {
                        bb.clear()
                        for (i in 0 until n) bb.putShort(shorts[i])
                        bb.flip()
                        var guard = 0
                        while (bb.hasRemaining() && guard++ < 50) {
                            pipeline.queueInput(bb)
                            val o = pipeline.output
                            if (o.hasRemaining()) {
                                val arr = ByteArray(o.remaining()); o.get(arr)
                                track.write(arr, 0, arr.size, AudioTrack.WRITE_NON_BLOCKING)
                            }
                        }
                    }
                    _ui.value = _ui.value.copy(
                        elapsedMs = frames * 1000 / sr,
                        levelDb = 20 * log10(max(pk, 1e-5f)),
                        peaks = peaks.toFloatArray(),
                    )
                }
            } finally {
                runCatching { rec.stop() }; rec.release()
                runCatching { track.stop() }; track.release()
                pipeline.reset()
                writer.close()
                _ui.value = RecorderUi()
            }
        }
    }

    /** Para e devolve o arquivo gravado. */
    suspend fun stop(): File? {
        job?.let { it.cancel(); it.join() }
        job = null
        return file?.takeIf { it.exists() && it.length() > 44 }
    }

    fun discard() {
        job?.cancel()
        file?.delete()
        file = null
    }
}
