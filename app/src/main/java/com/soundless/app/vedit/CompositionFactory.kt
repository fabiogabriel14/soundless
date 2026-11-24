package com.soundless.app.vedit

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.GaussianBlurWithFrameOverlaid
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SingleColorLut
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.google.common.collect.ImmutableList

/**
 * Monta a composição do Media3 a partir do projeto. A MESMA composição alimenta a
 * prévia (CompositionPlayer) e a exportação (Transformer): o que se vê é o que sai.
 */
@UnstableApi
class CompositionFactory(private val context: Context, private val draw: OverlayDraw) {

    /** [shortSide] = resolução (lado menor) da saída; menor na prévia para ficar leve. */
    fun build(p: VProject, live: LiveProject, shortSide: Int, stabPaths: Map<String, StabPath>, safe: Boolean = false): Composition {
        val (cw, ch) = p.canvasSize(shortSide)
        val canvasAspect = cw.toFloat() / ch
        val starts = p.clipStarts()

        val main = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO))
        p.clips.forEachIndexed { i, c ->
            val next = p.clips.getOrNull(i + 1)
            main.addItem(clipItem(p, c, starts[i], next, cw, ch, canvasAspect, stabPaths[c.id], safe))
        }
        val sequences = mutableListOf(main.build())

        // faixas de áudio: uma sequência por linha, com silêncios entre os itens
        p.audios.groupBy { it.lane }.toSortedMap().values.forEach { lane ->
            val seq = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            var cursor = 0L
            lane.sortedBy { it.startMs }.forEach { a ->
                if (a.startMs > cursor) seq.addGap((a.startMs - cursor) * 1000)
                val mi = MediaItem.Builder().setUri(Uri.parse(a.uri))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(a.srcStartMs).setEndPositionMs(a.srcEndMs).build(),
                    ).build()
                seq.addItem(
                    EditedMediaItem.Builder(mi).setRemoveVideo(true)
                        .setEffects(Effects(AudioChain.build(a.volume, a.fadeInMs, a.fadeOutMs, a.durationMs, a.denoise), emptyList()))
                        .build(),
                )
                cursor = maxOf(cursor, a.startMs) + a.durationMs
            }
            sequences += seq.build()
        }

        val b = Composition.Builder(sequences)
        if (p.overlays.isNotEmpty() && !safe) {
            b.setEffects(Effects(emptyList(), listOf<Effect>(OverlayEffect(listOf<androidx.media3.effect.TextureOverlay>(CanvasOverlay(live, draw))))))
        }
        return b.build()
    }

    private fun clipItem(
        p: VProject,
        c: VClip,
        start: Long,
        next: VClip?,
        cw: Int,
        ch: Int,
        canvasAspect: Float,
        stab: StabPath?,
        safe: Boolean = false,
    ): EditedMediaItem {
        val uri = Uri.parse(c.uri)
        val mi = if (c.isImage) {
            MediaItem.Builder().setUri(uri).setImageDurationMs(c.durationMs).build()
        } else {
            MediaItem.Builder().setUri(uri).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.srcStartMs).setEndPositionMs(c.srcEndMs).build(),
            ).build()
        }
        val timing = ClipTiming(start, c.durationMs, c.srcStartMs, if (c.isImage) 1f else c.speed)
        val animator = ClipAnimator(timing, c.transitionIn, c.transitionMs, next?.transitionIn, next?.transitionMs ?: 0, c.animIn, c.animOut)

        val video = mutableListOf<Effect>()
        if (stab != null && !c.isImage) video += StabEffect(timing, stab, c.width, c.height, c.rotation)
        if (c.turn % 360 != 0 || c.flipH || c.flipV) {
            video += ScaleAndRotateTransformation.Builder()
                .setRotationDegrees(-c.turn.toFloat())
                .setScale(if (c.flipH) -1f else 1f, if (c.flipV) -1f else 1f)
                .build()
        }
        // enquadra na tela: com fundo desfocado ou barras pretas
        val clipAspect = if (c.turn % 180 != 0) 1f / c.aspect else c.aspect
        val fills = kotlin.math.abs(clipAspect - canvasAspect) < 0.01f
        if (p.background == Background.Blur && !fills) {
            video += Presentation.createForWidthAndHeight(cw, ch, Presentation.LAYOUT_STRETCH_TO_FIT)
            val sx = if (clipAspect > canvasAspect) 1f else clipAspect / canvasAspect
            val sy = if (clipAspect > canvasAspect) canvasAspect / clipAspect else 1f
            video += GaussianBlurWithFrameOverlaid(maxOf(cw, ch) / 60f, sx, sy)
        } else {
            video += Presentation.createForWidthAndHeight(cw, ch, Presentation.LAYOUT_SCALE_TO_FIT)
        }
        video += ClipMotion(timing, animator, c.zoom, c.offX, c.offY, canvasAspect)
        if (c.transitionIn != null || next?.transitionIn != null || c.animIn != null || c.animOut != null) {
            video += ClipFade(timing, animator)
        }
        Filters.byId(c.filter)?.let { f -> if (c.filterAmount > 0.01f) video += SingleColorLut.createFromCube(Filters.cube(f, c.filterAmount)) }
        val a = c.adjust
        if (!a.isNeutral) {
            if (a.brightness != 0f) video += Brightness(a.brightness / 100f * 0.5f)
            if (a.contrast != 0f) video += Contrast(a.contrast / 100f * 0.6f)
            if (a.saturation != 0f || a.hue != 0f) {
                video += HslAdjustment.Builder().adjustSaturation(a.saturation).adjustHue(a.hue * 0.6f).build()
            }
            if (a.temperature != 0f || a.tint != 0f) {
                val t = a.temperature / 100f * 0.18f
                val g = a.tint / 100f * 0.12f
                video += RgbAdjustment.Builder().setRedScale(1f + t).setGreenScale(1f - g).setBlueScale(1f - t).build()
            }
        }

        val gain = if (p.muteMain) 0f else c.volume
        if (safe) {
            // modo de segurança: só enquadramento padrão, sem efeitos próprios
            val b = EditedMediaItem.Builder(mi).setEffects(Effects(emptyList(), listOf<Effect>(Presentation.createForWidthAndHeight(cw, ch, Presentation.LAYOUT_SCALE_TO_FIT))))
            if (c.isImage) b.setDurationUs(c.durationMs * 1000).setFrameRate(p.fps)
            // duração 0 causa IllegalStateException em CompositionPlayer.setComposition() no Media3 1.11+;
            // setDurationUs() faz getPresentationDurationUs() retornar antes do checkState.
            else if (c.durationMs > 0) b.setDurationUs(c.durationMs * 1000)
            return b.build()
        }
        val audio = AudioChain.build(gain, c.fadeInMs, c.fadeOutMs, c.durationMs, c.denoise && c.hasAudio)
        val b = EditedMediaItem.Builder(mi).setEffects(Effects(audio, video))
        if (c.isImage) b.setDurationUs(c.durationMs * 1000).setFrameRate(p.fps)
        else {
            if (c.durationMs > 0) b.setDurationUs(c.durationMs * 1000)
            if (c.speed != 1f) b.setSpeed(ConstantSpeed(c.speed))
        }
        return b.build()
    }
}
