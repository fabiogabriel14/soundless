package com.soundless.app.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** Formatos do vídeo com letra. */
enum class LyricAspect(val label: String, val w: Int, val h: Int) {
    Vertical("9:16", 1080, 1920),
    Square("1:1", 1080, 1080),
    Feed("4:5", 1080, 1350),
    Wide("16:9", 1920, 1080),
}

/** Fundos prontos: cor sólida ou degradê (de cima para baixo). */
data class LyricBgPreset(val id: String, val label: String, val top: Int, val bottom: Int)

object LyricPresets {
    val all = listOf(
        LyricBgPreset("preto", "Preto", 0xFF000000.toInt(), 0xFF000000.toInt()),
        LyricBgPreset("grafite", "Grafite", 0xFF1C1F23.toInt(), 0xFF0D0E10.toInt()),
        LyricBgPreset("branco", "Branco", 0xFFF5F3EE.toInt(), 0xFFE8E4DA.toInt()),
        LyricBgPreset("noite", "Noite", 0xFF141E30.toInt(), 0xFF243B55.toInt()),
        LyricBgPreset("roxo", "Roxo", 0xFF2B0F54.toInt(), 0xFFAB1F65.toInt()),
        LyricBgPreset("por-do-sol", "Pôr do sol", 0xFFFF7E5F.toInt(), 0xFFFEB47B.toInt()),
        LyricBgPreset("oceano", "Oceano", 0xFF0F2027.toInt(), 0xFF2C5364.toInt()),
        LyricBgPreset("vinho", "Vinho", 0xFF3A0010.toInt(), 0xFF8E0E00.toInt()),
        LyricBgPreset("menta", "Menta", 0xFF134E5E.toInt(), 0xFF71B280.toInt()),
        LyricBgPreset("neon", "Neon", 0xFF0B0B0B.toInt(), 0xFF3A0CA3.toInt()),
        LyricBgPreset("dourado", "Dourado", 0xFF3A2D14.toInt(), 0xFFF2B84B.toInt()),
        LyricBgPreset("azul", "Azul", 0xFF0052D4.toInt(), 0xFF65C7F7.toInt()),
    )

    fun byId(id: String) = all.firstOrNull { it.id == id } ?: all.first()
}

/** Vídeo com letra para arquivos só de áudio: fundo + legendas por cima. */
data class LyricVideo(
    val enabled: Boolean = false,
    val aspect: LyricAspect = LyricAspect.Vertical,
    val presetId: String = "preto",
    /** Imagem própria (tem prioridade sobre o preset). */
    val imageUri: String? = null,
    /** Escurecer a imagem (0..0.8) para a letra ler bem. */
    val dim: Float = 0.35f,
    val blur: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("enabled", enabled).put("aspect", aspect.name).put("preset", presetId)
        .put("image", imageUri ?: "").put("dim", dim.toDouble()).put("blur", blur)

    companion object {
        fun fromJson(o: JSONObject) = LyricVideo(
            o.optBoolean("enabled"),
            runCatching { LyricAspect.valueOf(o.optString("aspect")) }.getOrDefault(LyricAspect.Vertical),
            o.optString("preset", "preto"),
            o.optString("image").ifBlank { null },
            o.optDouble("dim", 0.35).toFloat(),
            o.optBoolean("blur"),
        )
    }
}

class LyricStore(context: Context) {
    private val prefs = context.getSharedPreferences("lyric_video", Context.MODE_PRIVATE)
    fun get(uri: Uri): LyricVideo = prefs.getString(uri.toString(), null)
        ?.let { runCatching { LyricVideo.fromJson(JSONObject(it)) }.getOrNull() } ?: LyricVideo()

    fun put(uri: Uri, v: LyricVideo) = prefs.edit().putString(uri.toString(), v.toJson().toString()).apply()
}

/** Desenha o fundo (igual na prévia e na exportação). */
object LyricBackground {
    fun render(context: Context, v: LyricVideo, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val img = v.imageUri?.let { loadImage(context, Uri.parse(it), w, h) }
        if (img != null) {
            val src = if (v.blur) blur(img) else img
            // preenche cortando o excesso (centralizado)
            val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
            val sw = (w / scale).toInt(); val sh = (h / scale).toInt()
            val sx = (src.width - sw) / 2; val sy = (src.height - sh) / 2
            c.drawBitmap(src, Rect(sx, sy, sx + sw, sy + sh), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            if (v.dim > 0f) c.drawColor(android.graphics.Color.argb((v.dim.coerceIn(0f, 0.9f) * 255).toInt(), 0, 0, 0))
        } else {
            val p = LyricPresets.byId(v.presetId)
            val paint = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), p.top, p.bottom, Shader.TileMode.CLAMP) }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        }
        return out
    }

    /** Salva o fundo em PNG no tamanho do vídeo (para o exportador). */
    fun file(context: Context, v: LyricVideo): File {
        val dir = File(context.cacheDir, "lyric").apply { mkdirs() }
        val f = File(dir, "bg_${v.hashCode().toUInt()}_${v.aspect.w}x${v.aspect.h}.png")
        if (!f.exists()) {
            val b = render(context, v, v.aspect.w, v.aspect.h)
            FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            b.recycle()
        }
        return f
    }

    private fun loadImage(context: Context, uri: Uri, w: Int, h: Int): Bitmap? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var sample = 1
        while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }.getOrNull()

    /** Desfoque barato: reduz muito e amplia de volta, duas vezes. */
    private fun blur(b: Bitmap): Bitmap {
        val small = Bitmap.createScaledBitmap(b, maxOf(1, b.width / 24), maxOf(1, b.height / 24), true)
        val mid = Bitmap.createScaledBitmap(small, maxOf(1, b.width / 6), maxOf(1, b.height / 6), true)
        return Bitmap.createScaledBitmap(mid, b.width, b.height, true)
    }
}
