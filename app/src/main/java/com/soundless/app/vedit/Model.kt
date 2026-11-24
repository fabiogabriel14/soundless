package com.soundless.app.vedit

import java.util.UUID

/*
 * Modelo do editor de vídeo (estilo CapCut): uma faixa principal de clipes em sequência,
 * e faixas livres de texto, figurinhas e áudio posicionadas no tempo da linha do tempo.
 * Tempos em ms. "Linha do tempo" = tempo do vídeo final.
 */

fun newId(): String = UUID.randomUUID().toString().take(8)

/** Formato da tela (proporção do vídeo final). */
enum class Ratio(val label: String, val w: Int, val h: Int) {
    Original("Original", 0, 0),
    R9x16("9:16", 9, 16),
    R16x9("16:9", 16, 9),
    R1x1("1:1", 1, 1),
    R4x5("4:5", 4, 5),
    R3x4("3:4", 3, 4),
    R4x3("4:3", 4, 3),
    R21x9("2.35:1", 47, 20),
}

/** Fundo da tela quando o clipe não preenche o formato. */
enum class Background(val label: String) { Black("Preto"), Blur("Desfoque") }

/** Transições entre clipes (aplicadas no começo do clipe que entra). */
enum class TransitionKind(val label: String) {
    Dissolve("Dissolver"),
    Black("Fade preto"),
    White("Flash branco"),
    ZoomIn("Zoom in"),
    ZoomOut("Zoom out"),
    SlideLeft("Deslizar ←"),
    SlideRight("Deslizar →"),
    SlideUp("Deslizar ↑"),
    Spin("Girar"),
    Shake("Tremer"),
    Pull("Puxar"),
}

/** Animações de entrada/saída (clipes, textos e figurinhas). */
enum class AnimKind(val label: String) {
    Fade("Esmaecer"),
    ZoomIn("Ampliar"),
    ZoomOut("Reduzir"),
    SlideLeft("Da direita"),
    SlideRight("Da esquerda"),
    SlideUp("De baixo"),
    SlideDown("De cima"),
    Spin("Girar"),
    Bounce("Quicar"),
    Pop("Pop"),
}

data class Anim(val kind: AnimKind, val durMs: Int = 500)

/** Ajustes de cor (−100..100, 0 = neutro). */
data class Adjust(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val hue: Float = 0f,
    val vignette: Float = 0f,
) {
    val isNeutral get() = brightness == 0f && contrast == 0f && saturation == 0f && temperature == 0f && tint == 0f && hue == 0f && vignette == 0f
}

/** Um clipe da faixa principal (vídeo ou foto). */
data class VClip(
    val id: String = newId(),
    val uri: String,
    val name: String = "",
    val isImage: Boolean = false,
    /** Trecho do arquivo usado (ms). Fotos: 0..duração. */
    val srcStartMs: Long = 0,
    val srcEndMs: Long,
    /** Duração total do arquivo (limite para aparar). */
    val fileDurationMs: Long,
    val hasAudio: Boolean = true,
    /** Tamanho exibido (já com rotação do arquivo). */
    val width: Int = 0,
    val height: Int = 0,
    val rotation: Int = 0,
    val speed: Float = 1f,
    /** 0..2 (100% = 1). */
    val volume: Float = 1f,
    val fadeInMs: Int = 0,
    val fadeOutMs: Int = 0,
    /** Limpa a voz com a IA do app (redução de ruído). */
    val denoise: Boolean = false,
    // transformação na tela
    val turn: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val zoom: Float = 1f,
    val offX: Float = 0f,
    val offY: Float = 0f,
    // cor
    val filter: String? = null,
    val filterAmount: Float = 0.8f,
    val adjust: Adjust = Adjust(),
    // movimento
    val transitionIn: TransitionKind? = null,
    val transitionMs: Int = 500,
    val animIn: Anim? = null,
    val animOut: Anim? = null,
    /** Estabilização 0 = desligada, 1..3 = mínima/recomendada/máxima. */
    val stabilize: Int = 0,
) {
    val durationMs: Long get() = ((srcEndMs - srcStartMs) / speed.coerceAtLeast(0.05f)).toLong().coerceAtLeast(100)
    val aspect: Float get() = if (width > 0 && height > 0) width.toFloat() / height else 16f / 9f
}

