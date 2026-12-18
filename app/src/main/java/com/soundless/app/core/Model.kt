package com.soundless.app.core

import android.net.Uri

/** Motor de redução de ruído. `id` precisa bater com o enum Engine do código nativo. */
enum class Engine(val id: Int, val label: String, val short: String, val caption: String) {
    // nomes dos projetos originais ficam só em Configurações → Sobre (créditos)
    DeepFilter(0, "IA máxima", "Máxima", "Melhor qualidade. Rede neural de 48 kHz."),
    RNNoise(1, "IA leve", "Leve", "Bem mais leve. Para aparelhos antigos ou lotes grandes."),
    Off(2, "Sem IA", "Sem IA", "Só filtros, EQ e dinâmica."),
}

/** O que a prévia toca. */
enum class Monitor(val label: String) {
    Processed("Depois"),
    Original("Antes"),
    Removed("Removido"),
}

/** Todos os parâmetros do processamento. Imutável: a UI troca a instância inteira. */
data class CleanSettings(
    // IA
    val engine: Engine = Engine.DeepFilter,
    val reductionDb: Float = 100f,
    val mix: Float = 1f,
    val postFilter: Float = 0f,
    val noiseFloorDb: Float = -15f,
    val preserveDb: Float = 35f,
    /** Força da remoção do ruído específico aprendido (0 = desligado). */
    val profileReduction: Float = 0f,
    // Sala
    val dereverb: Float = 0f,
    /**
     * Foco na voz principal (0..1): quando você não está falando, o que a IA deixou passar do
     * fundo (conversa, música, o "som metálico") dá lugar ao ambiente original bem baixinho.
     */
    val focus: Float = 0.5f,
    val roomT60: Float = 0.6f,
    // Imagem
    val stereo: Boolean = true,
    // Limpeza
    val highPassHz: Float = 60f,
    val gateDb: Float = GATE_OFF,
    val deEss: Float = 0f,
    // Timbre
    val lowDb: Float = 0f,
    val mudDb: Float = 0f,
    val presenceDb: Float = 0f,
    val airDb: Float = 0f,
    // Dinâmica
    val leveling: Float = 0f,
    val outputGainDb: Float = 0f,
    val limiter: Boolean = true,
    // Mixer (depois da limpeza)
    /** Corpo da voz · 180 Hz (encorpar). */
    val bodyDb: Float = 0f,
    /** Corte de agudos (filtro passa-baixa); [LPF_OFF] = desligado. */
    val lowPassHz: Float = LPF_OFF,
    /** Calor: saturação suave tipo válvula (0..100). */
    val warmth: Float = 0f,
    /**
     * Encorpar (0..100): harmônicos dos graves da voz (80–250 Hz) somados em 150–900 Hz.
     * É o que faz a voz soar cheia mesmo no alto-falante do celular, que não toca grave.
     */
    val fullness: Float = 0f,
    /** Brilho harmônico nos agudos (exciter, 0..100). */
    val exciter: Float = 0f,
    /** Ambiente: reverberação (0..100). */
    val reverb: Float = 0f,
    /** Tamanho do ambiente (0 = sala pequena, 1 = salão). */
    val reverbSize: Float = 0.5f,
    /** Largura estéreo (100 = original; 0 = mono; 200 = bem aberto). */
    val width: Float = 100f,
) {
    /** Só a parte de limpeza (mantém o mixer de [mixFrom]). */
    fun withMixFrom(o: CleanSettings) = copy(
        lowDb = o.lowDb, bodyDb = o.bodyDb, mudDb = o.mudDb, presenceDb = o.presenceDb, airDb = o.airDb,
        lowPassHz = o.lowPassHz, warmth = o.warmth, fullness = o.fullness, exciter = o.exciter, leveling = o.leveling,
        reverb = o.reverb, reverbSize = o.reverbSize, width = o.width, outputGainDb = o.outputGainDb, limiter = o.limiter,
    )

    companion object {
        const val GATE_OFF = -80f
        const val HPF_OFF = 20f
        const val LPF_OFF = 20_000f
    }
}

