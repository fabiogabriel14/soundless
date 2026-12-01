package com.soundless.app.subtitles

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import com.soundless.app.core.SubtitleDoc

/**
 * Queima as legendas nos quadros do vídeo exportado usando o mesmo [SubtitleRenderer]
 * da prévia. [sourceStartMs] é onde este trecho começa no arquivo original
 * (cada trecho de um corte de silêncios tem seu próprio overlay).
 */
@UnstableApi
class BurnOverlay(
    private val renderer: SubtitleRenderer,
    private val doc: SubtitleDoc,
    private val sourceStartMs: Long,
    /** Tamanho em que o vídeo é exibido (já considerando a rotação). */
    private val displayW: Int,
    private val displayH: Int,
    /** Rotação de exibição do arquivo (graus, sentido horário). */
    private val rotation: Int,
    /** Orientação real dos quadros, quando a câmera virtual já descobriu. */
    private val orientation: com.soundless.app.media.FrameOrientation? = null,
    /** Onde este trecho começa no vídeo final (para o título de gancho). */
    private val outputStartMs: Long = 0,
    /** Bitmap compartilhado entre os trechos (um por trecho estourava a memória em vídeos com muitos cortes). */
    private val shared: SharedOverlayBitmap = SharedOverlayBitmap(),
    /** Recorte da pessoa (texto atrás dela) e a câmera virtual, para alinhar o recorte. */
    private val mask: com.soundless.app.media.PersonMaskFile? = null,
    private val plan: com.soundless.app.core.MotionPlan? = null,
    private val srcAspect: Float = 1f,
    private val dstAspect: Float? = null,
) : BitmapOverlay() {
    private val cues = doc.cues()
    private var bitmap: Bitmap? = null
    private var canvas: Canvas? = null
    private var frameW = 0
    private var frameH = 0
    private var basePtsUs = Long.MIN_VALUE
    private var lastKey = Long.MIN_VALUE

    override fun configure(videoSize: Size) {
        frameW = videoSize.width
        frameH = videoSize.height
        bitmap = shared.get(frameW, frameH)
        canvas = Canvas(bitmap!!)
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        if (bitmap == null) configure(Size(maxOf(displayW, 2), maxOf(displayH, 2)))
        val bmp = bitmap!!
        val c = canvas!!
        if (basePtsUs == Long.MIN_VALUE) basePtsUs = presentationTimeUs
        val elapsed = (presentationTimeUs - basePtsUs) / 1000
        val srcMs = sourceStartMs + elapsed
        // só redesenha quando muda o que aparece (a cada 1/30 s no máximo)
        val key = srcMs / 33
        if (key == lastKey) return bmp
        lastKey = key

        bmp.eraseColor(Color.TRANSPARENT)
        val save = c.save()
        // Se o quadro chegou na orientação gravada (sem girar), desenhamos girado para
        // que a legenda fique em pé quando o player aplicar a rotação.
        val frameIsPortrait = frameH > frameW
        val displayIsPortrait = displayH > displayW
        var w = frameW
        var h = frameH
        val unrotated = if (orientation?.known == true) orientation.unrotated
        else rotation % 180 != 0 && frameIsPortrait != displayIsPortrait
        if (rotation % 180 != 0 && unrotated) {
            w = frameH; h = frameW
            if (rotation == 90) { c.translate(0f, frameH.toFloat()); c.rotate(-90f) }
            else { c.translate(frameW.toFloat(), 0f); c.rotate(90f) }
        }
        val behind = mask?.at(srcMs)?.let { bm ->
            com.soundless.app.media.BehindMask(bm, com.soundless.app.media.PersonMasks.matrix(mask.width, mask.height, w, h, srcAspect, dstAspect, plan, srcMs))
        }
        renderer.draw(c, w, h, doc, cues, srcMs, outputMs = outputStartMs + elapsed, behind = behind,
            scene = if (doc.style.wall3d && mask != null) { ms, out -> mask.sceneAt(ms, out) } else null)
        c.restoreToCount(save)
        return bmp
    }
}

/** Um único bitmap do tamanho do quadro, reaproveitado por todos os trechos da exportação. */
class SharedOverlayBitmap {
    private var bmp: Bitmap? = null

    @Synchronized
    fun get(w: Int, h: Int): Bitmap {
        val b = bmp
        if (b != null && !b.isRecycled && b.width == w && b.height == h) return b
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp = it }
    }
}
