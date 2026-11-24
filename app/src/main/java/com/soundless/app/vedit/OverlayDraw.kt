package com.soundless.app.vedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import com.soundless.app.subtitles.FontRegistry
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Projeto atual, lido pelos efeitos enquanto o vídeo toca (mudanças aparecem sem recarregar). */
class LiveProject(@Volatile var project: VProject)

/**
 * Desenha textos, figurinhas e imagens da linha do tempo. A mesma conta serve para a
 * prévia, a exportação e o toque na tela (para saber em qual item o dedo caiu).
 */
class OverlayDraw(private val context: Context, private val fonts: FontRegistry) {
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val img = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val sel = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt() }
    private val images = HashMap<String, Bitmap?>()

    private fun image(uri: String): Bitmap? = synchronized(images) {
        images.getOrPut(uri) {
            runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it, null, o) }
                var sample = 1
                while (maxOf(o.outWidth, o.outHeight) / sample > 1280) sample *= 2
                context.contentResolver.openInputStream(Uri.parse(uri))?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            }.getOrNull()
        }
    }

    private fun layout(o: VOverlay, w: Int, h: Int, paint: TextPaint): StaticLayout {
        val st = o.style
        val sticker = o.kind == VOverlay.Kind.Sticker
        paint.typeface = if (sticker) null else fonts.typeface(st.fontId)
        paint.textSize = (if (sticker) 12f else st.sizePct) / 100f * h
        paint.letterSpacing = st.letterSpacing
        val s = if (st.uppercase) o.text.uppercase() else o.text
        val maxW = (w * 0.9f).toInt().coerceAtLeast(10)
        val natural = s.split('\n').maxOf { paint.measureText(it) }.toInt() + 2
        val align = when (st.align) { 0 -> Layout.Alignment.ALIGN_NORMAL; 2 -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_CENTER }
        return StaticLayout.Builder.obtain(s, 0, s.length, paint, natural.coerceAtMost(maxW))
            .setAlignment(align).setIncludePad(false).setLineSpacing(0f, 1f).build()
    }

    /** Tamanho do item sem escala/rotação (px). */
    private fun baseSize(o: VOverlay, w: Int, h: Int): Pair<Float, Float> = when (o.kind) {
        VOverlay.Kind.Image -> {
            val b = image(o.uri ?: "")
            if (b == null) (w * 0.4f) to (w * 0.4f) else {
                val bw = w * 0.45f
                bw to bw * b.height / b.width
            }
        }
        else -> {
            val l = layout(o, w, h, text)
            val pad = if (o.style.bgColor != null) o.style.sizePct / 100f * h * 0.35f else 0f
            (l.width + pad * 2) to (l.height + pad * 2)
        }
    }

    /** Retângulo do item na tela (sem rotação), para tocar e arrastar. */
    fun bounds(o: VOverlay, w: Int, h: Int): RectF {
        val (bw, bh) = baseSize(o, w, h)
        val cx = o.x * w
        val cy = o.y * h
        val sw = bw * o.scale / 2
        val sh = bh * o.scale / 2
        return RectF(cx - sw, cy - sh, cx + sw, cy + sh)
    }

    fun draw(canvas: Canvas, w: Int, h: Int, p: VProject, timeMs: Long, selectedId: String? = null) {
        val active = p.overlays.filter { timeMs >= it.startMs && timeMs < it.endMs }.sortedBy { it.lane }
        for (o in active) drawOne(canvas, w, h, o, timeMs - o.startMs, o.id == selectedId)
    }

    private fun drawOne(canvas: Canvas, w: Int, h: Int, o: VOverlay, rel: Long, selected: Boolean) {
        // animação de entrada/saída
        var alpha = o.opacity
        var scale = o.scale
        var tx = 0f
        var ty = 0f
        var rot = o.rotation
        fun anim(a: Anim, k: Float) {
            when (a.kind) {
                AnimKind.Fade -> alpha *= 1f - k
                AnimKind.ZoomIn -> { scale *= 1f - 0.6f * k; alpha *= 1f - k }
                AnimKind.ZoomOut -> { scale *= 1f + 0.6f * k; alpha *= 1f - k }
                AnimKind.SlideLeft -> { tx += w * 0.5f * k; alpha *= 1f - k }
                AnimKind.SlideRight -> { tx -= w * 0.5f * k; alpha *= 1f - k }
                AnimKind.SlideUp -> { ty += h * 0.25f * k; alpha *= 1f - k }
                AnimKind.SlideDown -> { ty -= h * 0.25f * k; alpha *= 1f - k }
                AnimKind.Spin -> { rot += 270f * k; scale *= 1f - 0.7f * k; alpha *= 1f - k }
                AnimKind.Bounce -> ty -= h * 0.15f * k * abs(sin(k * PI.toFloat() * 2f))
                AnimKind.Pop -> { scale *= (1f - k) * (1f + 0.25f * sin((1f - k) * PI.toFloat())); }
            }
        }
        o.animIn?.let { a -> if (rel < a.durMs) { val k = 1f - rel.toFloat() / a.durMs; anim(a, k * k) } }
        o.animOut?.let { a -> val left = o.durationMs - rel; if (left < a.durMs) { val k = 1f - left.toFloat() / a.durMs; anim(a, k * k) } }
        if (alpha <= 0.01f || scale <= 0.01f) return

        val cx = o.x * w + tx
        val cy = o.y * h + ty
        val save = canvas.save()
        canvas.translate(cx, cy)
        if (rot != 0f) canvas.rotate(rot)
        canvas.scale(scale, scale)
        val a255 = (alpha.coerceIn(0f, 1f) * 255).toInt()
        when (o.kind) {
            VOverlay.Kind.Image -> {
                val b = image(o.uri ?: "")
                val (bw, bh) = baseSize(o, w, h)
                if (b != null) {
                    img.alpha = a255
                    canvas.drawBitmap(b, null, RectF(-bw / 2, -bh / 2, bw / 2, bh / 2), img)
                }
                if (selected) frame(canvas, -bw / 2, -bh / 2, bw / 2, bh / 2, scale)
            }
            else -> {
                val st = o.style
                val l = layout(o, w, h, text)
                val pad = if (st.bgColor != null) st.sizePct / 100f * h * 0.35f else 0f
                val lw = l.width.toFloat()
                val lh = l.height.toFloat()
                st.bgColor?.let { c ->
                    bg.color = c
                    bg.alpha = (((c ushr 24) and 0xFF) * alpha).toInt()
                    val r = st.sizePct / 100f * h * 0.25f
                    canvas.drawRoundRect(RectF(-lw / 2 - pad, -lh / 2 - pad, lw / 2 + pad, lh / 2 + pad), r, r, bg)
                }
                canvas.translate(-lw / 2, -lh / 2)
                if (st.strokeWidth > 0f && o.kind == VOverlay.Kind.Text) {
                    val sl = layout(o, w, h, stroke)
                    stroke.strokeWidth = st.strokeWidth / 100f * st.sizePct / 100f * h * 2f
                    stroke.color = st.strokeColor
                    stroke.alpha = a255
                    sl.draw(canvas)
                }
                text.color = st.color
                text.alpha = a255
                if (st.shadow && st.bgColor == null && o.kind == VOverlay.Kind.Text) text.setShadowLayer(h * 0.006f, 0f, h * 0.003f, 0x99000000.toInt())
                else text.clearShadowLayer()
                l.draw(canvas)
                text.clearShadowLayer()
                if (selected) frame(canvas, -pad, -pad, lw + pad, lh + pad, scale)
            }
        }
        canvas.restoreToCount(save)
    }

    private fun frame(c: Canvas, l: Float, t: Float, r: Float, b: Float, scale: Float) {
        sel.strokeWidth = 3f / scale
        val p = 8f / scale
        c.drawRect(l - p, t - p, r + p, b + p, sel)
    }
}