/** Mixagem pronta (só mexe no mixer, não na limpeza). */
data class MixPreset(val id: String, val name: String, val description: String, val apply: (CleanSettings) -> CleanSettings)

object MixPresets {
    /** Natural = nenhum efeito de timbre (o volume nivelado da limpeza fica como está). */
    fun isNatural(s: CleanSettings) = flat(s) == s

    private fun flat(s: CleanSettings) = s.copy(
        lowDb = 0f, bodyDb = 0f, mudDb = 0f, presenceDb = 0f, airDb = 0f, lowPassHz = CleanSettings.LPF_OFF,
        warmth = 0f, fullness = 0f, exciter = 0f, reverb = 0f, reverbSize = 0.5f, width = 100f,
    )

    val all = listOf(
        MixPreset("natural", "Natural", "O som limpo, sem efeito.") { flat(it).copy(leveling = 35f) },
        MixPreset("condenser", "Mic condensador", "Cheio e aberto, de estúdio.") {
            flat(it).copy(highPassHz = maxOf(it.highPassHz, 75f), lowDb = 4f, bodyDb = 4.5f, mudDb = -5f, presenceDb = 5f, airDb = 6f, warmth = 30f, fullness = 55f, exciter = 45f, leveling = 75f, deEss = maxOf(it.deEss, 30f))
        },
        MixPreset("radio", "Locutor de rádio", "Grave, encorpada e na cara.") {
            flat(it).copy(highPassHz = maxOf(it.highPassHz, 70f), lowDb = 7f, bodyDb = 6f, mudDb = -6f, presenceDb = 5f, airDb = 3f, warmth = 50f, fullness = 90f, exciter = 25f, leveling = 92f, deEss = maxOf(it.deEss, 30f))
        },
        MixPreset("podcast", "Podcast", "Clara, cheia e nivelada.") {
            flat(it).copy(lowDb = 3f, bodyDb = 3f, mudDb = -5f, presenceDb = 5f, airDb = 4f, warmth = 20f, fullness = 60f, leveling = 85f, deEss = maxOf(it.deEss, 35f))
        },
        MixPreset("warm", "Quente (vintage)", "Analógico e aveludado.") {
            flat(it).copy(lowDb = 5f, bodyDb = 4f, airDb = -6f, warmth = 85f, fullness = 70f, lowPassHz = 8_000f, leveling = 65f)
        },
        MixPreset("bright", "Brilhante", "Agudos abertos e nítidos.") {
            flat(it).copy(mudDb = -5f, presenceDb = 6f, airDb = 9f, exciter = 75f, fullness = 20f, leveling = 55f, deEss = maxOf(it.deEss, 35f))
        },
        MixPreset("room", "Ambiente", "Voz numa sala de verdade.") {
            flat(it).copy(bodyDb = 2f, presenceDb = 2f, fullness = 25f, reverb = 50f, reverbSize = 0.5f, leveling = 45f)
        },
        MixPreset("phone", "Telefone", "Efeito de ligação.") {
            flat(it).copy(highPassHz = 350f, lowPassHz = 3200f, mudDb = 3f, presenceDb = 6f, warmth = 60f, leveling = 75f)
        },
    )
}

data class Preset(
    val id: String,
    val name: String,
    val description: String,
    val settings: CleanSettings,
    val builtIn: Boolean,
)

