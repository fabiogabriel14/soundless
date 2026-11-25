package com.soundless.app.media

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.google.common.collect.ImmutableList
import com.soundless.app.core.Analysis
import com.soundless.app.core.CleanSettings
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.TrimRange
import com.soundless.app.engine.CleanerProcessor
import com.soundless.app.engine.LiveState
import com.soundless.app.engine.LoudnessMeter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

/**
 * Renderiza o áudio processado sem tocar nem codificar: decodifica, passa pela
 * MESMA cadeia da prévia e entrega float intercalado (48 kHz) a [sink].
 * Base da análise, do WAV e dos stems.
 */
@UnstableApi
object OfflineRenderer {

    fun interface Sink {
        /** [buf] tem [frames] quadros intercalados de [channels] canais. [startFrame] é relativo ao início do trecho. */
        fun write(buf: FloatArray, frames: Int, channels: Int, startFrame: Long)
    }

    suspend fun render(
        context: Context,
        media: MediaInfo,
        trim: TrimRange,
        state: LiveState,
        onProgress: (Float) -> Unit,
        sink: Sink,
    ): Int = withContext(Dispatchers.Default) {
        val pipeline = AudioProcessingPipeline(ImmutableList.copyOf<AudioProcessor>(CleanerProcessor.chain(state)))
        var outChannels = 1
        var written = 0L
        var floats = FloatArray(0)
        val totalUs = trim.lengthMs(media.durationMs).coerceAtLeast(1) * 1000
        var lastP = -1f

        fun drain() {
            while (true) {
                val o = pipeline.output
                if (!o.hasRemaining()) break
                val frames = o.remaining() / (2 * outChannels)
                val n = frames * outChannels
                if (floats.size < n) floats = FloatArray(n)
                val sb = o.order(ByteOrder.nativeOrder())
                for (i in 0 until n) floats[i] = sb.getShort() / 32768f
                sink.write(floats, frames, outChannels, written)
                written += frames
                val p = (written * 1_000_000f / 48_000f / totalUs).coerceIn(0f, 1f)
                if (p - lastP > 0.01f) { lastP = p; onProgress(p) }
            }
        }

        try {
            AudioDecoder.decode(
                context, media.uri, trim.startMs * 1000, trim.end(media.durationMs) * 1000,
                onFormat = { f ->
                    val enc = if (f.float) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT
                    val out = pipeline.configure(AudioProcessor.AudioFormat(f.sampleRate, f.channels, enc))
                    outChannels = out.channelCount
                    pipeline.flush()
                },
                onPcm = { buf, _ ->
                    while (buf.hasRemaining()) {
                        pipeline.queueInput(buf)
                        drain()
                    }
                },
            )
            pipeline.queueEndOfStream()
            var guard = 0
            while (!pipeline.isEnded && guard++ < 10_000) drain()
            drain()
            onProgress(1f)
            outChannels
        } finally {
            pipeline.reset()
        }
    }
}

/** Analisa o resultado processado: loudness integrada, true peak e nível a cada 10 ms. */
@UnstableApi
object Analyzer {
    suspend fun analyze(
        context: Context,
        media: MediaInfo,
        settings: CleanSettings,
        trim: TrimRange,
        noiseProfile: FloatArray? = null,
        bypass: Boolean = false,
        onProgress: (Float) -> Unit,
    ): Analysis {
        val state = LiveState(settings, live = false).apply { this.noiseProfile = noiseProfile; this.bypass = bypass }
        var meter: LoudnessMeter? = null
        val frameDb = FloatArrayBuilder()
        var acc = 0.0
        var n = 0
        OfflineRenderer.render(context, media, trim, state, onProgress) { buf, frames, ch, _ ->
            val m = meter ?: LoudnessMeter(ch, measureTruePeak = true).also { meter = it }
            m.process(buf, frames)
            for (f in 0 until frames) {
                var e = 0f
                for (c in 0 until ch) e = max(e, abs(buf[f * ch + c]))
                acc += (e * e).toDouble()
                if (++n == 480) {
                    frameDb.add((10 * log10(acc / n + 1e-12)).toFloat())
                    acc = 0.0; n = 0
                }
            }
        }
        val m = meter
        return Analysis(
            integratedLufs = m?.integratedLufs() ?: -70f,
            truePeakDb = 20f * log10(max(m?.truePeakLin ?: 0f, 1e-6f)),
            frameDb = frameDb.toArray(),
            offsetMs = trim.startMs,
            durationMs = media.durationMs,
        )
    }
}

/**
 * Só um decodificador pesado por vez além do player (análise, rosto, transcrição).
 * Vários decodificadores de vídeo ao mesmo tempo fazem o aparelho tomar o
 * decodificador do player, e a prévia trava.
 */
object HeavyWork {
    val mutex = kotlinx.coroutines.sync.Mutex()
}

/** Lista crescente de floats sem boxing. */
class FloatArrayBuilder {
    private var a = FloatArray(4096)
    var size = 0; private set
    fun add(v: Float) {
        if (size == a.size) a = a.copyOf(a.size * 2)
        a[size++] = v
    }
    fun toArray(): FloatArray = a.copyOf(size)
}
