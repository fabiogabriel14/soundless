package com.soundless.app.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.soundless.app.core.Montage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Junta os clipes de uma [Montage] num arquivo só, na ordem, no tamanho do primeiro clipe
 * (os outros se encaixam com barras, sem esticar) e com o som em 48 kHz estéreo. É um
 * arquivo de trabalho com qualidade alta: a exportação final ainda passa por ele.
 */
@UnstableApi
object MontageRenderer {

    suspend fun render(context: Context, montage: Montage, out: File, onProgress: (Float) -> Unit) {
        val clips = montage.clips.filterNot { it.removed }
        require(clips.isNotEmpty()) { "Nenhum clipe para juntar." }
        val infos = withContext(Dispatchers.IO) { clips.map { c -> runCatching { MediaProbe.probe(context, Uri.parse(c.uri)) }.getOrNull() } }
        val first = infos.firstOrNull { it?.hasVideo == true } ?: error("Os clipes precisam ter vídeo.")
        val (w, h) = targetSize(first.displayWidth, first.displayHeight)

        val items = clips.map { c ->
            val full = c.srcStart <= 0 && c.srcEnd >= c.sourceMs - 5
            val mi = MediaItem.Builder().setUri(Uri.parse(c.uri)).apply {
                if (!full) setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.srcStart).setEndPositionMs(c.srcEnd).build(),
                )
            }.build()
            EditedMediaItem.Builder(mi)
                .setEffects(Effects(audioNormalizer(), listOf(Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT))))
                .build()
        }
        val composition = Composition.Builder(listOf(EditedMediaItemSequence(items)))
            // clipe sem som (tela gravada sem áudio): silêncio no lugar
            .experimentalSetForceAudioTrack(true)
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()

        // qualidade alta: este arquivo ainda vai ser codificado de novo na exportação
        val bitrate = (w.toLong() * h * 7).coerceIn(6_000_000L, 24_000_000L).toInt()
        val encoders = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
            .build()

        withContext(Dispatchers.Main) {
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
                            .setVideoMimeType(MimeTypes.VIDEO_H264)
                            .setAudioMimeType(MimeTypes.AUDIO_AAC)
                            .setEncoderFactory(encoders)
                            .setMaxDelayBetweenMuxerSamplesMs(androidx.media3.common.C.TIME_UNSET)
                            .addListener(object : Transformer.Listener {
                                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                    if (cont.isActive) cont.resume(Unit)
                                }

                                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                    if (cont.isActive) cont.resumeWithException(IllegalStateException(friendly(exportException), exportException))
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
    }

    /** Tamanho do arquivo montado: o do primeiro clipe, até 1920 no lado maior, sempre par. */
    fun targetSize(dw: Int, dh: Int): Pair<Int, Int> {
        val w0 = dw.coerceAtLeast(2); val h0 = dh.coerceAtLeast(2)
        val k = minOf(1f, 1920f / maxOf(w0, h0))
        fun even(v: Float) = (v.toInt() / 2 * 2).coerceAtLeast(2)
        return even(w0 * k) to even(h0 * k)
    }

    /** Todo clipe entra em 48 kHz estéreo (celulares diferentes gravam em formatos diferentes). */
    private fun audioNormalizer(): List<AudioProcessor> {
        val mix = ChannelMixingAudioProcessor().apply {
            putChannelMixingMatrix(ChannelMixingMatrix.create(1, 2))
            putChannelMixingMatrix(ChannelMixingMatrix.create(2, 2))
        }
        val rate = SonicAudioProcessor().apply { setOutputSampleRateHz(48_000) }
        return listOf(mix, rate)
    }

    private fun friendly(e: ExportException): String = when (e.errorCode) {
        ExportException.ERROR_CODE_IO_FILE_NOT_FOUND, ExportException.ERROR_CODE_IO_NO_PERMISSION ->
            "Não tenho mais acesso a um dos clipes. Adicione-o de novo."
        ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            "O aparelho não consegue ler o formato de um dos clipes."
        else -> "Não consegui juntar os clipes (${e.errorCodeName})."
    }
}
