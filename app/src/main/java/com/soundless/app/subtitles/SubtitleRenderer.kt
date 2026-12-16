package com.soundless.app.subtitles

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import com.soundless.app.core.Cue
import com.soundless.app.core.Keywords
import com.soundless.app.core.SubAnimation
import com.soundless.app.core.SubBox
import com.soundless.app.core.SubTransition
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
    ) {
        var alpha = 1f
        var dx = 0f
        var dy = 0f
        var scale = 1f
        var sx = 1f
        var sy = 1f
        var rotation = 0f
        var pivotTop = false
        var rotX = 0f
        var rotY = 0f
        var chars: Int? = null
        var glitch = 0f
        var blur = 0f
        var wipe = 1f
        var mask = false
        /** Preenchimento com a cor de destaque (0..1), -1 = sem. */
        var fill = -1f
        var glow = 0f
        /** Letras já resolvidas no "embaralhar" (-1 = palavra normal). */
        var scramble = -1
        /** 0 palavra inteira, 1 cascata, 2 letras pop, 3 espaçar, 4 virar, 5 bater, 6 onda, 7 montar, 8 voar. */
        var charMode = 0
        /** Partir: quanto as duas metades já se encaixaram (0..1), -1 = sem. */
        var split = -1f
    }

    /** Transformação do bloco inteiro durante a transição de entrada/saída. */
    private class BlockFx {
        var alpha = 1f
        var dx = 0f
        var dy = 0f
        var sx = 1f
        var sy = 1f
        var rot = 0f
        var pivotTop = false
        var rotX = 0f
        var rotY = 0f
        var wipe = 1f
        /** Máscara: quanto falta subir (0..1), -1 = sem máscara. */
        var rise = -1f
        var blur = 0f
        var glitch = 0f
        /** Saída palavra a palavra: quanto do bloco ainda resta (1..0), -1 = sem. */
        var exitP = -1f
    }

    private val noFx = BlockFx()
    private val camera = android.graphics.Camera()
    private val camMatrix = Matrix()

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
        doc0: SubtitleDoc,
        cues: List<Cue>,
        timeMs: Long,
        selected: Int? = null,
        outputMs: Long? = null,
        /** Recorte da pessoa: o que estiver marcado "atrás da pessoa" some onde ela está. */
        behind: com.soundless.app.media.BehindMask? = null,
        /** Edição pausada: entre legendas (e no fim do vídeo) mantém a última à vista para tocar e mover. */
        hold: Boolean = false,
        /** Movimento do cenário (frações do quadro) num instante do original; para a Parede 3D. */
        scene: ((Long, FloatArray) -> Boolean)? = null,
    ): List<WordBox> {
        // palavras de destaque com o visual do modelo/tema escolhido
        val doc = com.soundless.app.core.TogetherTiming.resolve(com.soundless.app.core.Accents.resolve(doc0))
        holdNow = hold
        sceneNow = scene
        val hookBehind = behind != null && doc.hook?.behind == true
        val subsBehind = behind != null && doc.anyBehind
        if (hookBehind || subsBehind) {
            // camada própria: desenha o que vai atrás e apaga onde a pessoa está
            val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            if (hookBehind) doc.hook?.let { h -> if (h.visible) drawHook(canvas, width, height, h, outputMs ?: timeMs) }
            val back = if (subsBehind) drawCue(canvas, width, height, doc, cues, timeMs, selected, layer = LAYER_BEHIND) else emptyList()
            canvas.drawBitmap(behind!!.bitmap, behind.matrix, maskPaint)
            canvas.restoreToCount(layer)
            if (!hookBehind) doc.hook?.let { h -> if (h.visible) drawHook(canvas, width, height, h, outputMs ?: timeMs) }
            // por cima: as palavras que ficam na frente (e a tradução)
            val front = drawCue(canvas, width, height, doc, cues, timeMs, selected, layer = if (subsBehind) LAYER_FRONT else LAYER_ALL)
            return if (subsBehind) (front + back).distinctBy { it.index } else front
        }
        doc.hook?.let { h -> if (h.visible) drawHook(canvas, width, height, h, outputMs ?: timeMs) }
        return drawCue(canvas, width, height, doc, cues, timeMs, selected)
    }

    @Volatile private var holdNow = false
    @Volatile private var sceneNow: ((Long, FloatArray) -> Boolean)? = null
    private val sA = FloatArray(2)
    private val sB = FloatArray(2)

    private val maskPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
    }

    /** Legenda do instante (com transição de entrada/saída) e a linha da tradução. */
    private fun drawCue(canvas: Canvas, width: Int, height: Int, doc: SubtitleDoc, cues: List<Cue>, timeMs: Long, selected: Int?, layer: Int = LAYER_ALL): List<WordBox> {
        var ci = cues.indexOfFirst { timeMs >= it.startMs && timeMs < it.endMs }
        var fx = noFx
        if (ci >= 0) {
            val c = cues[ci]
            val tr = doc.cueTransIn(c, ci)
            if (tr != SubTransition.None) {
                val dur = min(transDur(doc, tr, true), max(90f, (c.endMs - c.startMs) * 0.7f))
                val p = (timeMs - c.startMs) / dur
                if (p < 1f) fx = blockFx(tr, p, true, width, height, timeMs)
            }
            // saída no fim do bloco: as legendas ficam coladas (uma termina quando a outra
            // começa), então a saída acontece nos últimos instantes, depois da última palavra
            // se há pausa antes da próxima, a saída acontece DEPOIS do fim (abaixo) — uma vez só
            val gapAfter = (cues.getOrNull(ci + 1)?.startMs ?: Long.MAX_VALUE) - c.endMs
            if (fx === noFx && gapAfter < 80) {
                val out = doc.cueTransOut(c, ci)
                if (out != SubTransition.None) {
                    val lastEnd = doc.words[c.wordIdx.last()].endMs
                    val outDur = minOf(transDur(doc, out, false), max(160f, (c.endMs - lastEnd).toFloat()), (c.endMs - c.startMs) * 0.35f)
                    val left = (c.endMs - timeMs).toFloat()
                    if (outDur >= 60f && left < outDur) fx = exitFx(doc, out, left / outDur, width, height, timeMs)
                }
            }
        } else if (holdNow) {
            // pausado editando: a última legenda continua visível (inclusive no fim do vídeo)
            ci = cues.indexOfLast { it.startMs <= timeMs }
        } else {
            // saída: o bloco que acabou de terminar sai animado enquanto o próximo não começa
            val pi = cues.indexOfLast { it.endMs <= timeMs }
            if (pi >= 0) {
                val c = cues[pi]
                val tr = doc.cueTransOut(c, pi)
                if (tr != SubTransition.None) {
                    val next = cues.getOrNull(pi + 1)?.startMs ?: Long.MAX_VALUE
                    val tail = min(transDur(doc, tr, false).toLong(), next - c.endMs)
                    if (tail >= 80 && timeMs < c.endMs + tail) {
                        ci = pi
                        fx = exitFx(doc, tr, 1f - (timeMs - c.endMs) / tail.toFloat(), width, height, timeMs)
                    }
                }
            }
        }
        val cue = cues.getOrNull(ci)
        var bottom: Float? = null
        var blockTop: Float? = null
        // profundidade 3D própria desta legenda (se tiver)
        val bdoc = cue?.let { c -> doc.words[c.wordIdx.first()].depth?.let { d -> doc.copy(style = doc.style.copy(depthPct = d)) } } ?: doc
        val boxes = if (cue != null) drawBlock(canvas, width, height, bdoc, cues, cue, ci, fx, timeMs, selected, layer) { t, b -> blockTop = t; bottom = b } else emptyList()
        if (layer != LAYER_BEHIND) cue?.let { doc.translationIndexFor(it) }?.let { i -> drawTranslation(canvas, width, height, doc, doc.translation[i].text, blockTop, bottom) }
        return boxes
    }

    private fun drawBlock(
        canvas: Canvas,
        width: Int,
        height: Int,
        doc: SubtitleDoc,
        cues: List<Cue>,
        cue: Cue,
        ci: Int,
        fx: BlockFx,
        timeMs: Long,
        selected: Int?,
        layer: Int,
        onBounds: (Float, Float) -> Unit,
    ): List<WordBox> {
        val st = doc.style
        val base = st.sizePct / 100f * height
        val maxW = width * 0.88f
        val keys = keywords(doc, cues)
        // o destaque entra um pouco antes do som: na tela, parece exatamente no tempo
        val t = timeMs + SubtitleDoc.WORD_LEAD_MS

        val cueAnim = doc.cueWordAnim(cue, ci)
        val items = cue.wordIdx.mapIndexed { pos, i -> measure(doc, i, pos, t, timeMs, base, i in keys, cueAnim) }
        // prévia apagada ("Aparição") nunca adianta a fala: depois de uma palavra que ainda
        // está escondida (ex.: o destaque que só surge ao ser dito), o resto também espera
        run {
            var blocked = false
            for (it in items) {
                if (blocked && !it.spoken) it.alpha = 0f
                if (!it.visible) blocked = true
            }
        }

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

        // escalonado: linhas encavaladas, puxadas alternadamente para os lados
        val stagger = st.stagger && lines.size > 1
        val lineGap = if (stagger) -base * 0.22f else base * 0.10f
        val overlap = st.overlapPct / 100f
        val shiftX = if (stagger) min(base * 1.1f, width * 0.08f) else 0f
        val lineWidths = lines.map { l -> l.sumOf { it.width.toDouble() }.toFloat() + space * (l.size - 1) }
        // emojis ficam acima da palavra: a linha ganha altura extra
        val emojiExtra = lines.map { l -> l.filter { it.word.emoji != null }.maxOfOrNull { it.size * 1.05f } ?: 0f }
        val lineHeights = lines.mapIndexed { li, l -> l.maxOf { it.ascent + it.descent } + emojiExtra[li] }
        // espaço entre cada linha e a anterior; no letreiro, as linhas se sobrepõem
        val gaps = FloatArray(lines.size) { li ->
            if (li == 0) 0f else if (overlap > 0f) {
                // a altura da linha inclui folga da fonte em cima e embaixo: entra também uma parte
                // da linha maior, para a frase de fato invadir a letra do destaque
                val a = lineHeights[li - 1] - emojiExtra[li - 1]; val b = lineHeights[li] - emojiExtra[li]
                -(overlap * min(a, b) + overlap * 0.32f * max(a, b))
            } else lineGap
        }
        val totalH = lineHeights.sum() + gaps.sum()
        val blockW = lineWidths.max()
        val (px, py) = doc.cuePosition(cue)
        val align = doc.cueAlign(cue)
        val rot = doc.cueRotation(cue)

        // Cabe na tela: se o bloco (já inclinado) passa da área segura, encolhe tudo junto.
        // Assim palavras gigantes do modo dinâmico nunca saem cortadas.
        val rad = Math.toRadians(rot.toDouble())
        val cosA = kotlin.math.abs(kotlin.math.cos(rad)).toFloat()
        val sinA = kotlin.math.abs(kotlin.math.sin(rad)).toFloat()
        var effW = (blockW + 2 * shiftX) * cosA + totalH * sinA
        var effH = blockW * sinA + totalH * cosA
        // Parede 3D: a perspectiva aumenta o lado mais perto da câmera. Conta isso no "cabe na tela",
        // senão o bloco desenhado fica mais largo que a tela e não dá mais para arrastá-lo.
        if (st.wall3d) {
            val m = Matrix()
            wall3dMatrix(9f, st.wallAngle, 0f, 0f, max(blockW, totalH), m)
            val r = RectF(-blockW / 2f - shiftX, -totalH / 2f, blockW / 2f + shiftX, totalH / 2f)
            m.mapRect(r)
            effW *= (r.width() / (blockW + 2 * shiftX).coerceAtLeast(1f)).coerceAtLeast(1f)
            effH *= (r.height() / totalH.coerceAtLeast(1f)).coerceAtLeast(1f)
        }
        val safeW = width * 0.92f
        val safeH = height * 0.90f
        val fit = min(1f, min(safeW / effW.coerceAtLeast(1f), safeH / effH.coerceAtLeast(1f)))

        // posição: centro pedido, mas o retângulo final (encolhido e inclinado) fica dentro da tela
        val halfW = effW * fit / 2f
        val halfH = effH * fit / 2f
        val marginX = width * 0.04f
        val marginY = height * 0.03f
        // Parede 3D: a legenda anda com o cenário desde que apareceu. A trava na tela vale para onde
        // ela é DESENHADA (posição pedida + o quanto o cenário andou). Antes a trava era na posição
        // pedida e o deslocamento vinha depois: com a câmera andando, a legenda ficava presa num
        // canto e não ia para onde o dedo mandava.
        var scX = 0f; var scY = 0f
        if (st.wall3d) {
            val sc = sceneNow
            if (sc != null && sc(timeMs, sA) && sc(cue.startMs, sB)) {
                scX = (sA[0] - sB[0]) * width; scY = (sA[1] - sB[1]) * height
            }
        }
        // Parede 3D: a legenda fica presa a um ponto do cenário e PODE sair da tela quando a câmera
        // vira (volta quando a câmera volta). Sem 3D, continua sempre inteira dentro da tela.
        val cx = if (st.wall3d) px * width + scX
            else (px * width).coerceIn(marginX + halfW, max(marginX + halfW, width - marginX - halfW))
        val cy = if (st.wall3d) py * height + scY
            else (py * height).coerceIn(marginY + halfH, max(marginY + halfH, height - marginY - halfH))
        val blockLeft = cx - blockW / 2f
        var top = cy - totalH / 2f

        // Parede 3D: a legenda anda com o cenário desde que apareceu e fica em perspectiva.
        // Essa transformação entra também no mapa para a tela: senão a seleção e o toque
        // ficam no lugar "reto" enquanto a legenda aparece em outro (seleção fora do esquadro).
        val wallM = Matrix()
        if (st.wall3d) {
            wall3dMatrix(9f, st.wallAngle, cx, cy, max(blockW, totalH), wallM)
        }
        val save = canvas.save()
        if (rot != 0f) canvas.rotate(rot, cx, cy)
        if (fit < 1f) canvas.scale(fit, fit, cx, cy)
        if (st.wall3d) canvas.concat(wallM)
        val toScreen = Matrix(wallM).apply {
            if (fit < 1f) postScale(fit, fit, cx, cy)
            if (rot != 0f) postRotate(rot, cx, cy)
        }

        // transição do bloco (entrada/saída)
        if (fx !== noFx) {
            if (fx.rise >= 0f) {
                canvas.clipRect(cx - width.toFloat(), cy - height.toFloat(), cx + width.toFloat(), cy + totalH / 2f + base * 0.35f)
                canvas.translate(0f, fx.rise * (totalH + base * 0.6f))
            }
            if (fx.wipe < 1f) {
                val pad = base * 0.8f
                canvas.clipRect(blockLeft - pad, top - totalH, blockLeft - pad + (blockW + 2 * pad) * fx.wipe, top + totalH * 2f)
            }
            canvas.translate(fx.dx, fx.dy)
            if (fx.rot != 0f) canvas.rotate(fx.rot, cx, if (fx.pivotTop) cy - totalH / 2f else cy)
            if (fx.sx != 1f || fx.sy != 1f) canvas.scale(fx.sx, fx.sy, cx, cy)
            if (fx.rotX != 0f || fx.rotY != 0f) apply3d(canvas, fx.rotX, fx.rotY, cx, cy, max(blockW, totalH))
        }

        val boxes = mutableListOf<WordBox>()
        val strokeW = base * st.strokePct / 100f
        // topo de cada linha; no letreiro, as linhas com destaque vão primeiro (ficam atrás)
        val tops = FloatArray(lines.size)
        run { var tt = top; for (li in lines.indices) { tt += gaps[li]; tops[li] = tt; tt += lineHeights[li] } }
        val order = if (overlap > 0f) lines.indices.sortedBy { li -> if (lines[li].any { com.soundless.app.core.DynamicLayout.isAccent(it.word) }) 0 else 1 }
            else lines.indices.toList()
        for (li in order) {
            val line = lines[li]
            val lw = lineWidths[li]
            val lineTop = tops[li] + emojiExtra[li]
            val asc = line.maxOf { it.ascent }
            val baseline = lineTop + asc
            var x = when (align) {
                0 -> blockLeft
                2 -> blockLeft + blockW - lw
                else -> blockLeft + (blockW - lw) / 2f
            } + if (stagger) (if (li % 2 == 0) -shiftX else shiftX) else 0f
            // posição e deslocamento de cada palavra da linha (antes de desenhar a faixa)
            val xs = FloatArray(line.size)
            val offs = arrayOfNulls<FloatArray>(line.size)
            run {
                var xx = x
                line.forEachIndexed { k, it ->
                    xs[k] = xx
                    xx += it.width + space
                    val ws = it.word.style
                    if (ws.dx != null || ws.dy != null) {
                        val v = floatArrayOf((ws.dx ?: 0f) * width, (ws.dy ?: 0f) * height)
                        val inv = Matrix(); toScreen.invert(inv); inv.mapVectors(v); offs[k] = v
                    }
                }
            }
            // faixa/pílula: só atrás das palavras que JÁ APARECERAM, na mesma camada delas;
            // palavra movida ganha a própria faixa no lugar novo
            if (st.box == SubBox.Line || st.box == SubBox.Pill) {
                val pad = base * if (st.box == SubBox.Pill) 0.42f else 0.28f
                val lh = lineHeights[li] - emojiExtra[li]
                boxPaint.color = withAlpha(st.boxColor, fx.alpha)
                fun inLayer(it: Item) = layer == LAYER_ALL || (layer == LAYER_BEHIND) == (it.word.style.behind ?: st.behind)
                // palavra de destaque (fonte própria, grande) não ganha faixa: fica limpa como no modo dinâmico
                fun boxed(it: Item) = !com.soundless.app.core.DynamicLayout.isAccent(it.word)
                val stay = line.indices.filter { k -> offs[k] == null && line[k].visible && inLayer(line[k]) && boxed(line[k]) }
                if (stay.isNotEmpty()) {
                    val l = xs[stay.first()]
                    val r0 = xs[stay.last()] + line[stay.last()].width
                    val r = RectF(l - pad, lineTop - pad * 0.45f, r0 + pad, lineTop + lh + pad * 0.45f)
                    val radius = if (st.box == SubBox.Pill) r.height() / 2f else base * 0.2f
                    canvas.drawRoundRect(r, radius, radius, boxPaint)
                }
                line.indices.filter { k -> offs[k] != null && line[k].visible && inLayer(line[k]) && boxed(line[k]) }.forEach { k ->
                    val o = offs[k]!!
                    val r = RectF(xs[k] - pad + o[0], lineTop - pad * 0.45f + o[1], xs[k] + line[k].width + pad + o[0], lineTop + lh + pad * 0.45f + o[1])
                    val radius = if (st.box == SubBox.Pill) r.height() / 2f else base * 0.2f
                    canvas.drawRoundRect(r, radius, radius, boxPaint)
                }
            }
            for ((k, it) in line.withIndex()) {
                val ws = it.word.style
                x = xs[k]
                val off = offs[k]
                val rect = RectF(x, baseline - it.ascent, x + it.width, baseline + it.descent)
                if (off != null) rect.offset(off[0], off[1])
                val screen = RectF(rect).also { r -> toScreen.mapRect(r) }
                boxes += WordBox(it.index, screen)
                val wordBehind = ws.behind ?: st.behind
                val here = layer == LAYER_ALL || (layer == LAYER_BEHIND) == wordBehind
                if (here) {
                    val wx = x + (off?.get(0) ?: 0f)
                    val wb = baseline + (off?.get(1) ?: 0f)
                    if (it.visible) {
                        if (fx.exitP >= 0f) {
                            // saída coreografada: as palavras caem e somem uma depois da outra
                            val g = it.pos.toFloat() / max(1, items.size - 1)
                            val o = 1f - fx.exitP
                            val u = ((o * 1.7f - g * 0.7f)).coerceIn(0f, 1f)
                            val e2 = u * u
                            val wfx = BlockFx().also { f -> f.alpha = 1f - u; f.blur = u * 0.6f }
                            val s5 = canvas.save()
                            val side = if (it.pos % 2 == 0) -1f else 1f
                            when (st.exitStyle) {
                                2 -> { canvas.translate(0f, -e2 * base * 2.4f); canvas.scale(1f + 0.25f * u, 1f + 0.25f * u, rect.centerX(), rect.centerY()) }
                                3 -> { val sc = 1f - u; canvas.scale(sc, sc, rect.centerX(), rect.centerY()); canvas.rotate(side * u * 40f, rect.centerX(), rect.centerY()); wfx.blur = 0f }
                                4 -> { wfx.blur = u; canvas.scale(1f + 0.18f * u, 1f + 0.18f * u, rect.centerX(), rect.centerY()) }
                                5 -> { canvas.translate(-e2 * width * 0.7f, 0f); wfx.blur = u * 0.4f }
                                6 -> {
                                    val g2 = it.pos - (items.size - 1) / 2f
                                    canvas.translate(g2 * e2 * base * 1.4f, -e2 * base * (0.6f + hash(it.pos * 13L) * 1.6f))
                                    canvas.rotate(side * e2 * 70f, rect.centerX(), rect.centerY())
                                }
                                else -> {
                                    canvas.translate(0f, e2 * base * 1.6f)
                                    canvas.rotate(side * e2 * 14f, rect.centerX(), rect.centerY())
                                }
                            }
                            drawWord(canvas, it, wx, wb, rect, doc, strokeW, base, timeMs, wfx)
                            canvas.restoreToCount(s5)
                        } else drawWord(canvas, it, wx, wb, rect, doc, strokeW, base, timeMs, fx)
                    }
                    it.word.emoji?.let { e -> if (it.visible || it.spoken) drawEmoji(canvas, e, rect, it, fx.alpha) }
                }
                if (selected == it.index && layer != LAYER_BEHIND) {
                    selPaint.color = 0xFFF2B84B.toInt()
                    selPaint.strokeWidth = max(2f, base * 0.05f)
                    selPaint.pathEffect = DashPathEffect(floatArrayOf(base * 0.18f, base * 0.12f), 0f)
                    val p = base * 0.12f
                    canvas.drawRoundRect(RectF(rect.left - p, rect.top - p * 0.5f, rect.right + p, rect.bottom + p * 0.5f), p, p, selPaint)
                }
            }
        }
        canvas.restoreToCount(save)
        onBounds(cy - halfH, cy + halfH)
        return boxes
    }

    private val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    /** Emoji acima da palavra: entra com um "pop" quando a palavra é dita. */
    private fun drawEmoji(canvas: Canvas, emoji: String, rect: RectF, it: Item, blockAlpha: Float) {
        if (!it.spoken) return
        val k = (it.since / 260f).coerceIn(0f, 1f)
        val s = backOut(k).coerceAtLeast(0f)
        if (s <= 0.01f) return
        emojiPaint.textSize = it.size * 0.95f
        emojiPaint.alpha = (255 * min(1f, k * 3f) * blockAlpha.coerceIn(0f, 1f)).toInt()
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
    /**
     * Título (gancho): aparece em [HookTitle.startMs], fica [HookTitle.durationMs] e sai com a
     * animação escolhida. Pode ter uma imagem (logo em PNG) — sozinha ou com o texto embaixo.
     */
    fun drawHook(canvas: Canvas, width: Int, height: Int, hook: com.soundless.app.core.HookTitle, outputMs: Long) {
        val t = (outputMs - hook.startMs).toFloat()
        val dur = hook.durationMs.toFloat().coerceAtLeast(400f)
        if (t < 0f || t > dur) return
        val inLen = min(420f, dur * 0.35f)
        val outLen = if (hook.outAnim == com.soundless.app.core.HookOut.Cut) 0f else min(380f, dur * 0.3f)
        val e = (t / inLen).coerceIn(0f, 1f)
        val o = if (outLen <= 0f) 0f else ((t - (dur - outLen)) / outLen).coerceIn(0f, 1f)
        val oe = o * o * o
        var alpha = 1f; var sc = 1f; var dx = 0f; var dy = 0f; var rot = 0f
        when (hook.inAnim) {
            com.soundless.app.core.HookIn.Style -> Unit
            com.soundless.app.core.HookIn.Fade -> alpha *= cubicOut(e)
            com.soundless.app.core.HookIn.Pop -> { sc *= 0.5f + 0.5f * backOut(e); alpha *= min(1f, e * 3f) }
            com.soundless.app.core.HookIn.ZoomIn -> { sc *= 1f + 0.9f * (1f - cubicOut(e)); alpha *= cubicOut(e) }
            com.soundless.app.core.HookIn.SlideLeft -> { dx -= (1f - cubicOut(e)) * width * 0.7f; alpha *= min(1f, e * 2.5f) }
            com.soundless.app.core.HookIn.SlideRight -> { dx += (1f - cubicOut(e)) * width * 0.7f; alpha *= min(1f, e * 2.5f) }
            com.soundless.app.core.HookIn.Rise -> { dy += (1f - cubicOut(e)) * height * 0.08f; alpha *= cubicOut(e) }
            com.soundless.app.core.HookIn.Drop -> { val k = (t / (inLen * 1.4f)).coerceIn(0f, 1f); dy -= (1f - bounceOut(k)) * height * 0.15f; alpha *= min(1f, k * 4f) }
            com.soundless.app.core.HookIn.Spin -> { rot -= (1f - cubicOut(e)) * 200f; sc *= 0.3f + 0.7f * cubicOut(e); alpha *= min(1f, e * 2f) }
        }
        when (hook.outAnim) {
            com.soundless.app.core.HookOut.Fade -> alpha *= 1f - o
            com.soundless.app.core.HookOut.Shrink -> { sc *= 1f - 0.8f * oe; alpha *= 1f - o * o }
            com.soundless.app.core.HookOut.Grow -> { sc *= 1f + 0.6f * oe; alpha *= 1f - o }
            com.soundless.app.core.HookOut.SlideLeft -> { dx -= oe * width * 0.8f; alpha *= 1f - o * o }
            com.soundless.app.core.HookOut.SlideRight -> { dx += oe * width * 0.8f; alpha *= 1f - o * o }
            com.soundless.app.core.HookOut.Up -> { dy -= oe * height * 0.1f; alpha *= 1f - o }
            com.soundless.app.core.HookOut.Down -> { dy += oe * height * 0.1f; alpha *= 1f - o }
            com.soundless.app.core.HookOut.Cut -> Unit
        }
        if (alpha <= 0.01f) return
        // com outra entrada escolhida, a animação própria do estilo já começa pronta
        val tStyle = if (hook.inAnim == com.soundless.app.core.HookIn.Style) t else 100_000f
        val cx = width / 2f
        val cy0 = hook.positionY * height
        val save = canvas.save()
        canvas.translate(dx, dy)
        if (rot != 0f) canvas.rotate(rot, cx, cy0)
        if (sc != 1f) canvas.scale(sc, sc, cx, cy0)
        val img = hook.image?.let { logo(it) }
        if (img == null) {
            drawHookText(canvas, width, height, hook, tStyle, alpha, null)
        } else {
            val iw = width * hook.imageScale.coerceIn(0.08f, 1f)
            val ih = iw * img.height / img.width.coerceAtLeast(1)
            val icy = cy0.coerceIn(ih / 2f + height * 0.02f, height - ih / 2f - height * 0.02f)
            val r = RectF(cx - iw / 2f, icy - ih / 2f, cx + iw / 2f, icy + ih / 2f)
            val ks = canvas.save()
            if (hook.inAnim == com.soundless.app.core.HookIn.Style) {
                val k = (t / 300f).coerceIn(0f, 1f)
                val s2 = 0.6f + 0.4f * backOut(k)
                canvas.scale(s2, s2, cx, icy)
                logoPaint.alpha = (255 * alpha * min(1f, k * 3f)).toInt()
            } else logoPaint.alpha = (255 * alpha).toInt()
            canvas.drawBitmap(img, null, r, logoPaint)
            canvas.restoreToCount(ks)
            if (hook.text.isNotBlank()) drawHookText(canvas, width, height, hook, tStyle, alpha, r.bottom + height * 0.015f)
        }
        canvas.restoreToCount(save)
    }

    private val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var logoPath: String? = null
    private var logoBmp: android.graphics.Bitmap? = null

    /** Logo do título (decodificada uma vez, no máximo 1024 px). */
    @Synchronized
    private fun logo(path: String): android.graphics.Bitmap? {
        if (path == logoPath) return logoBmp
        logoPath = path
        logoBmp = runCatching {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(path, o)
            var sample = 1
            while (max(o.outWidth, o.outHeight) / sample > 1024) sample *= 2
            android.graphics.BitmapFactory.decodeFile(path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
        return logoBmp
    }

    /** Texto do título; [top] = topo do bloco (quando há logo em cima), senão centrado na altura escolhida. */
    private fun drawHookText(canvas: Canvas, width: Int, height: Int, hook: com.soundless.app.core.HookTitle, t: Float, alphaMul: Float, top: Float?) {
        if (hook.text.isBlank()) return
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

        val e = (t / 260f).coerceIn(0f, 1f)
        var alpha = alphaMul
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
            // máquina de escrever: ritmo constante de digitação (um pouco irregular, como de verdade)
            com.soundless.app.core.HookAnim.Typewriter -> {
                var acc = 0f; var n = 0
                while (n < text.length && acc + 55f + 40f * hash(n.toLong() + 11) <= t) { acc += 55f + 40f * hash(n.toLong() + 11); n++ }
                chars = n
            }
            com.soundless.app.core.HookAnim.OldTv -> {
                // liga com chiado nos primeiros 650 ms; depois, falhas raras
                val b = (t / 45f).toLong()
                if (t < 650f) {
                    val k = t / 650f
                    alpha *= if (hash(b) < 0.35f * (1f - k)) 0.15f else 0.55f + 0.45f * k
                    dx = (hash(b + 3) - 0.5f) * size * 0.35f * (1f - k)
                } else if (hash(b + 101) < 0.025f) alpha *= 0.4f
            }
            com.soundless.app.core.HookAnim.Letters -> Unit
            com.soundless.app.core.HookAnim.Spin -> Unit
        }
        if (alpha <= 0.01f) return
        if (hs.arc != 0f || hs.rainbow || hs.anim == com.soundless.app.core.HookAnim.Letters || hs.anim == com.soundless.app.core.HookAnim.Spin) {
            drawHookChars(canvas, width, height, hook, hs, text, lines.map { it.joinToString(" ") }, size, t, alpha, top)
            return
        }
        val cx = width / 2f + dx
        val cy = (if (top != null) top + totalH * fit / 2f else (hook.positionY * height).coerceIn(totalH * fit / 2 + height * 0.03f, height - totalH * fit / 2 - height * 0.03f)) + dy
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
                    if (hs.anim == com.soundless.app.core.HookAnim.OldTv && t < 650f) {
                        // cores separadas da TV ligando
                        val off = size * 0.07f * (1f - t / 650f)
                        hookFill.clearShadowLayer()
                        hookFill.color = withAlpha(0xFF00E5FF.toInt(), alpha * 0.7f); canvas.drawText(w, 0, n, x - off, baseline, hookFill)
                        hookFill.color = withAlpha(0xFFFF2BD6.toInt(), alpha * 0.7f); canvas.drawText(w, 0, n, x + off, baseline, hookFill)
                    }
                    if (hs.glow) {
                        hookFill.color = withAlpha(color, alpha * 0.9f)
                        hookFill.setShadowLayer(size * 0.6f, 0f, 0f, withAlpha(color, alpha * 0.75f))
                        canvas.drawText(w, 0, n, x, baseline, hookFill)
                        hookFill.setShadowLayer(size * 0.18f, 0f, 0f, withAlpha(color, alpha))
                    } else if (hs.shadow && hs.shape == com.soundless.app.core.HookShape.None) hookFill.setShadowLayer(size * 0.14f, 0f, size * 0.05f, withAlpha(0xB3000000.toInt(), alpha))
                    else hookFill.clearShadowLayer()
                    hookFill.color = withAlpha(color, alpha)
                    canvas.drawText(w, 0, n, x, baseline, hookFill)
                }
                // cursor da máquina de escrever: pisca depois da última letra digitada
                if (hs.anim == com.soundless.app.core.HookAnim.Typewriter && chars in shown..(shown + w.length) &&
                    ((t / 420f).toInt() % 2 == 0 || chars < text.length)
                ) {
                    val cxp = x + hookFill.measureText(w, 0, (chars - shown).coerceIn(0, w.length)) + size * 0.04f
                    hookBg.color = withAlpha(color, alpha)
                    canvas.drawRect(cxp, baseline + fm.ascent * 0.8f, cxp + size * 0.07f, baseline + fm.descent * 0.4f, hookBg)
                }
                shown += w.length + 1
                x += hookFill.measureText(w) + space
            }
            y += lineH
        }
        hookFill.clearShadowLayer()
        canvas.restoreToCount(save)
    }


    /**
     * Título letra a letra: arco (cada letra girada ao longo de um círculo), arco-íris,
     * letras que sobem uma a uma e entrada girando.
     */
    private fun drawHookChars(
        canvas: Canvas, width: Int, height: Int, hook: com.soundless.app.core.HookTitle, hs: com.soundless.app.core.HookStyle,
        text: String, lines: List<String>, size: Float, t: Float, alpha0: Float, top: Float?,
    ) {
        val fm = hookFill.fontMetrics
        val lineH = (-fm.ascent + fm.descent) * 1.02f
        val arc = hs.arc != 0f
        val rows = if (arc) listOf(lines.joinToString(" ")) else lines
        val widths = rows.map { hookFill.measureText(it) }
        val arcRad = Math.toRadians(hs.arc.toDouble()).toFloat()
        val radius = if (arc) widths[0] / arcRad else 0f
        val blockW = if (arc) 2f * radius * sin(arcRad / 2f) else widths.max()
        val sag = if (arc) radius * (1f - kotlin.math.cos(arcRad / 2f)) else 0f
        val totalH = if (arc) lineH + sag else lineH * rows.size
        val fit = min(1f, width * 0.92f / blockW.coerceAtLeast(1f))
        val cx = width / 2f
        val cy = if (top != null) top + totalH * fit / 2f else (hook.positionY * height).coerceIn(totalH * fit / 2 + height * 0.03f, height - totalH * fit / 2 - height * 0.03f)
        val e = cubicOut((t / 520f).coerceIn(0f, 1f))
        val alpha = alpha0 * if (hs.anim == com.soundless.app.core.HookAnim.Spin) e else 1f
        val save = canvas.save()
        canvas.rotate(hs.rotation, cx, cy)
        if (hs.anim == com.soundless.app.core.HookAnim.Spin) {
            canvas.rotate(-(1f - e) * 35f, cx, cy)
            val sc = 0.75f + 0.25f * e
            canvas.scale(sc, sc, cx, cy)
        }
        canvas.scale(fit, fit, cx, cy)
        var idx = 0
        rows.forEachIndexed { li, row ->
            val rowTop = if (arc) cy - totalH / 2f else cy - totalH / 2f + li * lineH
            val baseline = rowTop - fm.ascent
            var x = -widths[li] / 2f
            for (ch in row) {
                val s = ch.toString()
                val cw = hookFill.measureText(s)
                if (ch != ' ') {
                    // letras: cada uma surge subindo, em sequência
                    var a = alpha
                    var dy = 0f
                    if (hs.anim == com.soundless.app.core.HookAnim.Letters) {
                        val k = ((t - idx * 45f) / 280f).coerceIn(0f, 1f)
                        a *= k; dy = (1f - backOut(k)) * size * 0.55f
                    }
                    if (a > 0.01f) {
                        val color = if (hs.rainbow) android.graphics.Color.HSVToColor(floatArrayOf(((idx * 26f + t * 0.09f) % 360f), 0.62f, 1f)) else hs.color
                        val ss = canvas.save()
                        if (arc) {
                            val th = (x + cw / 2f) / radius
                            val px = cx + radius * sin(th)
                            val py = baseline + radius * (1f - kotlin.math.cos(th))
                            canvas.rotate(Math.toDegrees(th.toDouble()).toFloat(), px, py - lineH * 0.35f)
                            drawHookGlyph(canvas, s, px - cw / 2f, py + dy, color, a, size, hs)
                        } else drawHookGlyph(canvas, s, cx + x, baseline + dy, color, a, size, hs)
                        canvas.restoreToCount(ss)
                    }
                }
                x += cw
                idx++
            }
        }
        hookFill.clearShadowLayer()
        canvas.restoreToCount(save)
    }

    private fun drawHookGlyph(canvas: Canvas, s: String, x: Float, y: Float, color: Int, a: Float, size: Float, hs: com.soundless.app.core.HookStyle) {
        if (hs.strokePct > 0f) {
            hookStroke.strokeWidth = size * hs.strokePct / 100f
            hookStroke.color = withAlpha(hs.strokeColor, a)
            canvas.drawText(s, x, y, hookStroke)
        }
        if (hs.glow) {
            hookFill.color = withAlpha(color, a * 0.9f)
            hookFill.setShadowLayer(size * 0.6f, 0f, 0f, withAlpha(color, a * 0.75f))
            canvas.drawText(s, x, y, hookFill)
            hookFill.setShadowLayer(size * 0.18f, 0f, 0f, withAlpha(color, a))
        } else if (hs.shadow) hookFill.setShadowLayer(size * 0.14f, 0f, size * 0.05f, withAlpha(0xB3000000.toInt(), a))
        else hookFill.clearShadowLayer()
        hookFill.color = withAlpha(color, a)
        canvas.drawText(s, x, y, hookFill)
    }

    private val transFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val deco = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val decoFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val decoPath = android.graphics.Path()
    private val decoSeg = android.graphics.Path()
    private val decoMeasure = android.graphics.PathMeasure()

    /**
     * Elemento gráfico do destaque que fica ATRÁS da palavra: barra (manchete), fita adesiva
     * (colagem) e pincelada. Cresce da esquerda para a direita quando a palavra é dita.
     */
    private fun drawDecoUnder(canvas: Canvas, kind: String, rect: RectF, size: Float, color: Int, a: Float, since: Float) {
        val k = cubicOut((since / 300f).coerceIn(0f, 1f))
        if (k <= 0f) return
        decoFill.color = withAlpha(color, a)
        decoFill.clearShadowLayer()
        when (kind) {
            "plate" -> {
                val px = size * 0.2f
                val l = rect.left - px
                val r = RectF(l, rect.top + size * 0.02f, l + (rect.width() + 2 * px) * k, rect.bottom - size * 0.04f)
                canvas.drawRect(r, decoFill)
            }
            "tape" -> {
                val px = size * 0.28f
                val l = rect.left - px
                val w = (rect.width() + 2 * px) * k
                val t = rect.top + size * 0.06f
                val b = rect.bottom - size * 0.02f
                val tooth = size * 0.07f
                decoPath.reset()
                decoPath.moveTo(l, t)
                decoPath.lineTo(l + w, t)
                // ponta rasgada à direita e à esquerda
                var y = t; var right = true
                while (y < b) { val ny = min(b, y + tooth * 1.6f); decoPath.lineTo(l + w + if (right) tooth else -tooth * 0.2f, (y + ny) / 2f); decoPath.lineTo(l + w, ny); y = ny; right = !right }
                decoPath.lineTo(l, b)
                y = b; right = true
                while (y > t) { val ny = max(t, y - tooth * 1.6f); decoPath.lineTo(l - if (right) tooth else -tooth * 0.2f, (y + ny) / 2f); decoPath.lineTo(l, ny); y = ny; right = !right }
                decoPath.close()
                val s2 = canvas.save()
                canvas.rotate(-2.5f, rect.centerX(), rect.centerY())
                decoFill.color = withAlpha(color, a * 0.92f)
                decoFill.setShadowLayer(size * 0.08f, 0f, size * 0.04f, withAlpha(0xFF000000.toInt(), a * 0.45f))
                canvas.drawPath(decoPath, decoFill)
                decoFill.clearShadowLayer()
                canvas.restoreToCount(s2)
            }
            "brush" -> {
                val y = rect.bottom - size * 0.16f
                val l = rect.left - size * 0.12f
                val w = (rect.width() + size * 0.24f) * k
                deco.strokeWidth = size * 0.26f
                deco.color = withAlpha(color, a * 0.95f)
                decoPath.reset()
                decoPath.moveTo(l, y + size * 0.03f)
                decoPath.quadTo(l + w * 0.5f, y - size * 0.07f, l + w, y)
                canvas.drawPath(decoPath, deco)
                // rastro mais fino no fim do traço, como pincel seco
                deco.strokeWidth = size * 0.1f
                deco.color = withAlpha(color, a * 0.55f)
                decoPath.reset()
                decoPath.moveTo(l + w * 0.1f, y + size * 0.14f)
                decoPath.lineTo(l + w * 0.92f, y + size * 0.1f)
                canvas.drawPath(decoPath, deco)
            }
            "bubble" -> {
                // balão de fala: cresce a partir do rabinho
                val sc = backOut((since / 300f).coerceIn(0f, 1f)).coerceAtLeast(0f)
                val p = size * 0.3f
                val r = RectF(rect.left - p, rect.top - p * 0.35f, rect.right + p, rect.bottom + p * 0.3f)
                val tx = r.left + r.width() * 0.22f
                val s2 = canvas.save()
                canvas.scale(sc, sc, tx, r.bottom + size * 0.35f)
                decoFill.setShadowLayer(size * 0.12f, 0f, size * 0.05f, withAlpha(0xFF000000.toInt(), a * 0.35f))
                decoPath.reset()
                decoPath.addRoundRect(r, r.height() * 0.42f, r.height() * 0.42f, android.graphics.Path.Direction.CW)
                decoPath.moveTo(tx - size * 0.18f, r.bottom - 2f)
                decoPath.lineTo(tx - size * 0.3f, r.bottom + size * 0.38f)
                decoPath.lineTo(tx + size * 0.22f, r.bottom - 2f)
                decoPath.close()
                canvas.drawPath(decoPath, decoFill)
                decoFill.clearShadowLayer()
                canvas.restoreToCount(s2)
            }
            "sticker" -> {
                // figurinha: placa branca torta com sombra dura
                val sc = backOut((since / 280f).coerceIn(0f, 1f)).coerceAtLeast(0f)
                val p = size * 0.22f
                val r = RectF(rect.left - p, rect.top, rect.right + p, rect.bottom)
                val s2 = canvas.save()
                canvas.rotate(-4f, r.centerX(), r.centerY())
                canvas.scale(sc, sc, r.centerX(), r.centerY())
                val sh = size * 0.1f
                decoFill.color = withAlpha(0xFF000000.toInt(), a * 0.85f)
                canvas.drawRoundRect(RectF(r.left + sh, r.top + sh, r.right + sh, r.bottom + sh), size * 0.14f, size * 0.14f, decoFill)
                decoFill.color = withAlpha(color, a)
                canvas.drawRoundRect(r, size * 0.14f, size * 0.14f, decoFill)
                canvas.restoreToCount(s2)
            }
            "brutal" -> {
                // bloco chapado com sombra preta deslocada (brutalista)
                val p = size * 0.2f
                val r = RectF(rect.left - p, rect.top + size * 0.02f, rect.left - p + (rect.width() + 2 * p) * k, rect.bottom - size * 0.02f)
                val sh = size * 0.13f * k
                decoFill.color = withAlpha(0xFF000000.toInt(), a)
                canvas.drawRect(RectF(r.left + sh, r.top + sh, r.right + sh, r.bottom + sh), decoFill)
                decoFill.color = withAlpha(color, a)
                canvas.drawRect(r, decoFill)
            }
            "ribbon" -> {
                // faixa inclinada que atravessa a tela inteira atrás da palavra
                val span = size * 9f
                val l = rect.centerX() - span
                val r = RectF(l, rect.top + size * 0.04f, l + span * 2f * k, rect.bottom - size * 0.02f)
                val s2 = canvas.save()
                canvas.rotate(-5f, rect.centerX(), rect.centerY())
                decoFill.setShadowLayer(size * 0.14f, 0f, size * 0.06f, withAlpha(0xFF000000.toInt(), a * 0.4f))
                canvas.drawRect(r, decoFill)
                decoFill.clearShadowLayer()
                canvas.restoreToCount(s2)
            }
            "marker" -> {
                // marca-texto inclinado, um pouco transparente, passado da esquerda para a direita
                val p = size * 0.16f
                val l = rect.left - p
                val w = (rect.width() + 2 * p) * k
                val t = rect.top + size * 0.24f
                val b = rect.bottom + size * 0.02f
                decoFill.color = withAlpha(color, a * 0.85f)
                decoPath.reset()
                decoPath.moveTo(l + size * 0.12f, t)
                decoPath.lineTo(l + w + size * 0.06f, t - size * 0.05f)
                decoPath.lineTo(l + w - size * 0.08f, b)
                decoPath.lineTo(l, b + size * 0.04f)
                decoPath.close()
                canvas.drawPath(decoPath, decoFill)
            }
            "burst" -> {
                // explosão de gibi atrás da palavra, girando devagar
                val sc = backOut((since / 300f).coerceIn(0f, 1f)).coerceAtLeast(0f)
                val cx = rect.centerX(); val cy = rect.centerY()
                val ro = max(rect.width() * 0.62f + size * 0.15f, rect.height() * 0.9f)
                val ri = ro * 0.76f
                val pts = 14
                val s2 = canvas.save()
                canvas.rotate(since / 90f, cx, cy)
                canvas.scale(sc, sc * min(0.78f, rect.height() * 0.82f / ro), cx, cy)
                decoPath.reset()
                for (q in 0 until pts * 2) {
                    val ang = PI * q / pts
                    val rr = if (q % 2 == 0) ro else ri
                    val px = cx + (kotlin.math.cos(ang) * rr).toFloat()
                    val py = cy + (sin(ang) * rr).toFloat()
                    if (q == 0) decoPath.moveTo(px, py) else decoPath.lineTo(px, py)
                }
                decoPath.close()
                deco.strokeWidth = size * 0.12f
                deco.color = withAlpha(0xFF111111.toInt(), a)
                canvas.drawPath(decoPath, deco)
                canvas.drawPath(decoPath, decoFill)
                canvas.restoreToCount(s2)
            }
            "spot" -> {
                // holofote: luz redonda e suave atrás da palavra
                val r = max(rect.width(), rect.height()) * (0.6f + 0.25f * k)
                decoFill.shader = android.graphics.RadialGradient(rect.centerX(), rect.centerY(), r,
                    intArrayOf(withAlpha(color, a * 0.7f * k), withAlpha(color, a * 0.25f * k), withAlpha(color, 0f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
                canvas.drawCircle(rect.centerX(), rect.centerY(), r, decoFill)
                decoFill.shader = null
            }
        }
    }

    /** Elemento gráfico POR CIMA da palavra: moldura que se desenha, carimbo, régua de cinema, cursor. */
    private fun drawDecoOver(canvas: Canvas, kind: String, rect: RectF, textRight: Float, size: Float, color: Int, a: Float, since: Float, timeMs: Long, glow: Boolean) {
        if (since < 0f) return
        deco.clearShadowLayer()
        if (glow) deco.setShadowLayer(size * 0.35f, 0f, 0f, withAlpha(color, a))
        when (kind) {
            "frame" -> {
                val k = cubicOut(((since - 60f) / 520f).coerceIn(0f, 1f))
                if (k <= 0f) return
                val p = size * 0.3f
                val r = RectF(rect.left - p, rect.top - p * 0.35f, rect.right + p, rect.bottom + p * 0.35f)
                decoPath.reset()
                decoPath.addRoundRect(r, size * 0.18f, size * 0.18f, android.graphics.Path.Direction.CW)
                decoMeasure.setPath(decoPath, false)
                decoSeg.reset()
                decoMeasure.getSegment(0f, decoMeasure.length * k, decoSeg, true)
                deco.strokeWidth = max(2f, size * 0.055f)
                deco.color = withAlpha(color, a)
                canvas.drawPath(decoSeg, deco)
            }
            "stamp" -> {
                val k = (since / 180f).coerceIn(0f, 1f)
                val sc = 1f + 0.5f * (1f - k) * (1f - k)
                val p = size * 0.22f
                val r = RectF(rect.left - p, rect.top - p * 0.2f, rect.right + p, rect.bottom + p * 0.2f)
                val s2 = canvas.save()
                canvas.rotate(-5f, r.centerX(), r.centerY())
                canvas.scale(sc, sc, r.centerX(), r.centerY())
                deco.color = withAlpha(color, a * min(1f, k * 3f))
                deco.strokeWidth = max(2f, size * 0.07f)
                canvas.drawRoundRect(r, size * 0.06f, size * 0.06f, deco)
                deco.strokeWidth = max(1f, size * 0.025f)
                val i = size * 0.1f
                canvas.drawRoundRect(RectF(r.left + i, r.top + i, r.right - i, r.bottom - i), size * 0.04f, size * 0.04f, deco)
                canvas.restoreToCount(s2)
            }
            "rule" -> {
                val k = cubicOut(((since - 80f) / 600f).coerceIn(0f, 1f))
                if (k <= 0f) return
                val half = (rect.width() / 2f + size * 0.6f) * k
                deco.strokeWidth = max(1.5f, size * 0.025f)
                deco.color = withAlpha(color, a * 0.9f)
                val cx = rect.centerX()
                val y1 = rect.top - size * 0.12f
                val y2 = rect.bottom + size * 0.06f
                canvas.drawLine(cx - half, y1, cx + half, y1, deco)
                canvas.drawLine(cx - half, y2, cx + half, y2, deco)
            }
            "corners" -> {
                // cantos de visor que fecham sobre a palavra
                val k = cubicOut((since / 340f).coerceIn(0f, 1f))
                val p = size * (0.3f + 0.6f * (1f - k))
                val r = RectF(rect.left - p, rect.top - p * 0.4f, rect.right + p, rect.bottom + p * 0.4f)
                val len = size * 0.38f
                deco.strokeWidth = max(2f, size * 0.06f)
                deco.color = withAlpha(color, a * k)
                deco.strokeCap = Paint.Cap.SQUARE
                canvas.drawLine(r.left, r.top, r.left + len, r.top, deco); canvas.drawLine(r.left, r.top, r.left, r.top + len, deco)
                canvas.drawLine(r.right, r.top, r.right - len, r.top, deco); canvas.drawLine(r.right, r.top, r.right, r.top + len, deco)
                canvas.drawLine(r.left, r.bottom, r.left + len, r.bottom, deco); canvas.drawLine(r.left, r.bottom, r.left, r.bottom - len, deco)
                canvas.drawLine(r.right, r.bottom, r.right - len, r.bottom, deco); canvas.drawLine(r.right, r.bottom, r.right, r.bottom - len, deco)
                deco.strokeCap = Paint.Cap.ROUND
            }
            "underline" -> {
                // dois traços desenhados à mão por baixo, o segundo um pouco depois
                val k1 = cubicOut(((since - 80f) / 360f).coerceIn(0f, 1f))
                val k2 = cubicOut(((since - 260f) / 360f).coerceIn(0f, 1f))
                deco.strokeWidth = max(2f, size * 0.06f)
                deco.color = withAlpha(color, a)
                val l = rect.left - size * 0.08f
                val w = rect.width() + size * 0.16f
                val y = rect.bottom + size * 0.02f
                if (k1 > 0f) { decoPath.reset(); decoPath.moveTo(l, y); decoPath.quadTo(l + w * 0.5f * k1, y + size * 0.05f, l + w * k1, y - size * 0.03f); canvas.drawPath(decoPath, deco) }
                if (k2 > 0f) { decoPath.reset(); decoPath.moveTo(l + w * 0.12f, y + size * 0.14f); decoPath.quadTo(l + w * 0.5f, y + size * 0.2f, l + w * (0.12f + 0.78f * k2), y + size * 0.12f); canvas.drawPath(decoPath, deco) }
            }
            "arrow" -> {
                // seta desenhada à mão apontando para a palavra
                val k = cubicOut(((since - 100f) / 480f).coerceIn(0f, 1f))
                if (k <= 0f) return
                val sx = rect.left - size * 1.3f; val sy = rect.bottom + size * 0.9f
                val ex = rect.left - size * 0.2f; val ey = rect.bottom - size * 0.05f
                decoPath.reset()
                decoPath.moveTo(sx, sy)
                decoPath.quadTo(sx + size * 0.1f, ey + size * 0.1f, ex, ey)
                decoMeasure.setPath(decoPath, false)
                decoSeg.reset()
                decoMeasure.getSegment(0f, decoMeasure.length * k, decoSeg, true)
                deco.strokeWidth = max(2f, size * 0.07f)
                deco.color = withAlpha(color, a)
                canvas.drawPath(decoSeg, deco)
                if (k > 0.95f) {
                    canvas.drawLine(ex, ey, ex - size * 0.3f, ey - size * 0.04f, deco)
                    canvas.drawLine(ex, ey, ex - size * 0.12f, ey + size * 0.28f, deco)
                }
            }
            "sparks" -> {
                // traços de impacto que estouram para fora quando a palavra bate
                val k = (since / 380f).coerceIn(0f, 1f)
                if (k >= 1f) return
                val cx = rect.centerX(); val cy = rect.centerY()
                val rx = rect.width() / 2f + size * 0.2f
                val ry = rect.height() / 2f + size * 0.1f
                deco.strokeWidth = max(2f, size * 0.07f)
                deco.color = withAlpha(color, a * (1f - k))
                for (q in 0 until 10) {
                    val ang = PI * 2 * q / 10 + 0.3
                    val c = kotlin.math.cos(ang).toFloat(); val sn = sin(ang).toFloat()
                    val d1 = 1f + 0.5f * cubicOut(k)
                    val d2 = d1 + 0.45f * (1f - k)
                    canvas.drawLine(cx + c * rx * d1, cy + sn * ry * d1, cx + c * rx * d2, cy + sn * ry * d2, deco)
                }
            }
            "cursor" -> {
                if ((timeMs / 420) % 2L == 1L && since > 500f) return
                decoFill.color = withAlpha(color, a * 0.9f)
                if (glow) decoFill.setShadowLayer(size * 0.3f, 0f, 0f, withAlpha(color, a)) else decoFill.clearShadowLayer()
                val w = size * 0.42f
                canvas.drawRect(RectF(textRight + size * 0.08f, rect.top + size * 0.12f, textRight + size * 0.08f + w, rect.bottom - size * 0.08f), decoFill)
                decoFill.clearShadowLayer()
            }
        }
        deco.clearShadowLayer()
    }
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

    private fun measure(doc: SubtitleDoc, i: Int, pos: Int, t: Long, timeMs: Long, base: Float, emphasized: Boolean, cueAnim: SubAnimation): Item {
        val st = doc.style
        val w = doc.words[i]
        val ws = w.style
        val anim = ws.anim ?: cueAnim
        val text = st.display(w.text.trim())
        val next = doc.words.getOrNull(i + 1)
        // a palavra fica ativa até a próxima começar (sem "buracos" entre palavras)
        val activeEnd = if (next != null && next.startMs - w.endMs < 400) next.startMs else max(w.endMs, w.startMs + 80)
        val active = t >= w.startMs && t < activeEnd
        val spoken = t >= w.startMs
        val visible = !anim.revealsWords || spoken
        val size = base * (ws.scale ?: if (emphasized) st.emphasisScale else 1f)
        val since = (t - w.startMs).toFloat()

        configure(fill, ws.fontId ?: st.fontId, size, ws.bold == true, ws.italic == true, st.letterSpacing)
        val fm = fill.fontMetrics
        val it = Item(i, w, anim, text, size, fill.measureText(text), -fm.ascent, fm.descent, active, spoken, visible, pos, emphasized, since)

        val e = (since / ENTER_MS).coerceIn(0f, 1f)
        val easeOut = cubicOut(e)
        fun k(ms: Float) = (since / ms).coerceIn(0f, 1f)
        val twoPi = (2.0 * PI).toFloat()
        when (anim) {
            SubAnimation.Pop -> if (active) {
                val a = (since / 120f).coerceIn(0f, 1f)
                it.scale = 1f + 0.14f * (1f - (1f - a) * (1f - a)) * (1f - ((since - 120) / 200f).coerceIn(0f, 1f) * 0.5f)
            }
            SubAnimation.Flash -> if (active) it.scale = 1f + 0.08f * (1f - (since / 160f).coerceIn(0f, 1f))
            SubAnimation.Fill -> if (spoken) it.fill = if (active) ((t - w.startMs).toFloat() / (activeEnd - w.startMs).coerceAtLeast(1)).coerceIn(0f, 1f) else 1f
            SubAnimation.Glow -> if (active) it.glow = 0.4f + 0.6f * k(140f)
            SubAnimation.Lift -> if (active) { val b = backOut(k(220f)); it.dy = -size * 0.14f * b; it.scale = 1f + 0.12f * b }
            SubAnimation.Jelly -> if (active) {
                val a = k(480f)
                val s = sin(a * PI.toFloat() * 3f) * (1f - a)
                it.sx = 1f + 0.22f * s; it.sy = 1f - 0.18f * s
            }
            SubAnimation.Shake -> if (active) {
                val d = 1f - k(500f) * 0.6f
                it.dx = sin(since * 0.11f) * size * 0.05f * d
                it.rotation = sin(since * 0.07f) * 4f * d
            }
            SubAnimation.Focus -> it.alpha = if (active) 1f else 0.38f
            SubAnimation.Wave -> it.dy = sin(timeMs / 1000f * twoPi * 1.1f + pos * 0.9f) * size * 0.07f
            SubAnimation.Drift -> {
                val ph = timeMs / 1000f * twoPi * 0.45f + pos * 1.7f
                it.dy = sin(ph) * size * 0.06f
                it.rotation = sin(ph * 0.8f + 1f) * 2.5f
            }
            SubAnimation.Pulse -> { val b = 1f + 0.06f * (0.5f + 0.5f * sin(timeMs / 1000f * twoPi * 1.5f)); it.scale = b }
            SubAnimation.NeonPulse -> {
                it.glow = 0.55f + 0.45f * sin(timeMs / 1000f * twoPi * 1.2f + pos)
                if (((timeMs / 90) + pos * 13) % 23 == 0L) it.alpha = 0.35f
            }
            SubAnimation.Jitter -> {
                val b = (timeMs / 70) + pos * 31L
                it.dx = (hash(b) - 0.5f) * size * 0.05f
                it.dy = (hash(b + 7) - 0.5f) * size * 0.05f
                it.rotation = (hash(b + 3) - 0.5f) * 4f
            }
            SubAnimation.Fade -> it.alpha = easeOut
            SubAnimation.Rise -> { it.alpha = easeOut; it.dy = (1f - easeOut) * size * 0.45f }
            SubAnimation.Drop -> { it.alpha = easeOut; it.dy = -(1f - easeOut) * size * 0.9f }
            SubAnimation.Slide -> { it.alpha = easeOut; it.dx = -(1f - easeOut) * size * 1.1f }
            SubAnimation.SlideRight -> { it.alpha = easeOut; it.dx = (1f - easeOut) * size * 1.1f }
            SubAnimation.SlideUp -> { val a = k(320f); it.alpha = min(1f, a * 3f); it.dy = (1f - backOut(a)) * size * 0.9f }
            SubAnimation.Zoom -> { it.alpha = easeOut; it.scale = 0.55f + 0.45f * backOut(e) }
            SubAnimation.Slam -> {
                val a = (since / 160f).coerceIn(0f, 1f)
                it.alpha = min(1f, a * 3f)
                it.scale = 1f + 1.3f * (1f - a) * (1f - a)
            }
            SubAnimation.Bounce -> {
                val a = (since / 420f).coerceIn(0f, 1f)
                it.alpha = min(1f, a * 4f)
                it.dy = -(1f - bounceOut(a)) * size * 0.9f
            }
            SubAnimation.Spin -> { it.alpha = easeOut; it.rotation = -(1f - easeOut) * 120f; it.scale = 0.6f + 0.4f * easeOut }
            SubAnimation.Roll -> { val a = cubicOut(k(340f)); it.alpha = a; it.dx = -(1f - a) * size * 1.4f; it.rotation = -(1f - a) * 200f }
            SubAnimation.BlurIn -> { val a = cubicOut(k(320f)); it.alpha = a; it.blur = 1f - a; it.scale = 1.12f - 0.12f * a }
            SubAnimation.Ghost -> {
                // antes de ser dita: apagada e desfocada; ao ser dita, acende e assenta
                val a = if (spoken) cubicOut(k(300f)) else 0f
                it.alpha = 0.24f + 0.76f * a
                it.blur = 0.55f * (1f - a)
                it.dy = (1f - a) * size * 0.10f
            }
            SubAnimation.FlipUp -> { val a = k(320f); it.alpha = min(1f, a * 2.5f); it.rotX = (1f - backOut(a)) * 85f }
            SubAnimation.FlipCard -> { val a = k(360f); it.alpha = min(1f, a * 3f); it.rotY = (1f - cubicOut(a)) * 90f }
            SubAnimation.Circle, SubAnimation.Strike -> { val a = cubicOut(k(240f)); it.alpha = a; it.scale = 1.08f - 0.08f * a }
            SubAnimation.Echo -> { val a = cubicOut(k(300f)); it.alpha = a; it.blur = (1f - a) * 0.8f; it.glow = 0.6f }
            SubAnimation.Rebound -> {
                val a = k(620f)
                it.alpha = min(1f, a * 5f)
                // queda com dois quiques que diminuem
                val b = if (a < 0.45f) { val u = a / 0.45f; 1f - u * u } else if (a < 0.78f) { val u = (a - 0.615f) / 0.165f; 0.22f * (1f - u * u) } else { val u = (a - 0.89f) / 0.11f; 0.06f * (1f - u * u) }
                it.dy = -b.coerceAtLeast(0f) * size * 0.9f
                it.sy = if (a in 0.43f..0.5f || a in 0.76f..0.8f) 0.9f else 1f
                it.glow = 1f
            }
            SubAnimation.Unfold -> { val a = k(420f); it.alpha = min(1f, a * 3f); it.rotX = -(1f - backOut(a)) * 90f }
            SubAnimation.Door -> { val a = k(520f); it.alpha = min(1f, a * 2.5f); it.rotY = (1f - elasticOut(a).coerceAtMost(1.15f)) * 110f }
            SubAnimation.ZoomOut -> { val a = cubicOut(k(380f)); it.alpha = min(1f, a * 1.8f); it.scale = 2.4f - 1.4f * a; it.blur = (1f - a) * 0.9f }
            SubAnimation.Drop3D -> { val a = k(440f); val e2 = backOut(a); it.alpha = min(1f, a * 3f); it.dy = -(1f - e2) * size * 1.3f; it.rotX = (1f - cubicOut(a)) * -70f }
            SubAnimation.MaskUp -> { it.mask = true; it.dy = (1f - cubicOut(k(280f))) * (it.ascent + it.descent) * 1.05f }
            SubAnimation.Wipe -> it.wipe = cubicOut(k(280f))
            SubAnimation.Elastic -> { val a = k(620f); val el = elasticOut(a); it.alpha = min(1f, a * 5f); it.sx = el; it.sy = 0.6f + 0.4f * el }
            SubAnimation.Stretch -> {
                val a = k(300f); val b = backOut(a)
                it.alpha = min(1f, a * 3f); it.sy = 1f + 1.4f * (1f - b); it.sx = 1f - 0.35f * (1f - b)
            }
            SubAnimation.Swing -> {
                val a = k(700f)
                it.pivotTop = true
                it.alpha = min(1f, a * 6f)
                it.rotation = 55f * Math.exp(-5.0 * a).toFloat() * kotlin.math.cos(a * 14f) * (1f - a)
            }
            SubAnimation.Flicker -> {
                val seq = FLICKER
                val idx = (since / 45f).toInt()
                if (idx in seq.indices) { it.alpha = seq[idx]; it.glow = 0.8f * seq[idx] }
            }
            SubAnimation.Glitch -> {
                it.alpha = min(1f, e * 2.5f)
                it.glitch = (1f - (since / 260f).coerceIn(0f, 1f))
                if (it.glitch > 0f) it.dx = ((since.toInt() / 30) % 3 - 1) * size * 0.05f * it.glitch
            }
            SubAnimation.Scramble -> {
                val dur = (w.endMs - w.startMs).coerceIn(200, 520).toFloat()
                val n = (text.length * (since / dur)).toInt()
                it.scramble = if (n >= text.length) -1 else n.coerceAtLeast(0)
                it.alpha = min(1f, since / 60f)
            }
            SubAnimation.Cascade -> it.charMode = 1
            SubAnimation.LetterPop -> it.charMode = 2
            SubAnimation.Tracking -> { it.charMode = 3; it.alpha = cubicOut(k(300f)) }
            SubAnimation.LetterFlip -> it.charMode = 4
            SubAnimation.LetterSlam -> it.charMode = 5
            SubAnimation.LetterWave -> it.charMode = 6
            SubAnimation.Assemble -> it.charMode = 7
            SubAnimation.LetterFly -> it.charMode = 8
            SubAnimation.Split -> { it.split = cubicOut(k(420f)); it.alpha = min(1f, k(420f) * 4f) }
            SubAnimation.Typewriter -> {
                val dur = (w.endMs - w.startMs).coerceIn(120, 450).toFloat()
                it.chars = ceil(text.length * (since / dur).coerceIn(0f, 1f)).toInt().coerceIn(0, text.length)
            }
            else -> Unit
        }
        return it
    }

    private fun drawWord(canvas: Canvas, it: Item, x: Float, baseline: Float, rect: RectF, doc: SubtitleDoc, strokeW: Float, base: Float, timeMs: Long, fx: BlockFx) {
        val st = doc.style
        val ws = it.word.style
        val boxPop = it.anim == SubAnimation.BoxPop && it.active
        val onBand = it.anim == SubAnimation.Highlighter && it.spoken
        val color = when {
            ws.color != null -> ws.color
            // sobre faixa/caixa da cor de destaque, texto escuro ou claro conforme a cor
            onBand || boxPop -> if (luminance(st.activeColor) > 0.55f) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
            it.emphasized -> st.emphasisColor
            st.alternateColors -> if (it.pos % 2 == 1) st.activeColor else st.color
            it.anim.highlightsActive && it.active -> st.activeColor
            else -> st.color
        }
        val a = (it.alpha * fx.alpha).coerceIn(0f, 1f)
        if (a <= 0.01f) return
        val save = canvas.save()
        // recortes antes do movimento: a palavra "entra" por trás deles
        val padX = it.size * 0.6f + strokeW
        if (it.mask) canvas.clipRect(rect.left - padX, rect.top - it.size * 3f, rect.right + padX, rect.bottom + strokeW * 0.6f + it.size * st.depthPct / 100f)
        if (it.wipe < 1f) canvas.clipRect(rect.left - padX, rect.top - it.size * 2f, rect.left - padX + (rect.width() + 2 * padX) * it.wipe, rect.bottom + it.size * 2f)
        canvas.translate(it.dx, it.dy)
        if (it.rotation != 0f) canvas.rotate(it.rotation, rect.centerX(), if (it.pivotTop) rect.top else rect.centerY())
        val isAccent = com.soundless.app.core.DynamicLayout.isAccent(it.word)
        if (isAccent && st.accentLoop != 0 && it.since > 0f) {
            // movimento contínuo do destaque depois de assentado (entra suave, sem tranco)
            val amp = ((it.since - 420f) / 320f).coerceIn(0f, 1f)
            if (amp > 0f) when (st.accentLoop) {
                1 -> canvas.translate(0f, sin(timeMs / 380.0).toFloat() * it.size * 0.05f * amp)
                2 -> { val sc = 1f + 0.045f * amp * sin(timeMs / 230.0).toFloat(); canvas.scale(sc, sc, rect.centerX(), rect.centerY()) }
                3 -> {
                    val f = timeMs / 45
                    canvas.translate((hash(f) - 0.5f) * it.size * 0.05f * amp, (hash(f + 101) - 0.5f) * it.size * 0.04f * amp)
                }
                4 -> canvas.rotate(3f * amp * sin(timeMs / 300.0).toFloat(), rect.centerX(), rect.centerY())
            }
        }
        if (isAccent && st.accentTilt != 0f) canvas.rotate(st.accentTilt, rect.centerX(), rect.centerY())
        // letreiro: destaque vazado (só o contorno), camada de fundo
        val hollow = isAccent && st.accentHollow
        val sx = it.scale * it.sx
        val sy = it.scale * it.sy
        if (sx != 1f || sy != 1f) canvas.scale(sx, sy, rect.centerX(), rect.centerY())
        if (it.rotX != 0f || it.rotY != 0f) apply3d(canvas, it.rotX, it.rotY, rect.centerX(), rect.centerY(), rect.width())
        val n = it.chars ?: it.text.length
        val fontId = ws.fontId ?: st.fontId

        // marca-texto: faixa que cresce da esquerda para a direita atrás das palavras ditas
        if (onBand) {
            val k = (it.since / 220f).coerceIn(0f, 1f)
            val k2 = 1f - (1f - k) * (1f - k)
            boxPaint.color = withAlpha(st.activeColor, a * 0.9f)
            val px = base * 0.12f
            val h = rect.height() * 0.62f
            val r = RectF(rect.left - px, rect.bottom - h, rect.left - px + (rect.width() + 2 * px) * k2, rect.bottom - rect.height() * 0.06f)
            canvas.drawRoundRect(r, base * 0.08f, base * 0.08f, boxPaint)
        }

        // caixa atrás da palavra: destaque próprio, a palavra ativa no modo "caixa na palavra" ou a caixa que pula
        val boxColor = ws.highlight ?: if ((st.box == SubBox.Word && it.active)) st.boxColor else if (boxPop) st.activeColor else null
        if (boxColor != null) {
            boxPaint.color = withAlpha(boxColor, a)
            val px = base * 0.16f
            val r = RectF(rect.left - px, rect.top - px * 0.3f, rect.right + px, rect.bottom + px * 0.3f)
            val bs = if (boxPop) backOut((it.since / 220f).coerceIn(0f, 1f)).coerceAtLeast(0f) else 1f
            val save2 = canvas.save()
            if (bs != 1f) canvas.scale(bs, bs, r.centerX(), r.centerY())
            if (boxPop) canvas.rotate(-3f, r.centerX(), r.centerY())
            canvas.drawRoundRect(r, base * 0.16f, base * 0.16f, boxPaint)
            canvas.restoreToCount(save2)
        }

        val decoKind = if (isAccent) st.accentDeco else null
        val decoCol = st.decoColor ?: st.accentMain
        // texto que depende do fundo (escuro sobre balão, faixa, fita...) só aparece junto com ele
        if (decoKind in DECO_BEHIND_TEXT && it.since < 0f) { canvas.restoreToCount(save); return }
        if (decoKind != null) drawDecoUnder(canvas, decoKind, rect, it.size, decoCol, a, it.since)

        configure(fill, fontId, it.size, ws.bold == true, ws.italic == true, st.letterSpacing)
        configure(stroke, fontId, it.size, ws.bold == true, ws.italic == true, st.letterSpacing)
        val ratio = it.size / base
        val sw = strokeW * ratio
        // Parede 3D com sombra: letras com volume (mesmo sem 3D escolhido) e cor do volume tirada do texto
        val wallLook = st.wall3d && st.wallShadow
        val depth = it.size * (if (wallLook && st.depthPct < 6f) 10f else st.depthPct) / 100f
        val depthCol = if (wallLook && st.depthPct < 6f) shade(color, 0.55f) else st.depthColor
        val o2 = it.size * st.outline2Pct / 100f
        var blur = max(it.blur, fx.blur)
        val glitch = max(it.glitch, fx.glitch)
        val drawStroke = sw > 0f && boxColor == null && !onBand
        val glowAmt = if (st.glow) max(1f, it.glow) else it.glow
        val glowColor = if (it.anim == SubAnimation.Glow || it.anim == SubAnimation.NeonPulse) (if (it.anim == SubAnimation.Glow) st.activeColor else color) else color
        val gradient = st.gradientColor?.takeIf { color == st.color && ws.color == null }

        /** Todas as camadas do texto (3D, contorno duplo, glitch, contorno, preenchimento). */
        fun layers(str: String, start: Int, end: Int, tx: Float, ty: Float, am: Float) {
            val aa = (a * am).coerceIn(0f, 1f)
            if (aa <= 0.01f || end <= start) return
            val soft = 1f - 0.85f * blur
            // sombra projetada na parede: cópia escura, desfocada e deslocada para baixo e para o lado
            if (wallLook) {
                fill.shader = null; fill.clearShadowLayer()
                // sombra projetada: a letra está afastada da parede, a luz vem de cima e da esquerda
                val sx = it.size * 0.2f; val sy = it.size * 0.28f
                stroke.clearShadowLayer()
                stroke.strokeWidth = sw + it.size * 0.04f
                fill.maskFilter = shadowBlur(it.size * 0.5f); stroke.maskFilter = fill.maskFilter
                fill.color = withAlpha(0xFF000000.toInt(), aa * soft * 0.78f); stroke.color = fill.color
                canvas.drawText(str, start, end, tx + sx, ty + sy, stroke)
                canvas.drawText(str, start, end, tx + sx, ty + sy, fill)
                fill.maskFilter = shadowBlur(it.size * 1.6f); stroke.maskFilter = null
                fill.color = withAlpha(0xFF000000.toInt(), aa * soft * 0.42f)
                canvas.drawText(str, start, end, tx + sx * 1.7f, ty + sy * 1.7f, fill)
                fill.maskFilter = null
            }
            if (depth > 0.5f) {
                val steps = ceil(depth / max(1f, it.size * 0.014f)).toInt().coerceIn(1, 28)
                fill.shader = null; fill.clearShadowLayer(); stroke.clearShadowLayer()
                fill.color = withAlpha(depthCol, aa * soft)
                stroke.color = fill.color
                stroke.strokeWidth = sw + 2 * o2
                for (k in steps downTo 1) {
                    val off = depth * k / steps
                    // volume com luz: as camadas do fundo mais escuras, as da frente mais claras
                    if (wallLook) { fill.color = withAlpha(shade(depthCol, 0.75f + 0.25f * (1f - k.toFloat() / steps)), aa * soft); stroke.color = fill.color }
                    if (sw + o2 > 0f) canvas.drawText(str, start, end, tx + off, ty + off, stroke)
                    canvas.drawText(str, start, end, tx + off, ty + off, fill)
                }
            }
            if (o2 > 0.3f && boxColor == null) {
                stroke.clearShadowLayer()
                stroke.strokeWidth = sw + 2 * o2
                stroke.color = withAlpha(st.outline2Color, aa * soft)
                canvas.drawText(str, start, end, tx, ty, stroke)
            }
            if (glitch > 0.02f) {
                fill.shader = null; fill.clearShadowLayer()
                val off = it.size * 0.06f * glitch
                fill.color = withAlpha(0xFF00E5FF.toInt(), aa * 0.8f)
                canvas.drawText(str, start, end, tx - off, ty, fill)
                fill.color = withAlpha(0xFFFF2BD6.toInt(), aa * 0.8f)
                canvas.drawText(str, start, end, tx + off, ty, fill)
            }
            if (drawStroke) {
                stroke.strokeWidth = sw
                stroke.color = withAlpha(st.strokeColor, aa * soft)
                if (st.shadow && glowAmt <= 0f && depth <= 0.5f) stroke.setShadowLayer(base * 0.12f, 0f, base * 0.06f, withAlpha(0x99000000.toInt(), aa)) else stroke.clearShadowLayer()
                canvas.drawText(str, start, end, tx, ty, stroke)
                stroke.clearShadowLayer()
            }
            // neon: um halo largo (bloom) por baixo do brilho curto, como letreiro de verdade
            if (glowAmt > 0f && blur <= 0.02f && glitch <= 0.02f) {
                fill.shader = null
                fill.color = withAlpha(color, aa * soft * 0.9f)
                fill.setShadowLayer(it.size * 0.85f * glowAmt.coerceAtMost(1.4f), 0f, 0f, withAlpha(glowColor, aa * 0.75f))
                canvas.drawText(str, start, end, tx, ty, fill)
            }
            when {
                blur > 0.02f -> fill.setShadowLayer(max(0.5f, it.size * 0.45f * blur), 0f, 0f, withAlpha(color, aa))
                glowAmt > 0f -> fill.setShadowLayer(it.size * 0.32f * glowAmt.coerceAtMost(1.4f), 0f, 0f, withAlpha(glowColor, aa * 0.95f))
                st.shadow && boxColor == null && sw <= 0f && !onBand && depth <= 0.5f -> fill.setShadowLayer(base * 0.14f, 0f, base * 0.05f, withAlpha(0xB3000000.toInt(), aa))
                else -> fill.clearShadowLayer()
            }
            if (hollow) {
                fill.clearShadowLayer()
                stroke.clearShadowLayer()
                stroke.strokeWidth = max(2f, it.size * 0.035f)
                stroke.color = withAlpha(color, aa * soft)
                canvas.drawText(str, start, end, tx, ty, stroke)
                return
            }
            fill.color = withAlpha(color, aa * soft)
            fill.shader = gradient?.let { g -> LinearGradient(0f, ty - it.ascent, 0f, ty + it.descent, color or 0xFF000000.toInt(), g, Shader.TileMode.CLAMP) }
            if (fill.shader != null) fill.alpha = (255 * aa * soft).toInt().coerceIn(0, 255)
            canvas.drawText(str, start, end, tx, ty, fill)
            fill.shader = null
            fill.clearShadowLayer()
        }

        when {
            it.charMode != 0 && n > 0 -> {
                // letra a letra
                val len = n
                var j = 0
                var idx = 0
                val count = it.text.codePointCount(0, len)
                while (j < len) {
                    val cc = Character.charCount(it.text.codePointAt(j))
                    val cx0 = x + fill.measureText(it.text, 0, j)
                    val cw = fill.measureText(it.text, j, j + cc)
                    var am = 1f
                    var cdy = 0f
                    var cs = 1f
                    var cdx = 0f
                    var crx = 0f
                    var crot = 0f
                    var cblur = -1f
                    when (it.charMode) {
                        1 -> { val kk = cubicOut((it.since - idx * 28f) / 220f); am = kk; cdy = (1f - kk) * it.size * 0.55f }
                        2 -> { val kk = ((it.since - idx * 30f) / 240f).coerceIn(0f, 1f); cs = backOut(kk).coerceAtLeast(0f); am = min(1f, kk * 4f) }
                        3 -> { val kk = cubicOut(it.since / 380f); cdx = (idx - (count - 1) / 2f) * (1f - kk) * it.size * 0.35f }
                        4 -> { val kk = ((it.since - idx * 45f) / 340f).coerceIn(0f, 1f); am = min(1f, kk * 3f); crx = (1f - backOut(kk)) * 95f }
                        5 -> { val kk = ((it.since - idx * 55f) / 200f).coerceIn(0f, 1f); am = min(1f, kk * 3f); cs = 1f + 1.6f * (1f - kk) * (1f - kk) }
                        6 -> {
                            val kk = ((it.since - idx * 42f) / 380f).coerceIn(0f, 1f)
                            am = min(1f, kk * 3f); cdy = (1f - backOut(kk)) * it.size * 0.7f; crot = (1f - cubicOut(kk)) * -55f
                        }
                        7 -> {
                            val kk = cubicOut(((it.since - idx * 18f) / 560f).coerceIn(0f, 1f))
                            val hx = hash(idx * 31L + 7L) - 0.5f
                            val hy = hash(idx * 17L + 3L) - 0.5f
                            am = min(1f, kk * 2.5f); cdx = hx * it.size * 3.2f * (1f - kk); cdy = hy * it.size * 2.6f * (1f - kk); crot = hx * 160f * (1f - kk)
                        }
                        8 -> {
                            val kk = ((it.since - idx * 38f) / 320f).coerceIn(0f, 1f)
                            val e3 = cubicOut(kk)
                            am = min(1f, kk * 2.5f); cdy = (1f - e3) * it.size * 1.1f; cblur = 1f - e3
                        }
                    }
                    if (am > 0.01f && cs > 0.01f) {
                        val s3 = canvas.save()
                        canvas.translate(cdx, cdy)
                        if (cs != 1f) canvas.scale(cs, cs, cx0 + cw / 2f, baseline - it.ascent * 0.4f)
                        if (crx != 0f) apply3d(canvas, crx, 0f, cx0 + cw / 2f, baseline - it.ascent * 0.4f, it.size)
                        if (crot != 0f) canvas.rotate(crot, cx0 + cw / 2f, baseline - it.ascent * 0.4f)
                        val keepBlur = blur
                        if (cblur >= 0f) blur = max(blur, cblur)
                        layers(it.text, j, j + cc, cx0, baseline, am)
                        blur = keepBlur
                        canvas.restoreToCount(s3)
                    }
                    j += cc
                    idx++
                }
            }
            it.scramble >= 0 -> {
                val sb = StringBuilder(it.text)
                for (j in it.scramble until sb.length) {
                    if (!sb[j].isLetterOrDigit()) continue
                    sb.setCharAt(j, SCRAMBLE[(hash(timeMs / 50 + j * 7L) * SCRAMBLE.length).toInt().coerceIn(0, SCRAMBLE.length - 1)])
                }
                layers(sb.toString(), 0, sb.length, x, baseline, 1f)
            }
            else -> {
                // eco: um reflexo desfocado logo acima, que sobe e desce devagar
                if (it.anim == SubAnimation.Echo) {
                    val s4 = canvas.save()
                    canvas.translate(0f, -it.size * (0.2f + 0.05f * kotlin.math.sin(timeMs / 420f)))
                    val keepBlur = blur
                    blur = 0.7f
                    layers(it.text, 0, n, x, baseline, 0.45f)
                    blur = keepBlur
                    canvas.restoreToCount(s4)
                }
                if (it.split in 0f..0.999f) {
                    // partir: metade de cima vem da esquerda, a de baixo da direita
                    val off = (1f - it.split) * it.size * 2.2f
                    val mid = baseline - it.ascent * 0.42f
                    val pad = it.size
                    val s6 = canvas.save()
                    canvas.clipRect(rect.left - pad * 4, rect.top - pad, rect.right + pad * 4, mid)
                    canvas.translate(-off, 0f)
                    layers(it.text, 0, n, x, baseline, 1f)
                    canvas.restoreToCount(s6)
                    val s7 = canvas.save()
                    canvas.clipRect(rect.left - pad * 4, mid, rect.right + pad * 4, rect.bottom + pad)
                    canvas.translate(off, 0f)
                    layers(it.text, 0, n, x, baseline, 1f)
                    canvas.restoreToCount(s7)
                } else layers(it.text, 0, n, x, baseline, 1f)
            }
        }

        if (decoKind != null) drawDecoOver(canvas, decoKind, rect, x + fill.measureText(it.text, 0, n), it.size, decoCol, a, it.since, timeMs, st.glow || glowAmt > 0f)

        // decorações desenhadas à mão por cima da palavra
        if (it.anim == SubAnimation.Circle || it.anim == SubAnimation.Strike) {
            val k = cubicOut(((it.since - 120f) / 420f).coerceIn(0f, 1f))
            if (k > 0f) {
                deco.strokeWidth = max(2f, it.size * if (it.anim == SubAnimation.Circle) 0.06f else 0.085f)
                deco.color = withAlpha(if (it.anim == SubAnimation.Strike) 0xFFE5484D.toInt() else (ws.highlight ?: st.activeColor), a)
                if (it.anim == SubAnimation.Circle) {
                    val r = RectF(rect.left - it.size * 0.35f, rect.top - it.size * 0.12f, rect.right + it.size * 0.35f, rect.bottom + it.size * 0.12f)
                    val s5 = canvas.save()
                    canvas.rotate(-5f, r.centerX(), r.centerY())
                    // passa um pouco do fechamento, como traço feito à mão
                    canvas.drawArc(r, 200f, 385f * k, false, deco)
                    canvas.restoreToCount(s5)
                } else {
                    val y = rect.centerY() + it.size * 0.04f
                    canvas.drawLine(rect.left - it.size * 0.12f, y, rect.left - it.size * 0.12f + (rect.width() + it.size * 0.24f) * k, y - it.size * 0.03f * k, deco)
                }
            }
        }

        // preenchimento: a cor de destaque enche a palavra enquanto ela é dita
        if (it.fill > 0f) {
            val s2 = canvas.save()
            canvas.clipRect(rect.left - sw, rect.top - it.size, rect.left + rect.width() * it.fill, rect.bottom + it.size)
            fill.color = withAlpha(st.activeColor, a)
            canvas.drawText(it.text, 0, n, x, baseline, fill)
            canvas.restoreToCount(s2)
        }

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

    private fun elasticOut(x: Float): Float {
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        val c4 = (2.0 * PI / 3.0).toFloat()
        return (Math.pow(2.0, -10.0 * x).toFloat() * sin((x * 10f - 0.75f) * c4)) + 1f
    }

    private fun cubicOut(x: Float): Float { val k = 1f - x.coerceIn(0f, 1f); return 1f - k * k * k }

    /** Pseudo-aleatório estável (o mesmo quadro sempre sai igual, na prévia e na exportação). */
    private fun hash(n: Long): Float = (((n * 2654435761L) ushr 8) and 0xFFFF) / 65535f

    /** Rotação 3D com perspectiva proporcional ao tamanho do objeto (vale em qualquer resolução). */
    private val blurCache = HashMap<Int, android.graphics.BlurMaskFilter>()
    private fun shadowBlur(size: Float): android.graphics.BlurMaskFilter {
        val r = (size * 0.09f).toInt().coerceIn(1, 80)
        return blurCache.getOrPut(r) { android.graphics.BlurMaskFilter(r.toFloat(), android.graphics.BlurMaskFilter.Blur.NORMAL) }
    }

    /** Escurece a cor ([k] = quanto da cor fica, 0..1). */
    private fun shade(c: Int, k: Float): Int {
        val r = ((c shr 16 and 255) * k).toInt(); val g = ((c shr 8 and 255) * k).toInt(); val b = ((c and 255) * k).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Mesma perspectiva do [apply3d], como matriz (para mapear o toque e a seleção). */
    private fun wall3dMatrix(rx: Float, ry: Float, cx: Float, cy: Float, extent: Float, out: Matrix) {
        camera.save()
        camera.setLocation(0f, 0f, -max(8f, extent / 72f * 3.2f))
        camera.rotateX(rx)
        camera.rotateY(ry)
        camera.getMatrix(out)
        camera.restore()
        out.preTranslate(-cx, -cy)
        out.postTranslate(cx, cy)
    }

    private fun apply3d(canvas: Canvas, rx: Float, ry: Float, cx: Float, cy: Float, extent: Float) {
        camera.save()
        camera.setLocation(0f, 0f, -max(8f, extent / 72f * 3.2f))
        camera.rotateX(rx)
        camera.rotateY(ry)
        camera.getMatrix(camMatrix)
        camera.restore()
        camMatrix.preTranslate(-cx, -cy)
        camMatrix.postTranslate(cx, cy)
        canvas.concat(camMatrix)
    }

    /** Saída do bloco; com a saída coreografada, cada palavra sai na sua vez (ver drawBlock). */
    private fun exitFx(doc: SubtitleDoc, tr: SubTransition, p: Float, width: Int, height: Int, timeMs: Long): BlockFx =
        if (doc.style.wordExit) BlockFx().also { it.exitP = p.coerceIn(0f, 1f) } else blockFx(tr, p, false, width, height, timeMs)

    private fun transDur(doc: SubtitleDoc, tr: SubTransition, entering: Boolean): Float {
        val ms = doc.style.transMs.coerceIn(80, 1200).toFloat()
        if (!entering) return ms
        return ms * when (tr) {
            SubTransition.Bounce, SubTransition.Elastic, SubTransition.Swing -> 1.9f
            SubTransition.Pop, SubTransition.Stretch -> 1.3f
            else -> 1f
        }
    }

    /**
     * Estado do bloco na transição. [p] = progresso 0..1 (na saída, quanto ainda resta visível).
     * Entrada desacelera no fim; saída acelera para sumir.
     */
    private fun blockFx(tr: SubTransition, p: Float, entering: Boolean, width: Int, height: Int, timeMs: Long): BlockFx {
        val f = BlockFx()
        val q = p.coerceIn(0f, 1f)
        val e = if (entering) cubicOut(q) else 1f - (1f - q) * (1f - q)
        val inv = 1f - e
        val base = height * 0.05f
        when (tr) {
            SubTransition.None -> Unit
            SubTransition.Fade -> f.alpha = e
            SubTransition.Up -> { f.alpha = e; f.dy = inv * base * 1.8f }
            SubTransition.Down -> { f.alpha = e; f.dy = -inv * base * 1.8f }
            SubTransition.Left -> { f.alpha = e; f.dx = -inv * width * 0.35f }
            SubTransition.Right -> { f.alpha = e; f.dx = inv * width * 0.35f }
            SubTransition.Pop -> if (entering) {
                f.alpha = min(1f, q * 3f)
                val s = 0.3f + 0.7f * backOut(q)
                f.sx = s; f.sy = s
            } else { f.alpha = e; f.sx = 0.6f + 0.4f * e; f.sy = f.sx }
            SubTransition.ZoomIn -> { f.alpha = e; f.sx = 0.7f + 0.3f * e; f.sy = f.sx }
            SubTransition.ZoomOut -> { f.alpha = e; f.sx = 1f + 0.9f * inv; f.sy = f.sx }
            SubTransition.Blur -> { f.alpha = e; f.blur = inv; f.sx = 1.06f - 0.06f * e; f.sy = f.sx }
            SubTransition.FlipX -> { f.alpha = min(1f, e * 1.6f); f.rotX = inv * 90f }
            SubTransition.FlipY -> { f.alpha = min(1f, e * 1.6f); f.rotY = -inv * 90f }
            SubTransition.Swing -> {
                f.pivotTop = true
                f.alpha = if (entering) min(1f, q * 4f) else e
                f.rot = if (entering) 32f * Math.exp(-4.0 * q).toFloat() * kotlin.math.cos(q * 11f) * (1f - q) else inv * 28f
            }
            SubTransition.Wipe -> f.wipe = e
            SubTransition.Rise -> { f.rise = inv; f.alpha = min(1f, e * 2f) }
            SubTransition.Spin -> { f.alpha = e; f.rot = -inv * 180f; f.sx = 0.5f + 0.5f * e; f.sy = f.sx }
            SubTransition.Bounce -> if (entering) {
                f.alpha = min(1f, q * 4f); f.dy = -(1f - bounceOut(q)) * base * 3f
            } else { f.alpha = e; f.dy = inv * base * 2f }
            SubTransition.Elastic -> if (entering) {
                val el = elasticOut(q)
                f.alpha = min(1f, q * 4f); f.sx = el; f.sy = 0.5f + 0.5f * el
            } else { f.alpha = e; f.sx = e; f.sy = e }
            SubTransition.Stretch -> if (entering) {
                val k = backOut(q)
                f.alpha = min(1f, q * 3f); f.sy = 1f + 1.2f * (1f - k); f.sx = 1f - 0.4f * (1f - k)
            } else { f.alpha = e; f.sy = 1f + inv * 0.8f; f.sx = 1f - inv * 0.4f }
            SubTransition.Glitch -> {
                f.alpha = if (entering) min(1f, q * 2.5f) else e
                f.glitch = inv
                f.dx = ((timeMs / 40) % 3 - 1) * base * 0.25f * inv
                f.dy = ((timeMs / 55) % 3 - 1) * base * 0.08f * inv
            }
        }
        return f
    }

    private companion object {
        const val ENTER_MS = 220f
        const val LAYER_ALL = 0
        const val LAYER_BEHIND = 1
        const val LAYER_FRONT = 2
        const val SCRAMBLE = "#%&@$*!?<>/=+XZKQ0123456789"
        val DECO_BEHIND_TEXT = setOf("plate", "tape", "bubble", "sticker", "brutal", "ribbon", "burst")
        val FLICKER = floatArrayOf(0f, 1f, 0f, 0f, 1f, 0.3f, 1f, 0f, 0.7f, 1f)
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
