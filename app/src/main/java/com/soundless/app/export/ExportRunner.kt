package com.soundless.app.export

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.soundless.app.core.Analysis
import com.soundless.app.core.CleanSettings
import com.soundless.app.core.ExportFormat
import com.soundless.app.core.Monitor
import com.soundless.app.core.RenderRequest
import com.soundless.app.engine.CleanerProcessor
import com.soundless.app.engine.LiveState
import com.soundless.app.media.Analyzer
import com.soundless.app.media.OfflineRenderer
import com.soundless.app.media.WavWriter
import com.soundless.app.subtitles.BurnOverlay
import com.soundless.app.subtitles.FontRegistry
import com.soundless.app.subtitles.SrtWriter
import com.soundless.app.subtitles.SubtitleRenderer
import com.soundless.app.subtitles.TimeMap
import androidx.media3.common.Effect
import androidx.media3.effect.OverlayEffect
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min

/** Etapa atual de um trabalho, para a UI e a notificação. */
data class Phase(val label: String, val progress: Float)

data class ExportOutcome(val outputs: List<SavedOutput>, val summary: String)

/**
 * Executa uma exportação completa:
 * 1. análise (se houver normalização de loudness ou corte de silêncios)
 * 2. renderização (Transformer para MP4/M4A; renderizador offline para WAV/stems)
 * 3. publicação na galeria / pasta de música
 */
@UnstableApi
class ExportRunner(private val context: Context, private val fonts: FontRegistry) {

    suspend fun run(req: RenderRequest, onPhase: (Phase) -> Unit): ExportOutcome {
        val opts = req.options
        val needsAnalysis = opts.loudness.lufs != null || opts.silenceCut.enabled
        var analysis: Analysis? = null
        if (needsAnalysis) {
            analysis = Analyzer.analyze(context, req.media, req.settings, req.trim) { onPhase(Phase("Analisando", it)) }
        }

        // ganho de loudness (limitado a ±20 dB por segurança)
        var gainDb = 0f
        val target = opts.loudness.lufs
        if (target != null && analysis != null && analysis.integratedLufs > -69f) {
            gainDb = (target - analysis.integratedLufs).coerceIn(-20f, 20f)
        }
        val settings = if (target != null) req.settings.copy(limiter = true) else req.settings

        val dur = req.media.durationMs
        val segments: List<LongRange> = if (opts.silenceCut.enabled && analysis != null) {
            analysis.speechSegments(opts.silenceCut, req.trim).ifEmpty { listOf(req.trim.startMs..req.trim.end(dur)) }
        } else {
            listOf(req.trim.startMs..req.trim.end(dur))
        }

        val base = baseName(req)
        val outputs = mutableListOf<SavedOutput>()
        val work = Publisher.workDir(context)
        val render = Phase("Processando", 0f)
        when (opts.format) {
            ExportFormat.Mp4, ExportFormat.M4a -> {
                val video = opts.format == ExportFormat.Mp4 && req.media.hasVideo
                val out = File(work, "$base.${if (video) "mp4" else "m4a"}")
                val state = LiveState(settings, live = false).apply { extraGainDb = gainDb }
                val burn = video && req.burnSubtitles && req.subtitles?.isEmpty == false
                val label = if (burn) Phase("Processando e queimando legendas", 0f) else render
                transform(req, segments, state, removeVideo = !video, out, burn) { onPhase(label.copy(progress = it)) }
                outputs += publishAndDelete(out, if (video) "video/mp4" else "audio/mp4")
            }
            ExportFormat.Wav -> {
                val out = File(work, "$base.wav")
                renderWav(req, segments, settings, Monitor.Processed, gainDb, out) { onPhase(render.copy(progress = it)) }
                outputs += publishAndDelete(out, "audio/wav")
            }
            ExportFormat.Stems -> {
                val voice = File(work, "${base}_voz.wav")
                val amb = File(work, "${base}_ambiente.wav")
                renderWav(req, segments, settings, Monitor.Processed, gainDb, voice) { onPhase(Phase("Stem de voz", it)) }
                renderWav(req, segments, settings, Monitor.Removed, 0f, amb) { onPhase(Phase("Stem de ambiente", it)) }
                outputs += publishAndDelete(voice, "audio/wav")
                outputs += publishAndDelete(amb, "audio/wav")
            }
        }

        val subs = req.subtitles
        if (req.saveSrt && subs != null && !subs.isEmpty) {
            val srt = File(work, "$base.srt")
            SrtWriter.write(subs, TimeMap(segments), srt)
            outputs += try { Publisher.publishDownload(context, srt, "application/x-subrip") } finally { srt.delete() }
        }

        val parts = mutableListOf<String>()
        if (target != null && analysis != null) parts += String.format(Locale.US, "%.0f LUFS (%+.1f dB)", target, gainDb)
        if (opts.silenceCut.enabled && segments.size > 1) {
            val removed = req.trim.lengthMs(dur) - segments.sumOf { it.last - it.first }
            parts += "${segments.size - 1} cortes, −${fmtSecs(removed)}"
        }
        return ExportOutcome(outputs, parts.joinToString(" · "))
    }

