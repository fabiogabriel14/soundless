package com.soundless.app.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.soundless.app.engine.CleanerProcessor
import com.soundless.app.engine.LiveState

/**
 * Player de prévia: o áudio passa pela mesma cadeia da exportação. Qualquer ajuste
 * é ouvido no buffer seguinte. Pausa sozinho se o fone for desconectado.
 */
@UnstableApi
object PreviewPlayer {
    fun create(context: Context, state: LiveState): ExoPlayer {
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessors(CleanerProcessor.chain(state).toTypedArray())
                .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                .build()
        }
        // se o decodificador principal falhar ao iniciar, tenta outro (ex.: o de software)
        renderers.setEnableDecoderFallback(true)
        return ExoPlayer.Builder(context, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply { repeatMode = Player.REPEAT_MODE_OFF }
    }

    fun load(player: ExoPlayer, uri: Uri) {
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
    }
}
