package com.soundless.app.subtitles

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import com.soundless.app.core.Cue
import com.soundless.app.core.SubAnimation
import com.soundless.app.core.SubBox
import com.soundless.app.core.SubWord
import com.soundless.app.core.SubtitleDoc
import kotlin.math.max

/** Retângulo (em px do canvas) ocupado por uma palavra desenhada. */
data class WordBox(val index: Int, val rect: RectF)

/**
 * Desenha a legenda do instante [timeMs] num Canvas de qualquer tamanho.
 * O MESMO código desenha a prévia no editor e os quadros do vídeo exportado,
 * então o que se vê é exatamente o que sai.
 */
class SubtitleRenderer(private val fonts: FontRegistry) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private class Item(
        val index: Int,
        val word: SubWord,
        val text: String,
        val size: Float,
        val width: Float,
        val ascent: Float,
        val descent: Float,
        val active: Boolean,
        val visible: Boolean,
        val popScale: Float,
        /** Efeito de entrada: opacidade, deslocamento vertical (px) e escala. */
        val alpha: Float = 1f,
        val dy: Float = 0f,
        val enterScale: Float = 1f,
        /** Quantas letras mostrar (efeito digitando); null = todas. */
        val chars: Int? = null,
        /** Posição da palavra dentro do bloco (para cores alternadas). */
        val pos: Int = 0,
        /** Palavra-chave escolhida pelo destaque automático. */
        val emphasized: Boolean = false,
    )

    // cache das palavras-chave por documento (o documento é imutável)
    private var keyDoc: SubtitleDoc? = null
    private var keySet: Set<Int> = emptySet()

    private fun keywords(doc: SubtitleDoc, cues: List<Cue>): Set<Int> {
        if (!doc.style.emphasis) return emptySet()
        if (keyDoc !== doc) { keySet = com.soundless.app.core.Keywords.pick(doc, cues); keyDoc = doc }
        return keySet
    }

    fun draw(
        canvas: Canvas,
        width: Int,
        height: Int,
        doc: SubtitleDoc,
        cues: List<Cue>,
        timeMs: Long,
        selected: Int? = null,
    ): List<WordBox> {
        val cue = doc.cueAt(timeMs, cues) ?: return emptyList()
        val st = doc.style
        val base = st.sizePct / 100f * height
        val maxW = width * 0.88f

        val keys = keywords(doc, cues)
        // mede cada palavra com o próprio estilo
        val items = cue.wordIdx.mapIndexed { pos, i ->
            val w = doc.words[i]
            val ws = w.style
            val text = st.display(w.text.trim())
            val emphasized = i in keys
            // o destaque entra um pouco antes do som: na tela, parece exatamente no tempo
            val t = timeMs + SubtitleDoc.WORD_LEAD_MS
            val next = doc.words.getOrNull(i + 1)
            // a palavra fica ativa até a próxima começar (sem "buracos" entre palavras)
            val activeEnd = if (next != null && next.startMs - w.endMs < 400) next.startMs else max(w.endMs, w.startMs + 80)
            val active = t >= w.startMs && t < activeEnd
            val visible = !st.animation.revealsWords || t >= w.startMs
            val pop = if (st.animation == SubAnimation.Pop && active) {
                val k = ((t - w.startMs) / 120f).coerceIn(0f, 1f)
                1f + 0.14f * (1f - (1f - k) * (1f - k)) * (1f - ((t - w.startMs - 120) / 200f).coerceIn(0f, 1f) * 0.5f)
            } else 1f
            val size = base * (ws.scale ?: if (emphasized) st.emphasisScale else 1f)
            // efeitos de entrada (fade, subir, zoom, digitando)
            val since = (t - w.startMs).toFloat()
            val e = (since / ENTER_MS).coerceIn(0f, 1f)
            val easeOut = 1f - (1f - e) * (1f - e) * (1f - e)
            var alpha = 1f
            var dy = 0f
            var enter = 1f
            var chars: Int? = null
            when (st.animation) {
                SubAnimation.Fade -> alpha = easeOut
                SubAnimation.Rise -> { alpha = easeOut; dy = (1f - easeOut) * size * 0.45f }
                SubAnimation.Zoom -> { alpha = easeOut; enter = 0.55f + 0.45f * backOut(e) }
                SubAnimation.Typewriter -> {
                    val dur = (w.endMs - w.startMs).coerceIn(120, 450).toFloat()
                    chars = kotlin.math.ceil(text.length * (since / dur).coerceIn(0f, 1f)).toInt().coerceIn(0, text.length)
                }
                else -> Unit
            }
            configure(fill, ws.fontId ?: st.fontId, size, ws.bold == true, ws.italic == true, st.letterSpacing)
            val fm = fill.fontMetrics
            Item(i, w, text, size, fill.measureText(text), -fm.ascent, fm.descent, active, visible, pop, alpha, dy, enter, chars, pos, emphasized)
        }

        // quebra em linhas: limite de palavras e de largura
        configure(fill, st.fontId, base, false, false, st.letterSpacing)
        val space = fill.measureText(" ") * 1.05f
        val lines = mutableListOf<MutableList<Item>>()
        var cur = mutableListOf<Item>()
        var curW = 0f
        for (it in items) {
            val add = if (cur.isEmpty()) it.width else curW + space + it.width
            if (cur.isNotEmpty() && (cur.size >= st.maxWordsPerLine || add > maxW)) {
                lines += cur; cur = mutableListOf(); curW = 0f
            }
            curW = if (cur.isEmpty()) it.width else curW + space + it.width
            cur += it
        }
        if (cur.isNotEmpty()) lines += cur

        val lineGap = base * 0.12f
        val lineHeights = lines.map { l -> l.maxOf { it.ascent + it.descent } }
        val totalH = lineHeights.sum() + lineGap * (lines.size - 1)
        val (px, py) = doc.cuePosition(cue)
        var top = (py * height - totalH / 2).coerceAtMost(height * 0.97f - totalH).coerceAtLeast(height * 0.03f)
        val margin = width * 0.04f

        val boxes = mutableListOf<WordBox>()
        val strokeW = base * st.strokePct / 100f
        lines.forEachIndexed { li, line ->
            val lw = line.sumOf { it.width.toDouble() }.toFloat() + space * (line.size - 1)
            val asc = line.maxOf { it.ascent }
            val baseline = top + asc
            var x = (px * width - lw / 2f).coerceAtMost(width - margin - lw).coerceAtLeast(margin)

            if (st.box == SubBox.Line || st.box == SubBox.Pill) {
                val pad = base * if (st.box == SubBox.Pill) 0.42f else 0.28f
                boxPaint.color = st.boxColor
                val r = RectF(x - pad, top - pad * 0.45f, x + lw + pad, top + lineHeights[li] + pad * 0.45f)
                val radius = if (st.box == SubBox.Pill) r.height() / 2f else base * 0.2f
                canvas.drawRoundRect(r, radius, radius, boxPaint)
            }
            for (it in line) {
                val rect = RectF(x, baseline - it.ascent, x + it.width, baseline + it.descent)
                boxes += WordBox(it.index, rect)
                if (it.visible) drawWord(canvas, it, x, baseline, rect, doc, strokeW, base)
                if (selected == it.index) {
                    selPaint.color = 0xFFF2B84B.toInt()
                    selPaint.strokeWidth = max(2f, base * 0.05f)
                    selPaint.pathEffect = DashPathEffect(floatArrayOf(base * 0.18f, base * 0.12f), 0f)
                    val p = base * 0.12f
                    canvas.drawRoundRect(RectF(rect.left - p, rect.top - p * 0.5f, rect.right + p, rect.bottom + p * 0.5f), p, p, selPaint)
                }
                x += it.width + space
            }
            top += lineHeights[li] + lineGap
        }
        return boxes
    }

    private fun drawWord(canvas: Canvas, it: Item, x: Float, baseline: Float, rect: RectF, doc: SubtitleDoc, strokeW: Float, base: Float) {
        val st = doc.style
        val ws = it.word.style
        val color = when {
            ws.color != null -> ws.color
            it.emphasized -> st.emphasisColor
            st.alternateColors -> if (it.pos % 2 == 1) st.activeColor else st.color
            st.animation.highlightsActive && it.active -> st.activeColor
            else -> st.color
        }
        val a = it.alpha.coerceIn(0f, 1f)
        if (a <= 0.01f) return
        val save = canvas.save()
        if (it.dy != 0f) canvas.translate(0f, it.dy)
        val sc = it.popScale * it.enterScale
        if (sc != 1f) canvas.scale(sc, sc, rect.centerX(), rect.centerY())
        val n = it.chars ?: it.text.length

        // caixa atrás da palavra: destaque próprio, ou a palavra ativa no modo "caixa na palavra"
        val boxColor = ws.highlight ?: if (st.box == SubBox.Word && it.active) st.boxColor else null
        if (boxColor != null) {
            boxPaint.color = withAlpha(boxColor, a)
            val px = base * 0.16f
            canvas.drawRoundRect(RectF(rect.left - px, rect.top - px * 0.3f, rect.right + px, rect.bottom + px * 0.3f), base * 0.16f, base * 0.16f, boxPaint)
        }
        configure(fill, ws.fontId ?: st.fontId, it.size, ws.bold == true, ws.italic == true, st.letterSpacing)
        if (strokeW > 0f && boxColor == null) {
            configure(stroke, ws.fontId ?: st.fontId, it.size, ws.bold == true, ws.italic == true, st.letterSpacing)
            stroke.strokeWidth = strokeW * (it.size / base)
            stroke.color = withAlpha(st.strokeColor, a)
            if (st.shadow && !st.glow) stroke.setShadowLayer(base * 0.12f, 0f, base * 0.06f, withAlpha(0x99000000.toInt(), a)) else stroke.clearShadowLayer()
            canvas.drawText(it.text, 0, n, x, baseline, stroke)
            fill.clearShadowLayer()
        }
        when {
            // brilho neon: halo na cor da própria palavra
            st.glow -> fill.setShadowLayer(it.size * 0.32f, 0f, 0f, withAlpha(color, a * 0.95f))
            st.shadow && boxColor == null && strokeW <= 0f -> fill.setShadowLayer(base * 0.14f, 0f, base * 0.05f, withAlpha(0xB3000000.toInt(), a))
            else -> fill.clearShadowLayer()
        }
        fill.color = withAlpha(color, a)
        canvas.drawText(it.text, 0, n, x, baseline, fill)
        fill.clearShadowLayer()
        canvas.restoreToCount(save)
    }

    private fun withAlpha(color: Int, a: Float): Int {
        val base = (color ushr 24) and 0xFF
        return (color and 0x00FFFFFF) or (((base * a).toInt().coerceIn(0, 255)) shl 24)
    }

    /** Curva com leve "passada do ponto" (efeito mola) para o zoom. */
    private fun backOut(x: Float): Float {
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val p = x - 1f
        return 1f + c3 * p * p * p + c1 * p * p
    }

    private companion object {
        const val ENTER_MS = 220f
    }

    private fun configure(p: Paint, fontId: String, size: Float, bold: Boolean, italic: Boolean, spacing: Float) {
        p.typeface = fonts.typeface(fontId)
        p.textSize = size
        p.isFakeBoldText = bold
        p.textSkewX = if (italic) -0.22f else 0f
        p.letterSpacing = spacing
    }

    /** Índice da palavra tocada (com tolerância de dedo). */
    fun hitTest(boxes: List<WordBox>, x: Float, y: Float, slop: Float): Int? {
        boxes.firstOrNull { it.rect.contains(x, y) }?.let { return it.index }
        return boxes.minByOrNull { dist(it.rect, x, y) }?.takeIf { dist(it.rect, x, y) < slop }?.index
    }

    private fun dist(r: RectF, x: Float, y: Float): Float {
        val dx = max(0f, max(r.left - x, x - r.right))
        val dy = max(0f, max(r.top - y, y - r.bottom))
        return dx + dy
    }
}