object BuiltInPresets {
    val all = listOf(
        // Padrão: tira bem o fundo sem realçar agudos (realce de agudos deixava o que sobra
        // do ruído com som metálico)
        Preset(
            "studio", "Padrão", "Fundo bem baixo",
            CleanSettings(
                reductionDb = 30f, highPassHz = 80f, deEss = 15f,
                leveling = 35f, outputGainDb = 0.5f,
            ),
            true,
        ),
        Preset(
            "leve", "Leve", "Mantém o ambiente",
            CleanSettings(reductionDb = 14f, highPassHz = 70f, leveling = 15f, focus = 0f),
            true,
        ),
        Preset(
            "forte", "Forte", "Só a sua voz",
            CleanSettings(reductionDb = 100f, highPassHz = 100f, gateDb = -58f, leveling = 35f, focus = 1f),
            true,
        ),
        Preset(
            "natural", "Natural", "Tira o ruído mas deixa um pouco do ambiente.",
            CleanSettings(reductionDb = 20f, highPassHz = 60f, leveling = 15f),
            true,
        ),
        Preset(
            "interview", "Entrevista", "Duas ou mais vozes: preserva diferenças de volume.",
            CleanSettings(reductionDb = 30f, highPassHz = 80f, mudDb = -2f, presenceDb = 2f, leveling = 35f),
            true,
        ),
        Preset(
            "max", "Máximo", "Para áudio muito sujo. Pode soar mais seco.",
            CleanSettings(
                reductionDb = 100f, highPassHz = 100f, gateDb = -52f, presenceDb = 2f, leveling = 40f,
            ),
            true,
        ),
        Preset(
            "street", "Rua e vento", "Corte forte de graves para vento, trânsito e manuseio.",
            CleanSettings(
                reductionDb = 40f, highPassHz = 150f,
                mudDb = -2f, presenceDb = 2.5f, leveling = 35f,
            ),
            true,
        ),
        Preset(
            "room", "Sala com eco", "Ambientes vazios: reduz a cauda de reverberação.",
            CleanSettings(reductionDb = 40f, dereverb = 0.4f, roomT60 = 0.8f, highPassHz = 80f, mudDb = -2.5f, presenceDb = 2f, leveling = 30f),
            true,
        ),
        Preset(
            "light", "Leve", "IA leve: menor consumo de bateria e CPU.",
            CleanSettings(engine = Engine.RNNoise, reductionDb = 30f, highPassHz = 70f, leveling = 20f),
            true,
        ),
    )
    val default = all.first()

    /**
     * Por tipo de ruído: ajustes de IA, filtros e timbre pensados para cada barulho.
     * Para tirar SÓ um barulho e manter o resto do ambiente, use "Aprender este ruído".
     */
    val noiseTypes = listOf(
        Preset("nt_drill", "Furadeira e obra", "Barulho alto e agudo de máquinas.",
            CleanSettings(reductionDb = 40f, highPassHz = 90f, gateDb = -55f, deEss = 20f, presenceDb = 2f, leveling = 40f), true),
        Preset("nt_fan", "Ventilador e ar", "Chiado constante de ventilador e ar-condicionado.",
            CleanSettings(reductionDb = 40f, highPassHz = 80f, airDb = -1f, presenceDb = 1.5f, leveling = 25f), true),
        Preset("nt_traffic", "Trânsito e motor", "Ronco grave de carros, ônibus e motor.",
            CleanSettings(reductionDb = 40f, highPassHz = 120f, lowDb = -2f, mudDb = -2.5f, presenceDb = 2f, leveling = 35f), true),
        Preset("nt_wind", "Vento", "Estouros graves de vento no microfone.",
            CleanSettings(reductionDb = 40f, highPassHz = 170f, lowDb = -4f, mudDb = -2f, presenceDb = 2.5f, leveling = 35f), true),
        Preset("nt_rain", "Chuva", "Chiado de chuva e água.",
            CleanSettings(reductionDb = 40f, highPassHz = 80f, deEss = 25f, airDb = -2.5f, presenceDb = 1.5f, leveling = 25f), true),
        Preset("nt_keys", "Teclado e cliques", "Cliques curtos entre as palavras.",
            CleanSettings(reductionDb = 40f, highPassHz = 80f, gateDb = -50f, deEss = 30f, leveling = 25f), true),
        Preset("nt_dog", "Cachorro e sons altos", "Latidos, buzinas e batidas.",
            CleanSettings(reductionDb = 40f, highPassHz = 90f, gateDb = -50f, leveling = 40f), true),
        Preset("nt_crowd", "Conversa ao fundo", "Bar, restaurante, gente falando atrás: abaixa o burburinho sem engolir sua voz.",
            CleanSettings(reductionDb = 15f, highPassHz = 100f, mudDb = -2f, presenceDb = 3f, leveling = 45f), true),
        Preset("nt_music", "Música ao fundo", "Tira música ambiente atrás da voz.",
            CleanSettings(reductionDb = 40f, highPassHz = 100f, presenceDb = 2f, leveling = 35f), true),
        Preset("nt_hum", "Zumbido elétrico", "Hum de 50/60 Hz e chiado de cabo.",
            CleanSettings(reductionDb = 40f, highPassHz = 130f, lowDb = -3f, leveling = 25f), true),
    )
}