/** Textos, figurinhas e imagens queimados no vídeo (depois da composição). */
@UnstableApi
class CanvasOverlay(private val live: LiveProject, private val draw: OverlayDraw) : BitmapOverlay() {
    private var bmp: Bitmap? = null
    private var canvas: Canvas? = null
    private var w = 0
    private var h = 0
    private var lastKey: Any? = null

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        if (videoSize.width != w || videoSize.height != h || bmp == null) {
            w = videoSize.width
            h = videoSize.height
            bmp = Bitmap.createBitmap(w.coerceAtLeast(2), h.coerceAtLeast(2), Bitmap.Config.ARGB_8888)
            canvas = Canvas(bmp!!)
            lastKey = null
        }
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        var p = presentationTimeUs
        if (p >= 500_000_000_000L) p -= 1_000_000_000_000L
        val t = p / 1000
        val proj = live.project
        val b = bmp ?: Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).also { bmp = it; canvas = Canvas(it) }
        val c = canvas!!
        // só redesenha quando algo muda (itens visíveis ou animando)
        val active = proj.overlays.filter { t >= it.startMs && t < it.endMs }
        val animating = active.any { o ->
            val rel = t - o.startMs
            (o.animIn?.let { rel < it.durMs } == true) || (o.animOut?.let { o.durationMs - rel < it.durMs } == true)
        }
        val key = if (animating) t else active
        if (key != lastKey) {
            c.drawColor(0, PorterDuff.Mode.CLEAR)
            draw.draw(c, b.width, b.height, proj, t)
            lastKey = key
        }
        return b
    }
}
