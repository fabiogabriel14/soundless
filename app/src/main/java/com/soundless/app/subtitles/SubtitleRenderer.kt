package com.soundless.app.subtitles

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import com.soundless.app.core.Cue
import com.soundless.app.core.Keywords
import com.soundless.app.core.SubAnimation
import com.soundless.app.core.SubBox
import com.soundless.app.core.SubWord
import com.soundless.app.core.SubtitleDoc
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Retângulo (em px do canvas, já com inclinação aplicada aproximadamente) ocupado por uma palavra. */
data class WordBox(val index: Int, val rect: RectF)

/**
 * Desenha a legenda do instante [timeMs] num Canvas de qualquer tamanho.
 * O MESMO código desenha a prévia no editor, as miniaturas e os quadros do vídeo
 * exportado, então o que se vê é exatamente o que sai.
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

    /** Uma palavra medida e com o estado da animação no instante atual. */
    private class Item(
        val index: Int,
        val word: SubWord,
        val anim: SubAnimation,
        val text: String,
        val size: Float,
        val width: Float,
        val ascent: Float,
        val descent: Float,
        val active: Boolean,
        /** Já foi dita (ou está sendo dita). */
        val spoken: Boolean,
        val visible: Boolean,
        val pos: Int,
        val emphasized: Boolean,
        val since: Float,
        val alpha: Float,
        val dx: Float,
        val dy: Float,
        val scale: Float,
        val rotation: Float,
        val chars: Int?,
        val glitch: Float,
    )

    private var keyDoc: SubtitleDoc? = null
    private var keySet: Set<Int> = emptySet()

    private fun keywords(doc: SubtitleDoc, cues: List<Cue>): Set<Int> {
        if (!doc.style.emphasis) return emptySet()
        if (keyDoc !== doc) { keySet = Keywords.pick(doc, cues); keyDoc = doc }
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
        // o destaque entra um pouco antes do som: na tela, parece exatamente no tempo
        val t = timeMs + SubtitleDoc.WORD_LEAD_MS

        val items = cue.wordIdx.mapIndexed { pos, i -> measure(doc, i, pos, t, timeMs, base, i in keys) }

        // linhas: quebra manual, limite de palavras e de largura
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
            if (it.word.lineBreak) { lines += cur; cur = mutableListOf(); curW = 0f }
        }
        if (cur.isNotEmpty()) lines += cur
        if (lines.isEmpty()) return emptyList()

        val lineGap = base * 0.10f
        val lineWidths = lines.map { l -> l.sumOf { it.width.toDouble() }.toFloat() + space * (l.size - 1) }
        val lineHeights = lines.map { l -> l.maxOf { it.ascent + it.descent } }
        val totalH = lineHeights.sum() + lineGap * (lines.size - 1)
        val blockW = lineWidths.max()
        val (px, py) = doc.cuePosition(cue)
        val align = doc.cueAlign(cue)
        val rot = doc.cueRotation(cue)
        val margin = width * 0.04f
        val blockLeft = (px * width - blockW / 2f).coerceAtMost(width - margin - blockW).coerceAtLeast(margin)
        var top = (py * height - totalH / 2).coerceAtMost(height * 0.97f - totalH).coerceAtLeast(height * 0.03f)
        val cx = blockLeft + blockW / 2f
        val cy = top + totalH / 2f

        val save = canvas.save()
        if (rot != 0f) canvas.rotate(rot, cx, cy)
        val toScreen = Matrix().apply { if (rot != 0f) setRotate(rot, cx, cy) }

        val boxes = mutableListOf<WordBox>()
        val strokeW = base * st.strokePct / 100f
        lines.forEachIndexed { li, line ->
            val lw = lineWidths[li]
            val asc = line.maxOf { it.ascent }
            val baseline = top + asc
            var x = when (align) {
                0 -> blockLeft
                2 -> blockLeft + blockW - lw
                else -> blockLeft + (blockW - lw) / 2f
            }
            if (st.box == SubBox.Line || st.box == SubBox.Pill) {
                val pad = base * if (st.box == SubBox.Pill) 0.42f else 0.28f
                boxPaint.color = st.boxColor
                val r = RectF(x - pad, top - pad * 0.45f, x + lw + pad, top + lineHeights[li] + pad * 0.45f)
                val radius = if (st.box == SubBox.Pill) r.height() / 2f else base * 0.2f
                canvas.drawRoundRect(r, radius, radius, boxPaint)
            }
            for (it in line) {
                val rect = RectF(x, baseline - it.ascent, x + it.width, baseline + it.descent)
                val screen = RectF(rect).also { r -> if (rot != 0f) toScreen.mapRect(r) }
                boxes += WordBox(it.index, screen)
                if (it.visible) drawWord(canvas, it, x, baseline, rect, doc, strokeW, base, timeMs)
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
        canvas.restoreToCount(save)
        return boxes
    }

    private fun measure(doc: SubtitleDoc, i: Int, pos: Int, t: Long, timeMs: Long, base: Float, emphasized: Boolean): Item {
        val st = doc.style
        val w = doc.words[i]
        val ws = w.style
        val anim = ws.anim ?: st.animation
        val text = st.display(w.text.trim())
        val next = doc.words.getOrNull(i + 1)
        // a palavra fica ativa até a próxima começar (sem "buracos" entre palavras)
        val activeEnd = if (next != null && next.startMs - w.endMs < 400) next.startMs else max(w.endMs, w.startMs + 80)
        val active = t >= w.startMs && t < activeEnd
        val spoken = t >= w.startMs
        val visible = !anim.revealsWords || spoken
        val size = base * (ws.scale ?: if (emphasized) st.emphasisScale else 1f)

        val since = (t - w.startMs).toFloat()
        val e = (since / ENTER_MS).coerceIn(0f, 1f)
        val easeOut = 1f - (1f - e) * (1f - e) * (1f - e)
        var alpha = 1f
        var dx = 0f
        var dy = 0f
        var scale = 1f
        var rotation = 0f
        var chars: Int? = null
        var glitch = 0f
        when (anim) {
            SubAnimation.Pop -> if (active) {
                val k = (since / 120f).coerceIn(0f, 1f)
                scale = 1f + 0.14f * (1f - (1f - k) * (1f - k)) * (1f - ((since - 120) / 200f).coerceIn(0f, 1f) * 0.5f)
            }
            SubAnimation.Flash -> if (active) scale = 1f + 0.08f * (1f - (since / 160f).coerceIn(0f, 1f))
            SubAnimation.Wave -> dy = sin(timeMs / 1000f * 2f * PI.toFloat() * 1.1f + pos * 0.9f) * size * 0.07f
            SubAnimation.Fade -> alpha = easeOut
            SubAnimation.Rise -> { alpha = easeOut; dy = (1f - easeOut) * size * 0.45f }
            SubAnimation.Drop -> { alpha = easeOut; dy = -(1f - easeOut) * size * 0.9f }
            SubAnimation.Slide -> { alpha = easeOut; dx = -(1f - easeOut) * size * 1.1f }
            SubAnimation.Zoom -> { alpha = easeOut; scale = 0.55f + 0.45f * backOut(e) }
            SubAnimation.Slam -> {
                val k = (since / 160f).coerceIn(0f, 1f)
                alpha = min(1f, k * 3f)
                scale = 1f + 1.3f * (1f - k) * (1f - k)
            }
            SubAnimation.Bounce -> {
                val k = (since / 420f).coerceIn(0f, 1f)
                alpha = min(1f, k * 4f)
                dy = -(1f - bounceOut(k)) * size * 0.9f
            }
            SubAnimation.Spin -> { alpha = easeOut; rotation = -(1f - easeOut) * 120f; scale = 0.6f + 0.4f * easeOut }
            SubAnimation.Glitch -> {
                alpha = min(1f, e * 2.5f)
                glitch = (1f - (since / 260f).coerceIn(0f, 1f))
                if (glitch > 0f) dx = ((since.toInt() / 30) % 3 - 1) * size * 0.05f * glitch
            }
            SubAnimation.Typewriter -> {
                val dur = (w.endMs - w.startMs).coerceIn(120, 450).toFloat()
                chars = ceil(text.length * (since / dur).coerceIn(0f, 1f)).toInt().coerceIn(0, text.length)
            }
            else -> Unit
        }
        configure(fill, ws.fontId ?: st.fontId, size, ws.bold == true, ws.italic == true, st.letterSpacing)
        val fm = fill.fontMetrics
        return Item(
            i, w, anim, text, size, fill.measureText(text), -fm.ascent, fm.descent, active, spoken, visible, pos, emphasized,
            since, alpha, dx, dy, scale, rotation, chars, glitch,
        )
    }

    private fun drawWord(canvas: Canvas, it: Item, x: Float, baseline: Float, rect: RectF, doc: SubtitleDoc, strokeW: Float, base: Float, timeMs: Long) {
        val st = doc.style
        val ws = it.word.style
        val color = when {
            ws.color != null -> ws.color
            it.emphasized -> st.emphasisColor
            st.alternateColors -> if (it.pos % 2 == 1) st.activeColor else st.color
            it.anim.highlightsActive && it.active -> st.activeColor
            else -> st.color
        }
        val a = it.alpha.coerceIn(0f, 1f)
        if (a <= 0.01f) return
        val save = canvas.save()
        canvas.translate(it.dx, it.dy)
        if (it.rotation != 0f) canvas.rotate(it.rotation, rect.centerX(), rect.centerY())
        if (it.scale != 1f) canvas.scale(it.scale, it.scale, rect.centerX(), rect.centerY())
        val n = it.chars ?: it.text.length
        val fontId = ws.fontId ?: st.fontId

        // marca-texto: faixa que cresce da esquerda para a direita atrás das palavras ditas
        if (it.anim == SubAnimation.Highlighter && it.spoken) {
            val k = (it.since / 220f).coerceIn(0f, 1f)
            val k2 = 1f - (1f - k) * (1f - k)
            boxPaint.color = withAlpha(st.activeColor, a * 0.9f)
            val padX = base * 0.12f
            val h = rect.height() * 0.62f
            val r = RectF(rect.left - padX, rect.bottom - h, rect.left - padX + (rect.width() + 2 * padX) * k2, rect.bottom - rect.height() * 0.06f)
            canvas.drawRoundRect(r, base * 0.08f, base * 0.08f, boxPaint)
        }

        // caixa atrás da palavra: destaque próprio, ou a palavra ativa no modo "caixa na palavra"
        val boxColor = ws.highlight ?: if (st.box == SubBox.Word && it.active) st.boxColor else null
        if (boxColor != null) {
            boxPaint.color = withAlpha(boxColor, a)
            val px = base * 0.16f
            canvas.drawRoundRect(RectF(rect.left - px, rect.top - px * 0.3f, rect.right + px, rect.bottom + px * 0.3f), base * 0.16f, base * 0.16f, boxPaint)
        }

        // glitch: cópias deslocadas em ciano e magenta
        if (it.glitch > 0.02f) {
            configure(fill, fontId, it.size, ws.bold == true, ws.italic == true, st.letterSpacing)
            fill.clearShadowLayer()
            val off = it.size * 0.06f * it.glitch
            fill.color = withAlpha(0xFF00E5FF.toInt(), a * 0.8f)
            canvas.drawText(it.text, 0, n, x - off, baseline, fill)
            fill.color = withAlpha(0xFFFF2BD6.toInt(), a * 0.8f)
            canvas.drawText(it.text, 0, n, x + off, baseline, fill)
        }

        configure(fill, fontId, it.size, ws.bold == true, ws.italic == true, st.letterSpacing)
        if (strokeW > 0f && boxColor == null) {
            configure(stroke, fontId, it.size, ws.bold == true, ws.italic == true, st.letterSpacing)
            stroke.strokeWidth = strokeW * (it.size / base)
            stroke.color = withAlpha(st.strokeColor, a)
            if (st.shadow && !st.glow) stroke.setShadowLayer(base * 0.12f, 0f, base * 0.06f, withAlpha(0x99000000.toInt(), a)) else stroke.clearShadowLayer()
            canvas.drawText(it.text, 0, n, x, baseline, stroke)
        }
        when {
            st.glow -> fill.setShadowLayer(it.size * 0.32f, 0f, 0f, withAlpha(color, a * 0.95f))
            st.shadow && boxColor == null && strokeW <= 0f -> fill.setShadowLayer(base * 0.14f, 0f, base * 0.05f, withAlpha(0xB3000000.toInt(), a))
            else -> fill.clearShadowLayer()
        }
        fill.color = withAlpha(color, a)
        canvas.drawText(it.text, 0, n, x, baseline, fill)
        fill.clearShadowLayer()

        // sublinhado que cresce embaixo da palavra falada
        if (it.anim == SubAnimation.Underline && it.active) {
            val k = (it.since / 200f).coerceIn(0f, 1f)
            boxPaint.color = withAlpha(st.activeColor, a)
            val th = max(2f, it.size * 0.08f)
            val y = baseline + it.descent * 0.35f
            canvas.drawRoundRect(RectF(rect.left, y, rect.left + rect.width() * (1f - (1f - k) * (1f - k)), y + th), th / 2, th / 2, boxPaint)
        }
        canvas.restoreToCount(save)
    }

    private fun withAlpha(color: Int, a: Float): Int {
        val base = (color ushr 24) and 0xFF
        return (color and 0x00FFFFFF) or (((base * a).toInt().coerceIn(0, 255)) shl 24)
    }

    /** Curva com leve "passada do ponto" (efeito mola). */
    private fun backOut(x: Float): Float {
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val p = x - 1f
        return 1f + c3 * p * p * p + c1 * p * p
    }

    /** Curva de quique. */
    private fun bounceOut(x: Float): Float {
        val n1 = 7.5625f
        val d1 = 2.75f
        return when {
            x < 1f / d1 -> n1 * x * x
            x < 2f / d1 -> { val y = x - 1.5f / d1; n1 * y * y + 0.75f }
            x < 2.5f / d1 -> { val y = x - 2.25f / d1; n1 * y * y + 0.9375f }
            else -> { val y = x - 2.625f / d1; n1 * y * y + 0.984375f }
        }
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
