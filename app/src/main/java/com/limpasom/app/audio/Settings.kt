package com.limpasom.app.audio

enum class Engine(val id: Int, val label: String, val caption: String) {
    DeepFilter(0, "DeepFilterNet 3", "Rede neural de 48 kHz. Melhor qualidade."),
    RNNoise(1, "RNNoise", "Bem mais leve. Para aparelhos antigos."),
    Off(2, "Sem IA", "Só filtros, EQ e dinâmica."),
}

/** Todos os parâmetros ajustáveis. Imutável: a UI troca a instância inteira. */
data class CleanSettings(
    // IA
    val engine: Engine = Engine.DeepFilter,
    /** Redução máxima em dB. 100 = sem limite. */
    val reductionDb: Float = 100f,
    /** Quanto do sinal processado entra (0..1). */
    val mix: Float = 1f,
    /** Pós-filtro do DeepFilterNet (0..0.05): limpa resíduos, pode afinar a voz. */
    val postFilter: Float = 0f,
    /** SNR local (dB) abaixo do qual o trecho é tratado como só ruído. */
    val noiseFloorDb: Float = -15f,
    /** SNR local (dB) acima do qual o trecho é considerado limpo e preservado. */
    val preserveDb: Float = 35f,
    // Limpeza
    val highPassHz: Float = 60f,
    val gateDb: Float = GATE_OFF,
    // Tom
    val lowDb: Float = 0f,
    val mudDb: Float = 0f,
    val presenceDb: Float = 0f,
    val airDb: Float = 0f,
    // Dinâmica e saída
    val leveling: Float = 0f,
    val outputGainDb: Float = 0f,
    val limiter: Boolean = true,
) {
    companion object {
        const val GATE_OFF = -80f
        const val HPF_OFF = 20f
    }
}

data class Preset(val name: String, val description: String, val settings: CleanSettings)

val Presets = listOf(
    Preset(
        "Estúdio",
        "Voz de podcast: ruído zerado, presença e volume nivelado.",
        CleanSettings(
            reductionDb = 100f, postFilter = 0.02f, highPassHz = 85f,
            lowDb = 1.5f, mudDb = -3f, presenceDb = 3f, airDb = 2f,
            leveling = 60f, outputGainDb = 1f, limiter = true,
        ),
    ),
    Preset(
        "Natural",
        "Tira o ruído mas deixa um pouco do ambiente.",
        CleanSettings(reductionDb = 20f, highPassHz = 60f, leveling = 15f),
    ),
    Preset(
        "Máximo",
        "Para áudio muito sujo. Pode soar mais seco.",
        CleanSettings(
            reductionDb = 100f, postFilter = 0.04f, noiseFloorDb = -10f,
            highPassHz = 100f, gateDb = -52f, presenceDb = 2f, leveling = 40f,
        ),
    ),
    Preset(
        "Rua e vento",
        "Corte forte de graves para vento, trânsito e manuseio.",
        CleanSettings(
            reductionDb = 100f, postFilter = 0.02f, highPassHz = 150f,
            mudDb = -2f, presenceDb = 2.5f, leveling = 35f,
        ),
    ),
    Preset(
        "Leve",
        "RNNoise: menor consumo de bateria e CPU.",
        CleanSettings(engine = Engine.RNNoise, reductionDb = 30f, highPassHz = 70f, leveling = 20f),
    ),
)

/** Estado compartilhado entre a UI e a thread de áudio. */
class LiveSettings {
    @Volatile var value: CleanSettings = Presets.first().settings
    /** Quando true, a prévia toca o original (alinhado no tempo, sem nenhum processamento). */
    @Volatile var compareOriginal: Boolean = false
}

/** Medidores atualizados pela thread de áudio, lidos pela UI. */
class Meters {
    @Volatile var inputDb = -90f
    @Volatile var outputDb = -90f
    @Volatile var reductionDb = 0f
    @Volatile var gainReductionDb = 0f
}