/** Alvos de loudness por destino (integrated LUFS, true peak máx. −1 dBTP). */
enum class LoudnessTarget(val lufs: Float?, val label: String, val detail: String) {
    Off(null, "Desligado", "Mantém o volume resultante."),
    Social(-14f, "−14 LUFS", "YouTube, Instagram, TikTok, Spotify"),
    Podcast(-16f, "−16 LUFS", "Podcasts (Apple, padrão AES)"),
    Broadcast(-23f, "−23 LUFS", "TV e broadcast (EBU R128)"),
}

enum class ExportFormat(val label: String, val ext: String, val mime: String, val needsVideo: Boolean) {
    Mp4("Vídeo MP4", "mp4", "video/mp4", true),
    M4a("Áudio AAC (.m4a)", "m4a", "audio/mp4", false),
    Wav("WAV 48 kHz 24-bit", "wav", "audio/wav", false),
    Stems("Stems WAV: voz + ambiente", "wav", "audio/wav", false),
}

/** Corte de silêncios automático ("jump cut"). */
data class SilenceCut(
    val enabled: Boolean = false,
    /** Silêncios menores que isso são mantidos. */
    val minSilenceMs: Int = 700,
    /** Folga mantida antes e depois de cada fala. */
    val paddingMs: Int = 150,
    /** Abaixo deste nível (dBFS, após limpeza) é silêncio. */
    val thresholdDb: Float = -45f,
)

data class ExportOptions(
    val format: ExportFormat = ExportFormat.Mp4,
    val loudness: LoudnessTarget = LoudnessTarget.Off,
    val silenceCut: SilenceCut = SilenceCut(),
)

/** Trecho em milissegundos. `end` = null → até o fim. */
data class TrimRange(val startMs: Long = 0, val endMs: Long? = null) {
    fun isFull(durationMs: Long) = startMs <= 0 && (endMs == null || endMs >= durationMs)
    fun end(durationMs: Long) = endMs?.coerceAtMost(durationMs) ?: durationMs
    fun lengthMs(durationMs: Long) = end(durationMs) - startMs
}

data class MediaInfo(
    val uri: Uri,
    val name: String,
    val hasVideo: Boolean,
    val durationMs: Long,
    val sampleRate: Int,
    val channels: Int,
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long = 0,
    /** Rotação de exibição (0/90/180/270), como gravado pelo celular. */
    val rotation: Int = 0,
) {
    val displayWidth get() = if (rotation % 180 == 0) width else height
    val displayHeight get() = if (rotation % 180 == 0) height else width
}

