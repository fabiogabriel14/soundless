package com.limpasom.app.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.limpasom.app.audio.LiveSettings
import com.limpasom.app.audio.Meters
import com.limpasom.app.audio.VoiceCleanerProcessor

/**
 * Player de prévia: o áudio passa pela mesma cadeia da exportação,
 * e qualquer mudança nos controles é ouvida no buffer seguinte (~10–40 ms).
 */
@UnstableApi
object PreviewPlayer {
    fun create(context: Context, live: LiveSettings, meters: Meters): ExoPlayer {
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessors(VoiceCleanerProcessor.chain(live, meters).toTypedArray())
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()
        }
        return ExoPlayer.Builder(context, renderers).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }

    fun load(player: ExoPlayer, uri: Uri) {
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
    }
}
