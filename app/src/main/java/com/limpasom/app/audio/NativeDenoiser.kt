package com.limpasom.app.audio

/**
 * Ponte para o motor nativo (Rust): DeepFilterNet3 e RNNoise.
 * Áudio mono, float -1..1, 48 kHz. A latência interna já vem compensada:
 * a saída fica alinhada à entrada (sem dessincronizar do vídeo).
 */
object NativeDenoiser {
    init {
        System.loadLibrary("limpasom")
    }

    const val SAMPLE_RATE = 48_000

    @JvmStatic external fun nativeCreate(): Long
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
    )

    /** Retorna o número de amostras escritas em [output]. */
    @JvmStatic external fun nativeProcess(
        handle: Long,
        input: FloatArray,
        count: Int,
        output: FloatArray,
        endOfStream: Boolean,
    ): Int

    fun apply(handle: Long, s: CleanSettings, original: Boolean) {
        val engine = if (original) Engine.Off else s.engine
        nativeSetParams(
            handle,
            engine.id,
            s.reductionDb,
            s.postFilter,
            s.noiseFloorDb,
            s.preserveDb,
            s.preserveDb,
            if (original) 0f else s.mix,
        )
    }
}
