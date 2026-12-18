package com.soundless.app.engine

import com.soundless.app.core.CleanSettings
import com.soundless.app.core.Engine
import com.soundless.app.core.Monitor

/**
 * Ponte para o núcleo nativo (Rust): DeepFilterNet3, RNNoise, redução de eco e
 * estéreo mid/side. Áudio intercalado float −1..1, 48 kHz, 1 ou 2 canais.
 * A latência interna vem compensada: a saída fica alinhada à entrada.
 */
object NativeDenoiser {
    init {
        System.loadLibrary("soundless")
    }

    const val SAMPLE_RATE = 48_000

    @JvmStatic external fun nativeCreate(channels: Int): Long
    @JvmStatic external fun nativeDestroy(handle: Long)
    @JvmStatic external fun nativeLatency(handle: Long): Int
    @JvmStatic external fun nativeReset(handle: Long)
    @JvmStatic external fun nativeLastSnr(handle: Long): Float

    @JvmStatic external fun nativeSetParams(
        handle: Long,
        engine: Int,
        attenLimDb: Float,
        postFilterBeta: Float,
        minDb: Float,
        maxErbDb: Float,
        maxDfDb: Float,
        mix: Float,
        dereverb: Float,
        t60: Float,
        stereo: Boolean,
        delta: Boolean,
        focus: Float,
        voiceRefDb: Float,
    )

    /** Processa [frames] quadros intercalados. Retorna quadros escritos em [output]. */
    @JvmStatic external fun nativeProcess(
        handle: Long,
        input: FloatArray,
        frames: Int,
        output: FloatArray,
        endOfStream: Boolean,
    ): Int

    fun apply(handle: Long, s: CleanSettings, monitor: Monitor) {
        val original = monitor == Monitor.Original
        nativeSetParams(
            handle,
            s.engine.id,
            s.reductionDb,
            s.postFilter,
            s.noiseFloorDb,
            s.preserveDb,
            s.preserveDb,
            if (original) 0f else s.mix,
            if (original) 0f else s.dereverb,
            s.roomT60,
            s.stereo,
            monitor == Monitor.Removed,
            if (original) 0f else s.focus,
            -100f,
        )
    }

    /** Engine id é usado só para registro/diagnóstico. */}