/** Estilo de texto (reaproveita as fontes das legendas). */
data class TextStyle(
    val fontId: String = "montserrat_black",
    val color: Int = 0xFFFFFFFF.toInt(),
    val strokeColor: Int = 0xFF000000.toInt(),
    val strokeWidth: Float = 0f,
    val bgColor: Int? = null,
    val shadow: Boolean = true,
    /** Tamanho em % da altura do vídeo. */
    val sizePct: Float = 6f,
    val align: Int = 1,
    val uppercase: Boolean = false,
    val letterSpacing: Float = 0f,
)

/** Um item livre na linha do tempo: texto, figurinha (emoji) ou imagem. */
data class VOverlay(
    val id: String = newId(),
    val kind: Kind,
    val startMs: Long,
    val endMs: Long,
    val text: String = "",
    val style: TextStyle = TextStyle(),
    /** Imagem (uri) para [Kind.Image]. */
    val uri: String? = null,
    /** Centro na tela (0..1). */
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val opacity: Float = 1f,
    val animIn: Anim? = Anim(AnimKind.Fade, 300),
    val animOut: Anim? = null,
    /** Pertence às legendas automáticas (para substituir em bloco). */
    val caption: Boolean = false,
    /** Faixa (linha) onde aparece na linha do tempo. */
    val lane: Int = 0,
) {
    enum class Kind { Text, Sticker, Image }
    val durationMs get() = endMs - startMs
}

/** Um áudio na linha do tempo (música, narração, efeito ou áudio extraído). */
data class VAudio(
    val id: String = newId(),
    val uri: String,
    val name: String,
    val startMs: Long,
    val srcStartMs: Long = 0,
    val srcEndMs: Long,
    val fileDurationMs: Long,
    val volume: Float = 1f,
    val fadeInMs: Int = 0,
    val fadeOutMs: Int = 0,
    val denoise: Boolean = false,
    val kind: Kind = Kind.Music,
    val lane: Int = 0,
) {
    enum class Kind(val label: String) { Music("Música"), Voice("Narração"), Effect("Efeito"), Extracted("Áudio extraído") }
    val durationMs get() = srcEndMs - srcStartMs
    val endMs get() = startMs + durationMs
}

data class VProject(
    val id: String = newId(),
    val name: String = "Projeto",
    val created: Long = System.currentTimeMillis(),
    val updated: Long = System.currentTimeMillis(),
    val ratio: Ratio = Ratio.Original,
    val background: Background = Background.Blur,
    val clips: List<VClip> = emptyList(),
    val overlays: List<VOverlay> = emptyList(),
    val audios: List<VAudio> = emptyList(),
    /** Desliga o som de todos os clipes da faixa principal. */
    val muteMain: Boolean = false,
    /** Altura do vídeo exportado (720, 1080, 1440, 2160). */
    val exportHeight: Int = 1080,
    val fps: Int = 30,
) {
    val durationMs: Long get() = clips.sumOf { it.durationMs }

    /** Início de cada clipe na linha do tempo. */
    fun clipStarts(): LongArray {
        val out = LongArray(clips.size)
        var acc = 0L
        clips.forEachIndexed { i, c -> out[i] = acc; acc += c.durationMs }
        return out
    }

    fun clipAt(timeMs: Long): Int {
        var acc = 0L
        clips.forEachIndexed { i, c ->
            if (timeMs < acc + c.durationMs) return i
            acc += c.durationMs
        }
        return clips.lastIndex
    }

    /** Proporção da tela (largura/altura). */
    fun canvasAspect(): Float {
        if (ratio != Ratio.Original) return ratio.w.toFloat() / ratio.h
        return clips.firstOrNull()?.aspect ?: (9f / 16f)
    }

    /** Tamanho do vídeo exportado (pares). */
    fun canvasSize(height: Int = exportHeight): Pair<Int, Int> {
        val a = canvasAspect()
        // a altura escolhida vale para o lado menor (1080p = 1080 no lado menor)
        return if (a >= 1f) {
            val h = height
            even(h * a) to even(h.toFloat())
        } else {
            val w = height
            even(w.toFloat()) to even(w / a)
        }
    }

    private fun even(v: Float) = (kotlin.math.round(v / 2f) * 2f).toInt().coerceAtLeast(2)
}