    private fun publishAndDelete(file: File, mime: String): SavedOutput =
        try { Publisher.publish(context, file, mime) } finally { file.delete() }

    private suspend fun renderWav(
        req: RenderRequest,
        segments: List<LongRange>,
        settings: CleanSettings,
        monitor: Monitor,
        gainDb: Float,
        out: File,
        onProgress: (Float) -> Unit,
    ) {
        val state = LiveState(settings, live = false).apply {
            this.monitor = monitor
            extraGainDb = gainDb
        }
        val startMs = req.trim.startMs
        val fadeFrames = 240L // 5 ms nas emendas, evita estalos
        val fade = segments.size > 1
        // trechos em quadros relativos ao início do corte: [início, fim)
        val segs = segments.map { ((it.first - startMs) * 48) to ((it.last - startMs) * 48) }
        var idx = 0
        var writer: WavWriter? = null
        try {
            OfflineRenderer.render(context, req.media, req.trim, state, onProgress) { buf, frames, ch, startFrame ->
                val w = writer ?: WavWriter(out, 48_000, ch, 24).also { writer = it }
                var f = 0
                while (f < frames && idx < segs.size) {
                    val abs = startFrame + f
                    val (a, b) = segs[idx]
                    when {
                        abs >= b -> idx++
                        abs < a -> f = min(frames.toLong(), a - startFrame).toInt()
                        else -> {
                            val runEnd = min(frames.toLong(), b - startFrame).toInt()
                            if (fade) {
                                for (i in f until runEnd) {
                                    val t = startFrame + i
                                    val edge = min(t - a, b - 1 - t)
                                    if (edge < fadeFrames) {
                                        val g = edge.coerceAtLeast(0) / fadeFrames.toFloat()
                                        for (c in 0 until ch) buf[i * ch + c] *= g
                                    }
                                }
                            }
                            w.write(buf, runEnd - f, f * ch)
                            f = runEnd
                        }
                    }
                }
            }
        } finally {
            writer?.close()
        }
    }

    private suspend fun transform(
        req: RenderRequest,
        segments: List<LongRange>,
        state: LiveState,
        removeVideo: Boolean,
        out: File,
        burn: Boolean,
        onProgress: (Float) -> Unit,
    ) = withContext(Dispatchers.Main) {
        val renderer = if (burn) SubtitleRenderer(fonts) else null
        val m = req.media
        val items = segments.map { seg ->
            val full = seg.first <= 0 && seg.last >= req.media.durationMs
            val mediaItem = if (full) {
                MediaItem.fromUri(req.media.uri)
            } else {
                MediaItem.Builder()
                    .setUri(req.media.uri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(seg.first)
                            .setEndPositionMs(seg.last)
                            .build(),
                    )
                    .build()
            }
            val video: List<Effect> = if (renderer != null && req.subtitles != null) {
                listOf(OverlayEffect(ImmutableList.of(BurnOverlay(renderer, req.subtitles, seg.first, m.displayWidth, m.displayHeight, m.rotation))))
            } else emptyList()
            EditedMediaItem.Builder(mediaItem)
                .setRemoveVideo(removeVideo)
                .setEffects(Effects(CleanerProcessor.chain(state), video))
                .build()
        }
        val composition = Composition.Builder(EditedMediaItemSequence(items)).build()

        coroutineScope {
            var transformer: Transformer? = null
            val poller = launch {
                val holder = ProgressHolder()
                while (true) {
                    delay(200)
                    val t = transformer ?: continue
                    if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                }
            }
            try {
                suspendCancellableCoroutine { cont ->
                    val t = Transformer.Builder(context)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                if (cont.isActive) cont.resume(Unit)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                if (cont.isActive) cont.resumeWithException(
                                    IllegalStateException(friendlyError(exportException), exportException),
                                )
                            }
                        })
                        .build()
                    transformer = t
                    cont.invokeOnCancellation { t.cancel(); out.delete() }
                    t.start(composition, out.absolutePath)
                }
            } finally {
                poller.cancel()
            }
        }
    }

    private fun friendlyError(e: ExportException): String = when (e.errorCode) {
        ExportException.ERROR_CODE_IO_FILE_NOT_FOUND, ExportException.ERROR_CODE_IO_NO_PERMISSION ->
            "Não tenho mais acesso ao arquivo original. Abra-o de novo."
        ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            "O aparelho não consegue decodificar este formato."
        ExportException.ERROR_CODE_ENCODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED ->
            "O aparelho não conseguiu codificar o resultado. Tente exportar só o áudio."
        else -> "${e.errorCodeName}: ${e.message.orEmpty()}"
    }

    private fun baseName(req: RenderRequest): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = req.media.name.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N}_ -]"), "").trim().take(40).ifBlank { "audio" }
        return "${name}_soundless_$stamp"
    }

    companion object {
        fun fmtSecs(ms: Long): String {
            val s = ms / 1000
            return if (s >= 60) String.format(Locale.US, "%d:%02d", s / 60, s % 60) else "${s}s"
        }
    }
}
