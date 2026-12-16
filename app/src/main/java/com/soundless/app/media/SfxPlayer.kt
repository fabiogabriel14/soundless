package com.soundless.app.media

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.soundless.app.core.SfxSynth
import com.soundless.app.core.SubSfx
import java.io.File

/** Toca na prévia os sons das legendas (baixa latência, gerados no aparelho). */
class SfxPlayer(private val context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .build()
    private val loaded = HashMap<String, Int>()

    /** Duração arredondada (50 ms) para reaproveitar o mesmo som gerado. */
    private fun durKey(kind: SubSfx, durMs: Int) = if (!kind.stretch || durMs <= 0) 0 else (durMs / 50) * 50

    private fun idFor(kind: SubSfx, durMs: Int): Int? {
        if (kind == SubSfx.None) return null
        val d = durKey(kind, durMs)
        val key = "${kind.name}_$d"
        loaded[key]?.let { return it }
        val f = File(context.cacheDir, "sfx3_$key.wav")
        if (!f.exists()) {
            val pcm = SfxSynth.render(kind, 44_100, 1f, d)
            WavWriter(f, 44_100, 1, bits = 16).use { it.write(pcm, pcm.size) }
        }
        return pool.load(f.absolutePath, 1).also { loaded[key] = it }
    }

    /** Carrega antes de tocar (a primeira carga leva alguns ms). */
    fun prepare(kind: SubSfx, durMs: Int = 0) { idFor(kind, durMs) }

    fun play(kind: SubSfx, db: Float, index: Int, durMs: Int = 0) {
        val id = idFor(kind, durMs) ?: return
        val v = SfxSynth.gain(db).coerceIn(0f, 1f)
        pool.play(id, v, v, 1, 0, SfxSynth.pitchFor(index))
    }

    fun release() = pool.release()
}
