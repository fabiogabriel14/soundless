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
import com.soundless.app.core.Transition
import com.soundless.app.core.outputSize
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

    suspend fun run(req0: RenderRequest, onPhase: (Phase) -> Unit): ExportOutcome {
        // com IA de áudio, a análise e os arquivos de áudio usam o WAV processado
        val areq = req0.aiAudio?.let { req0.copy(media = req0.media.copy(uri = it, sampleRate = 48000, channels = 2)) } ?: req0
        val req = req0
        val opts = req.options
        val legacyCut = req.keep == null && opts.silenceCut.enabled
        val musicNeedsSpeech = req.music?.enabled == true && req.subtitles?.words.isNullOrEmpty()
        val needsAnalysis = opts.loudness.lufs != null || legacyCut || musicNeedsSpeech
        var analysis: Analysis? = null
        if (needsAnalysis) {
            analysis = Analyzer.analyze(context, areq.media, req.settings, req.trim, req.noiseProfile, req.bypassCleaner) { onPhase(Phase("Analisando", it)) }
        }

        // ganho de loudness (limitado a ±20 dB por segurança)
        var gainDb = 0f
        val target = opts.loudness.lufs
        if (target != null && analysis != null && analysis.integratedLufs > -69f) {
            gainDb = (target - analysis.integratedLufs).coerceIn(-20f, 20f)
        }
        val settings = if (target != null) req.settings.copy(limiter = true) else req.settings

        val dur = req.media.durationMs
        val segments: List<LongRange> = if (req.keep != null) {
            req.keep.ifEmpty { listOf(req.trim.startMs..req.trim.end(dur)) }
        } else if (opts.silenceCut.enabled && analysis != null) {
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
                val video = opts.format == ExportFormat.Mp4 && (req.media.hasVideo || req.lyric != null)
                val out = File(work, "$base.${if (video) "mp4" else "m4a"}")
                val state = LiveState(settings, live = false).apply { extraGainDb = gainDb; noiseProfile = req.noiseProfile; bypass = req.bypassCleaner }
                val burn = video && req.burnSubtitles && req.subtitles?.isEmpty == false
                val label = if (burn) Phase("Processando e queimando legendas", 0f) else render
                val lyric = req.lyric?.takeIf { video && !req.media.hasVideo }
                if (lyric != null) {
                    // vídeo com letra: áudio processado em WAV + quadros desenhados direto no codificador
                    val wav = File(work, "$base.lyric.wav")
                    try {
                        renderWav(areq, segments, settings, Monitor.Processed, gainDb, wav) { onPhase(Phase("Processando o áudio", it)) }
                        req.subtitles?.takeIf { burn && it.style.sfx != com.soundless.app.core.SubSfx.None }?.let { sd ->
                            val tr = req.trim.startMs..req.trim.end(req.media.durationMs)
                            val cut = sd.without(com.soundless.app.core.CutPlanner.gaps(tr, segments))
                            runCatching { SfxTrack.mixInto(wav, sd.style.sfx, sd.style.sfxDb, SfxTrack.cueTimes(cut, segments)) }
                        }
                        val bg = com.soundless.app.core.LyricBackground.render(context, lyric, lyric.aspect.w, lyric.aspect.h)
                        val trimRange = req.trim.startMs..req.trim.end(req.media.durationMs)
                        val subs = req.subtitles?.takeIf { burn }?.without(com.soundless.app.core.CutPlanner.gaps(trimRange, segments))
                        val renderer = subs?.let { com.soundless.app.subtitles.SubtitleRenderer(fonts) }
                        try {
                            LyricVideoEncoder.encode(wav, bg, renderer, subs, segments, lyric.aspect.w, lyric.aspect.h, out) {
                                onPhase(Phase("Gerando o vídeo com letra", it))
                            }
                        } finally {
                            bg.recycle()
                        }
                    } finally {
                        wav.delete()
                    }
                } else {
                    // texto atrás da pessoa: precisa da máscara da pessoa (calculada uma vez por vídeo)
                    val wantsMask = video && (req.edit.blur.on || burn && req.subtitles?.let { it.anyBehind || it.hook?.behind == true || it.style.wall3d } == true)
                    val mask = if (wantsMask) {
                        val f = com.soundless.app.media.PersonMasks.fileFor(context, req.media)
                        if (!f.exists()) runCatching { com.soundless.app.media.PersonMasks.compute(context, req.media, f) { onPhase(Phase("Recortando a pessoa", it)) } }
                        runCatching { com.soundless.app.media.PersonMaskFile(f) }.getOrNull()
                    } else null
                    try {
                        transform(req, segments, state, removeVideo = !video, out, burn, analysis, mask) { onPhase(label.copy(progress = it)) }
                    } finally {
                        mask?.close()
                    }
                }
                outputs += publishAndDelete(out, if (video) "video/mp4" else "audio/mp4")
            }
            ExportFormat.Wav -> {
                val out = File(work, "$base.wav")
                renderWav(areq, segments, settings, Monitor.Processed, gainDb, out) { onPhase(render.copy(progress = it)) }
                outputs += publishAndDelete(out, "audio/wav")
            }
            ExportFormat.Stems -> {
                val voice = File(work, "${base}_voz.wav")
                val amb = File(work, "${base}_ambiente.wav")
                renderWav(areq, segments, settings, Monitor.Processed, gainDb, voice) { onPhase(Phase("Stem de voz", it)) }
                renderWav(areq, segments, settings, Monitor.Removed, 0f, amb) { onPhase(Phase("Stem de ambiente", it)) }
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
        if (segments.size > 1) {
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
            noiseProfile = req.noiseProfile
            bypass = req.bypassCleaner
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
        analysis: Analysis?,
        mask: com.soundless.app.media.PersonMaskFile? = null,
        onProgress: (Float) -> Unit,
    ) = withContext(Dispatchers.Main) {
        val renderer = if (burn) SubtitleRenderer(fonts) else null
        val m = req.media
        val trimRange = req.trim.startMs..req.trim.end(m.durationMs)
        // palavras que caíram nos cortes (vícios, repetições) somem da legenda
        val subs = req.subtitles?.without(com.soundless.app.core.CutPlanner.gaps(trimRange, segments))
        val edit = req.edit
        val moves = !removeVideo && (edit.movesVideo && req.motion != null || edit.frame != com.soundless.app.core.Frame.Original)
        val (outW, outH) = m.outputSize(edit.frame)
        val withMusic = req.music?.enabled == true
        val overlayBitmap = com.soundless.app.subtitles.SharedOverlayBitmap()
        var outputStart = 0L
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
            val video = mutableListOf<Effect>()
            val orientation = com.soundless.app.media.FrameOrientation()
            // fundo desfocado primeiro (o enquadramento corta depois)
            if (!removeVideo && edit.blur.on && mask != null) {
                val blurClock = com.soundless.app.media.ClipClock(seg.first)
                video += com.soundless.app.media.BokehEffect({ edit.blur }, blurClock, { ms -> mask.at(ms) }, m.displayWidth, m.displayHeight, m.rotation)
            }
            if (moves) {
                val clock = com.soundless.app.media.ClipClock(seg.first)
                video += com.soundless.app.media.MotionEffect(req.motion, clock, m.displayWidth, m.displayHeight, m.rotation, edit.frame.aspect, orientation)
                if (edit.transition in setOf(Transition.Flash, Transition.Whip, Transition.Mix)) {
                    video += com.soundless.app.media.FlashEffect(req.motion, com.soundless.app.media.ClipClock(seg.first))
                }
            }
            if (renderer != null && subs != null) {
                video += OverlayEffect(
                    ImmutableList.of(
                        BurnOverlay(
                            renderer, subs, seg.first, outW, outH, m.rotation, if (moves) orientation else null, outputStart, overlayBitmap,
                            mask = mask, plan = if (moves) req.motion else null,
                            srcAspect = m.displayWidth.toFloat() / m.displayHeight.coerceAtLeast(1), dstAspect = edit.frame.aspect,
                        ),
                    ),
                )
            }
            outputStart += seg.last - seg.first
            val audio = if (req.aiAudio != null) CleanerProcessor.muted()
            else CleanerProcessor.chain(state) + if (withMusic) listOf(com.soundless.app.engine.DuckProcessor.stereo()) else emptyList()
            EditedMediaItem.Builder(mediaItem)
                .setRemoveVideo(removeVideo)
                .setEffects(Effects(audio, video))
                .build()
        }
        val sequences = mutableListOf(EditedMediaItemSequence(items))
        // IA de áudio: o som vem do WAV processado, recortado nos mesmos trechos
        req.aiAudio?.let { wav ->
            val aiItems = segments.map { seg ->
                val mi = MediaItem.Builder()
                    .setUri(wav)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(seg.first).setEndPositionMs(seg.last).build(),
                    )
                    .build()
                val chain = CleanerProcessor.chain(state) + if (withMusic) listOf(com.soundless.app.engine.DuckProcessor.stereo()) else emptyList()
                EditedMediaItem.Builder(mi).setRemoveVideo(true).setEffects(Effects(chain, emptyList())).build()
            }
            sequences += EditedMediaItemSequence(aiItems)
        }
        req.music?.takeIf { it.enabled }?.let { music ->
            val total = segments.sumOf { it.last - it.first }
            val speech = com.soundless.app.core.DuckEnvelope.speechTimeline(segments, analysis, req.subtitles?.words)
            val env = com.soundless.app.core.DuckEnvelope.build(music, total, speech)
            val musicItem = MediaItem.Builder()
                .setUri(android.net.Uri.parse(music.uri))
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(music.startMs).build())
                .build()
            val edited = EditedMediaItem.Builder(musicItem)
                .setRemoveVideo(true)
                .setEffects(Effects(com.soundless.app.engine.DuckProcessor.chain(env), emptyList()))
                .build()
            sequences += EditedMediaItemSequence(listOf(edited), /* isLooping= */ true)
        }
        // som de entrada de cada legenda (whoosh, pop...): trilha própria do tamanho do vídeo
        val sfxFile: File? = subs?.takeIf { renderer != null && it.style.sfx != com.soundless.app.core.SubSfx.None }?.let { sd ->
            val total = segments.sumOf { it.last - it.first }
            val f = File(Publisher.workDir(context), "sfx_${System.nanoTime()}.wav")
            runCatching {
                withContext(Dispatchers.IO) { SfxTrack.writeTrack(f, sd.style.sfx, sd.style.sfxDb, SfxTrack.cueTimes(sd, segments), total) }
                f
            }.getOrNull()
        }
        sfxFile?.let { f ->
            sequences += EditedMediaItemSequence(listOf(EditedMediaItem.Builder(MediaItem.fromUri(android.net.Uri.fromFile(f))).setRemoveVideo(true).build()))
        }
        val composition = Composition.Builder(sequences)
            // vídeo HDR (ex.: 4K HDR10+ da câmera Samsung) com legenda/efeitos: converte para SDR.
            // Sem isso o Media3 trata a legenda como imagem HDR e a exportação falha.
            .apply { if (renderer != null || moves) setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL) }
            .build()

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
                        // aparelhos lentos (e vídeos longos) não devem estourar o tempo do muxer
                        .setMaxDelayBetweenMuxerSamplesMs(androidx.media3.common.C.TIME_UNSET)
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
                    // cancelar precisa ser na thread do Transformer (senão derruba o app)
                    cont.invokeOnCancellation {
                        android.os.Handler(t.applicationLooper).post { runCatching { t.cancel() }; out.delete() }
                    }
                    t.start(composition, out.absolutePath)
                }
            } finally {
                poller.cancel()
                sfxFile?.delete()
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
