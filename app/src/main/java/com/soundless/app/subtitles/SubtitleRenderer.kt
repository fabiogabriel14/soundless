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

    /**
     * Desenha tudo o que aparece no instante [timeMs] (tempo do arquivo original):
     * título de gancho, bloco de legenda e linha traduzida.
     * [outputMs] = tempo no vídeo final (depois dos cortes); o gancho usa esse tempo.
     */
    fun draw(
        canvas: Canvas,
        width: Int,
        height: Int,
        doc: SubtitleDoc,
        cues: List<Cue>,
        timeMs: Long,
        selected: Int? = null,
        outputMs: Long? = null,
    ): List<WordBox> {
        doc.hook?.let { h -> if (h.text.isNotBlank()) drawHook(canvas, width, height, h, outputMs ?: timeMs) }
        val cue = doc.cueAt(timeMs, cues)
        var bottom: Float? = null
        var blockTop: Float? = null
        val boxes = if (cue != null) drawBlock(canvas, width, height, doc, cues, cue, timeMs, selected) { t, b -> blockTop = t; bottom = b } else emptyList()
        cue?.let { doc.translationIndexFor(it) }?.let { i -> drawTranslation(canvas, width, height, doc, doc.translation[i].text, blockTop, bottom) }
        return boxes
    }

    private fun drawBlock(
        canvas: Canvas,
        width: Int,
        height: Int,
        doc: SubtitleDoc,
        cues: List<Cue>,
        cue: Cue,
        timeMs: Long,
        selected: Int?,
        onBounds: (Float, Float) -> Unit,
    ): List<WordBox> {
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
        // emojis ficam acima da palavra: a linha ganha altura extra
        val emojiExtra = lines.map { l -> l.filter { it.word.emoji != null }.maxOfOrNull { it.size * 1.05f } ?: 0f }
        val lineHeights = lines.mapIndexed { li, l -> l.maxOf { it.ascent + it.descent } + emojiExtra[li] }
        val totalH = lineHeights.sum() + lineGap * (lines.size - 1)
        val blockW = lineWidths.max()
        val (px, py) = doc.cuePosition(cue)
        val align = doc.cueAlign(cue)
        val rot = doc.cueRotation(cue)

        // Cabe na tela: se o bloco (já inclinado) passa da área segura, encolhe tudo junto.
        // Assim palavras gigantes do modo dinâmico nunca saem cortadas.
        val rad = Math.toRadians(rot.toDouble())
        val cosA = kotlin.math.abs(kotlin.math.cos(rad)).toFloat()
        val sinA = kotlin.math.abs(kotlin.math.sin(rad)).toFloat()
        val effW = blockW * cosA + totalH * sinA
        val effH = blockW * sinA + totalH * cosA
        val safeW = width * 0.92f
        val safeH = height * 0.90f
        val fit = min(1f, min(safeW / effW.coerceAtLeast(1f), safeH / effH.coerceAtLeast(1f)))

        // posição: centro pedido, mas o retângulo final (encolhido e inclinado) fica dentro da tela
        val halfW = effW * fit / 2f
        val halfH = effH * fit / 2f
        val marginX = width * 0.04f
        val marginY = height * 0.03f
        val cx = (px * width).coerceIn(marginX + halfW, max(marginX + halfW, width - marginX - halfW))
        val cy = (py * height).coerceIn(marginY + halfH, max(marginY + halfH, height - marginY - halfH))
        val blockLeft = cx - blockW / 2f
        var top = cy - totalH / 2f

        val save = canvas.save()
        if (rot != 0f) canvas.rotate(rot, cx, cy)
        if (fit < 1f) canvas.scale(fit, fit, cx, cy)
        val toScreen = Matrix().apply {
            if (fit < 1f) postScale(fit, fit, cx, cy)
            if (rot != 0f) postRotate(rot, cx, cy)
        }

        val boxes = mutableListOf<WordBox>()
        val strokeW = base * st.strokePct / 100f
        lines.forEachIndexed { li, line ->
            val lw = lineWidths[li]
            val lineTop = top + emojiExtra[li]
            val asc = line.maxOf { it.ascent }
            val baseline = lineTop + asc
            var x = when (align) {
                0 -> blockLeft
                2 -> blockLeft + blockW - lw
                else -> blockLeft + (blockW - lw) / 2f
            }
            if (st.box == SubBox.Line || st.box == SubBox.Pill) {
                val pad = base * if (st.box == SubBox.Pill) 0.42f else 0.28f
                boxPaint.color = st.boxColor
                val r = RectF(x - pad, lineTop - pad * 0.45f, x + lw + pad, lineTop + lineHeights[li] - emojiExtra[li] + pad * 0.45f)
                val radius = if (st.box == SubBox.Pill) r.height() / 2f else base * 0.2f
                canvas.drawRoundRect(r, radius, radius, boxPaint)
            }
            for (it in line) {
                val rect = RectF(x, baseline - it.ascent, x + it.width, baseline + it.descent)
                val screen = RectF(rect).also { r -> toScreen.mapRect(r) }
                boxes += WordBox(it.index, screen)
                if (it.visible) drawWord(canvas, it, x, baseline, rect, doc, strokeW, base, timeMs)
                it.word.emoji?.let { e -> if (it.visible || it.spoken) drawEmoji(canvas, e, rect, it) }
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
        onBounds(cy - halfH, cy + halfH)
        return boxes
    }

    private val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    /** Emoji acima da palavra: entra com um "pop" quando a palavra é dita. */
    private fun drawEmoji(canvas: Canvas, emoji: String, rect: RectF, it: Item) {
        if (!it.spoken) return
        val k = (it.since / 260f).coerceIn(0f, 1f)
        val s = backOut(k).coerceAtLeast(0f)
        if (s <= 0.01f) return
        emojiPaint.textSize = it.size * 0.95f
        emojiPaint.alpha = (255 * min(1f, k * 3f)).toInt()
        val save = canvas.save()
        val cx = rect.centerX()
        val by = rect.top - it.size * 0.08f
        canvas.scale(s, s, cx, by - it.size * 0.4f)
        canvas.rotate(-8f * (1f - k), cx, by)
        canvas.drawText(emoji, cx, by, emojiPaint)
        canvas.restoreToCount(save)
    }

    private val hookFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hookStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val hookBg = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Título de gancho dos primeiros segundos, com entrada animada e saída em fade. */
    fun drawHook(canvas: Canvas, width: Int, height: Int, hook: com.soundless.app.core.HookTitle, outputMs: Long) {
        if (outputMs < 0 || outputMs > hook.durationMs + 250) return
        val hs = com.soundless.app.core.HookStyles.byId(hook.styleId)
        val text = if (hs.uppercase) hook.text.uppercase() else hook.text
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return
        val size = hs.sizePct / 100f * height
        hookFill.typeface = fonts.typeface(hs.fontId)
        hookFill.textSize = size
        hookStroke.typeface = hookFill.typeface
        hookStroke.textSize = size
        val maxW = width * 0.86f
        val space = hookFill.measureText(" ")
        // linhas
        val lines = mutableListOf<MutableList<String>>()
        var cur = mutableListOf<String>()
        for (w in words) {
            val candidate = (cur + w).joinToString(" ")
            if (cur.isNotEmpty() && (cur.size >= hs.maxWordsPerLine || hookFill.measureText(candidate) > maxW)) { lines += cur; cur = mutableListOf() }
            cur += w
        }
        if (cur.isNotEmpty()) lines += cur
        val fm = hookFill.fontMetrics
        val lineH = (-fm.ascent + fm.descent) * 1.02f
        val widths = lines.map { hookFill.measureText(it.joinToString(" ")) }
        val blockW = widths.max()
        val totalH = lineH * lines.size
        val fit = min(1f, (width * 0.92f) / blockW)

        val t = outputMs.toFloat()
        val e = (t / 260f).coerceIn(0f, 1f)
        val out = ((t - hook.durationMs) / 250f).coerceIn(0f, 1f)
        var alpha = 1f - out
        var scale = 1f
        var dx = 0f
        var dy = 0f
        var chars = Int.MAX_VALUE
        when (hs.anim) {
            com.soundless.app.core.HookAnim.Pop -> { scale = 0.6f + 0.4f * backOut(e); alpha *= min(1f, e * 3f) }
            com.soundless.app.core.HookAnim.Slam -> { val k = (t / 180f).coerceIn(0f, 1f); scale = 1f + 1.2f * (1f - k) * (1f - k); alpha *= min(1f, k * 3f) }
            com.soundless.app.core.HookAnim.Fade -> alpha *= e
            com.soundless.app.core.HookAnim.Slide -> { dx = -(1f - (1f - (1f - e) * (1f - e))) * width * 0.6f; alpha *= e }
            com.soundless.app.core.HookAnim.Drop -> { val k = (t / 450f).coerceIn(0f, 1f); dy = -(1f - bounceOut(k)) * height * 0.15f; alpha *= min(1f, k * 4f) }
            com.soundless.app.core.HookAnim.Type -> chars = (text.length * (t / 900f)).toInt().coerceAtLeast(1)
        }
        if (alpha <= 0.01f) return
        val cx = width / 2f + dx
        val cy = (hook.positionY * height).coerceIn(totalH * fit / 2 + height * 0.03f, height - totalH * fit / 2 - height * 0.03f) + dy
        val save = canvas.save()
        canvas.rotate(hs.rotation, cx, cy)
        canvas.scale(fit * scale, fit * scale, cx, cy)
        var y = cy - totalH / 2f
        var shown = 0
        lines.forEachIndexed { li, line ->
            val lw = widths[li]
            val left = cx - lw / 2f
            val baseline = y - fm.ascent
            val pad = size * 0.22f
            when (hs.shape) {
                com.soundless.app.core.HookShape.Box, com.soundless.app.core.HookShape.Banner -> {
                    hookBg.color = withAlpha(hs.bg, alpha)
                    canvas.drawRoundRect(RectF(left - pad, y - pad * 0.3f, left + lw + pad, y + lineH + pad * 0.3f), size * 0.08f, size * 0.08f, hookBg)
                }
                com.soundless.app.core.HookShape.Pill -> {
                    hookBg.color = withAlpha(hs.bg, alpha)
                    val r = RectF(left - pad * 1.6f, y - pad * 0.2f, left + lw + pad * 1.6f, y + lineH + pad * 0.2f)
                    canvas.drawRoundRect(r, r.height() / 2, r.height() / 2, hookBg)
                }
                com.soundless.app.core.HookShape.Underline -> {
                    hookBg.color = withAlpha(hs.bg, alpha)
                    val k = (t / 500f).coerceIn(0f, 1f)
                    canvas.drawRect(RectF(left, baseline + size * 0.06f, left + lw * (1f - (1f - k) * (1f - k)), baseline + size * 0.2f), hookBg)
                }
                com.soundless.app.core.HookShape.None -> Unit
            }
            var x = left
            line.forEachIndexed { wi, w ->
                val isLast = li == lines.lastIndex && wi == line.lastIndex
                val color = if (isLast && hs.accent != null) hs.accent else hs.color
                val n = (chars - shown).coerceIn(0, w.length)
                if (n > 0) {
                    if (hs.strokePct > 0f) {
                        hookStroke.strokeWidth = size * hs.strokePct / 100f
                        hookStroke.color = withAlpha(hs.strokeColor, alpha)
                        canvas.drawText(w, 0, n, x, baseline, hookStroke)
                    }
                    if (hs.shadow && hs.shape == com.soundless.app.core.HookShape.None) hookFill.setShadowLayer(size * 0.14f, 0f, size * 0.05f, withAlpha(0xB3000000.toInt(), alpha))
                    else hookFill.clearShadowLayer()
                    hookFill.color = withAlpha(color, alpha)
                    canvas.drawText(w, 0, n, x, baseline, hookFill)
                }
                shown += w.length + 1
                x += hookFill.measureText(w) + space
            }
            y += lineH
        }
        hookFill.clearShadowLayer()
        canvas.restoreToCount(save)
    }

    private val transFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val transStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }

    /** Linha traduzida (modo bilíngue): menor, embaixo do bloco (ou em cima, se não couber). */
    private fun drawTranslation(canvas: Canvas, width: Int, height: Int, doc: SubtitleDoc, text: String, blockTop: Float?, blockBottom: Float?) {
        val st = doc.style
        val size = st.sizePct / 100f * height * 0.62f
        transFill.typeface = fonts.typeface(st.fontId)
        transFill.textSize = size
        transStroke.typeface = transFill.typeface
        transStroke.textSize = size
        // quebra em até 2 linhas
        val maxW = width * 0.86f
        val words = text.split(' ').filter { it.isNotBlank() }
        val lines = mutableListOf<String>()
        var cur = ""
        for (w in words) {
            val c = if (cur.isEmpty()) w else "$cur $w"
            if (cur.isNotEmpty() && transFill.measureText(c) > maxW) { lines += cur; cur = w } else cur = c
        }
        if (cur.isNotEmpty()) lines += cur
        val fm = transFill.fontMetrics
        val lh = (-fm.ascent + fm.descent) * 1.05f
        val total = lh * lines.size
        val defaultY = st.positionY * height
        var top = (blockBottom ?: defaultY) + size * 0.4f
        if (top + total > height * 0.97f) top = (blockTop ?: defaultY) - size * 0.4f - total
        top = top.coerceIn(height * 0.02f, height * 0.98f - total)
        lines.forEachIndexed { i, l ->
            val baseline = top + i * lh - fm.ascent
            transStroke.strokeWidth = size * 0.16f
            transStroke.color = 0xE6000000.toInt()
            canvas.drawText(l, width / 2f, baseline, transStroke)
            transFill.color = 0xF2FFFFFF.toInt()
            canvas.drawText(l, width / 2f, baseline, transFill)
        }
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
            // sobre a faixa do marca-texto, texto escuro ou claro conforme a cor da faixa
            it.anim == SubAnimation.Highlighter && it.spoken -> if (luminance(st.activeColor) > 0.55f) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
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
        val onBand = it.anim == SubAnimation.Highlighter && it.spoken
        if (strokeW > 0f && boxColor == null && !onBand) {
            configure(stroke, fontId, it.size, ws.bold == true, ws.italic == true, st.letterSpacing)
            stroke.strokeWidth = strokeW * (it.size / base)
            stroke.color = withAlpha(st.strokeColor, a)
            if (st.shadow && !st.glow) stroke.setShadowLayer(base * 0.12f, 0f, base * 0.06f, withAlpha(0x99000000.toInt(), a)) else stroke.clearShadowLayer()
            canvas.drawText(it.text, 0, n, x, baseline, stroke)
        }
        when {
            st.glow -> fill.setShadowLayer(it.size * 0.32f, 0f, 0f, withAlpha(color, a * 0.95f))
            st.shadow && boxColor == null && strokeW <= 0f && !onBand -> fill.setShadowLayer(base * 0.14f, 0f, base * 0.05f, withAlpha(0xB3000000.toInt(), a))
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

    private fun luminance(c: Int): Float {
        val r = ((c shr 16) and 0xFF) / 255f
        val g = ((c shr 8) and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        return 0.299f * r + 0.587f * g + 0.114f * b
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
