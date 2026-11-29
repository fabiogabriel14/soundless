package com.soundless.app.media

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.soundless.app.core.SfxSynth
import com.soundless.app.core.SubSfx
import java.io.File

/** Toca na prévia o som de entrada das legendas (baixa latência, gerado no aparelho). */
class SfxPlayer(private val context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .build()
    private val loaded = HashMap<SubSfx, Int>()

    private fun idFor(kind: SubSfx): Int? {
        if (kind == SubSfx.None) return null
        loaded[kind]?.let { return it }
        val f = File(context.cacheDir, "sfx2_${kind.name}.wav")
        if (!f.exists()) {
            val pcm = SfxSynth.render(kind, 44_100)
            WavWriter(f, 44_100, 1, bits = 16).use { it.write(pcm, pcm.size) }
        }
        return pool.load(f.absolutePath, 1).also { loaded[kind] = it }
    }

    /** Carrega antes de tocar (a primeira carga leva alguns ms). */
    fun prepare(kind: SubSfx) { idFor(kind) }

    fun play(kind: SubSfx, db: Float, index: Int) {
        val id = idFor(kind) ?: return
        val v = SfxSynth.gain(db).coerceIn(0f, 1f)
        pool.play(id, v, v, 1, 0, SfxSynth.pitchFor(index))
    }

    fun release() = pool.release()
}
