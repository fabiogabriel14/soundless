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
    )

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

        // mede cada palavra com o próprio estilo
        val items = cue.wordIdx.map { i ->
            val w = doc.words[i]
            val ws = w.style
            val text = if (st.uppercase) w.text.trim().uppercase() else w.text.trim()
            // o destaque entra um pouco antes do som: na tela, parece exatamente no tempo
            val t = timeMs + SubtitleDoc.WORD_LEAD_MS
            val next = doc.words.getOrNull(i + 1)
            // a palavra fica ativa até a próxima começar (sem "buracos" entre palavras)
            val activeEnd = if (next != null && next.startMs - w.endMs < 400) next.startMs else max(w.endMs, w.startMs + 80)
            val active = t >= w.startMs && t < activeEnd
            val visible = st.animation != SubAnimation.Reveal || t >= w.startMs
            val pop = if (st.animation == SubAnimation.Pop && active) {
                val k = ((t - w.startMs) / 120f).coerceIn(0f, 1f)
                1f + 0.14f * (1f - (1f - k) * (1f - k)) * (1f - ((t - w.startMs - 120) / 200f).coerceIn(0f, 1f) * 0.5f)
            } else 1f
            val size = base * (ws.scale ?: 1f)
            configure(fill, ws.fontId ?: st.fontId, size, ws.bold == true, ws.italic == true, st.letterSpacing)
            val fm = fill.fontMetrics
            Item(i, w, text, size, fill.measureText(text), -fm.ascent, fm.descent, active, visible, pop)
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

            if (st.box == SubBox.Line) {
                val pad = base * 0.28f
                boxPaint.color = st.boxColor
                canvas.drawRoundRect(RectF(x - pad, top - pad * 0.5f, x + lw + pad, top + lineHeights[li] + pad * 0.5f), base * 0.2f, base * 0.2f, boxPaint)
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
        val karaoke = st.animation == SubAnimation.Karaoke || st.animation == SubAnimation.Pop
        val color = when {
            ws.color != null -> ws.color
            karaoke && it.active -> st.activeColor
            else -> st.color
        }
        val save = canvas.save()
        if (it.popScale != 1f) canvas.scale(it.popScale, it.popScale, rect.centerX(), rect.centerY())

        // caixa atrás da palavra: destaque próprio, ou a palavra ativa no modo "caixa na palavra"
        val boxColor = ws.highlight ?: if (st.box == SubBox.Word && it.active) st.boxColor else null
        if (boxColor != null) {
            boxPaint.color = boxColor
            val px = base * 0.16f
            canvas.drawRoundRect(RectF(rect.left - px, rect.top - px * 0.3f, rect.right + px, rect.bottom + px * 0.3f), base * 0.16f, base * 0.16f, boxPaint)
        }
        configure(fill, ws.fontId ?: st.fontId, it.size, ws.bold == true, ws.italic == true, st.letterSpacing)
        if (strokeW > 0f && boxColor == null) {
            configure(stroke, ws.fontId ?: st.fontId, it.size, ws.bold == true, ws.italic == true, st.letterSpacing)
            stroke.strokeWidth = strokeW * (it.size / base)
            stroke.color = st.strokeColor
            if (st.shadow) stroke.setShadowLayer(base * 0.12f, 0f, base * 0.06f, 0x99000000.toInt()) else stroke.clearShadowLayer()
            canvas.drawText(it.text, x, baseline, stroke)
            fill.clearShadowLayer()
        } else if (st.shadow && boxColor == null) {
            fill.setShadowLayer(base * 0.14f, 0f, base * 0.05f, 0xB3000000.toInt())
        } else {
            fill.clearShadowLayer()
        }
        fill.color = color
        canvas.drawText(it.text, x, baseline, fill)
        fill.clearShadowLayer()
        canvas.restoreToCount(save)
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