/** Resultado de uma análise offline do áudio já processado. */
data class Analysis(
    val integratedLufs: Float,
    val truePeakDb: Float,
    /** Nível RMS (dBFS) a cada 10 ms do resultado processado. */
    val frameDb: FloatArray,
    /** Início (ms) do trecho analisado. */
    val offsetMs: Long,
    val durationMs: Long,
) {
    /** Trechos a MANTER (ms) depois de remover silêncios. */
    fun speechSegments(cut: SilenceCut, range: TrimRange): List<LongRange> {
        val frameMs = 10
        val startF = ((range.startMs - offsetMs) / frameMs).toInt().coerceIn(0, frameDb.size)
        val endF = ((range.end(durationMs) - offsetMs) / frameMs).toInt().coerceIn(startF, frameDb.size)
        val minSil = cut.minSilenceMs / frameMs
        val pad = cut.paddingMs / frameMs
        fun ms(f: Int) = offsetMs + f.toLong() * frameMs
        val keep = mutableListOf<LongRange>()
        var segStart = -1
        var silentRun = 0
        for (f in startF until endF) {
            val loud = frameDb[f] > cut.thresholdDb
            if (loud) {
                if (segStart < 0) segStart = f
                silentRun = 0
            } else if (segStart >= 0) {
                silentRun++
                if (silentRun >= minSil) {
                    val a = (segStart - pad).coerceAtLeast(startF)
                    val b = (f - silentRun + 1 + pad).coerceAtMost(endF)
                    keep += ms(a)..ms(b)
                    segStart = -1
                    silentRun = 0
                }
            }
        }
        if (segStart >= 0) keep += ms((segStart - pad).coerceAtLeast(startF))..ms(endF)
        // junta trechos sobrepostos pela folga
        val merged = mutableListOf<LongRange>()
        for (r in keep) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last) merged[merged.lastIndex] = last.first..maxOf(last.last, r.last)
            else merged += r
        }
        return merged
    }

    /** Quanto tempo os cortes removem. */
    fun removedMs(cut: SilenceCut, range: TrimRange): Long =
        range.lengthMs(durationMs) - speechSegments(cut, range).sumOf { it.last - it.first }

    override fun equals(other: Any?) = this === other
    override fun hashCode() = System.identityHashCode(this)
}

/** O que é preciso para gerar uma exportação. */
data class RenderRequest(
    val media: MediaInfo,
    val settings: CleanSettings,
    val options: ExportOptions,
    val trim: TrimRange,
    val presetName: String?,
    /** Legendas a queimar no vídeo e/ou salvar como .srt. */
    val subtitles: SubtitleDoc? = null,
    val burnSubtitles: Boolean = false,
    val saveSrt: Boolean = false,
    /** Trechos que ficam (cortes inteligentes já calculados) ou null = usar [ExportOptions.silenceCut]. */
    val keep: List<LongRange>? = null,
    val edit: VideoEdit = VideoEdit(),
    /** Câmera virtual (transições, zoom, enquadramento) ou null. */
    val motion: MotionPlan? = null,
    val music: MusicSettings? = null,
    /** Perfil do ruído específico aprendido (ou null). */
    val noiseProfile: FloatArray? = null,
    /** Áudio já processado pela IA (WAV 48 kHz, mesma linha do tempo do original) ou null. */
    val aiAudio: Uri? = null,
    /** Com música separada na mistura: sem limpeza de ruído. */
    val bypassCleaner: Boolean = false,
    /** Só áudio → vídeo com letra: fundo + legendas (ou null). */
    val lyric: LyricVideo? = null,
)

/** Tamanho do vídeo final exibido, depois do enquadramento. */
fun MediaInfo.outputSize(frame: Frame): Pair<Int, Int> {
    val w = displayWidth
    val h = displayHeight
    val a = frame.aspect ?: return w to h
    if (w <= 0 || h <= 0) return w to h
    val src = w.toFloat() / h
    fun even(v: Float) = (kotlin.math.round(v / 2f) * 2f).toInt().coerceAtLeast(2)
    return if (kotlin.math.abs(a - src) <= 0.01f) w to h else if (a < src) even(h * a) to h else w to even(w / a)
}
