package com.soundless.app.vedit

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Filtros de cor. Cada filtro é uma função de cor (0..1) que vira uma LUT 3D para a GPU;
 * a mesma função gera as miniaturas de prévia na lista de filtros.
 */
object Filters {
    class Filter(val id: String, val name: String, val group: String, val fn: (FloatArray) -> Unit)

    private fun clamp(v: Float) = v.coerceIn(0f, 1f)
    private fun luma(c: FloatArray) = 0.299f * c[0] + 0.587f * c[1] + 0.114f * c[2]

    private fun sat(c: FloatArray, k: Float) {
        val l = luma(c)
        for (i in 0..2) c[i] = clamp(l + (c[i] - l) * k)
    }

    private fun contrast(c: FloatArray, k: Float, pivot: Float = 0.5f) {
        for (i in 0..2) c[i] = clamp(pivot + (c[i] - pivot) * k)
    }

    private fun curve(c: FloatArray, lift: Float, gamma: Float, gain: Float) {
        for (i in 0..2) c[i] = clamp((lift + c[i] * (gain - lift)).coerceAtLeast(0f).pow(gamma))
    }

    private fun tint(c: FloatArray, r: Float, g: Float, b: Float) {
        c[0] = clamp(c[0] * r); c[1] = clamp(c[1] * g); c[2] = clamp(c[2] * b)
    }

    /** Sombras puxadas para uma cor e altas luzes para outra (split toning). */
    private fun split(c: FloatArray, sh: FloatArray, hi: FloatArray, amount: Float) {
        val l = luma(c)
        for (i in 0..2) c[i] = clamp(c[i] + (sh[i] * (1f - l) + hi[i] * l) * amount)
    }

    private fun bw(c: FloatArray) {
        val l = luma(c); c[0] = l; c[1] = l; c[2] = l
    }

    val all: List<Filter> = listOf(
        // Vida
        Filter("vivid", "Vívido", "Vida") { sat(it, 1.35f); contrast(it, 1.1f) },
        Filter("fresh", "Fresco", "Vida") { tint(it, 0.97f, 1.03f, 1.04f); sat(it, 1.15f); curve(it, 0.02f, 0.95f, 1f) },
        Filter("warm", "Quente", "Vida") { tint(it, 1.08f, 1.02f, 0.9f); sat(it, 1.08f) },
        Filter("cool", "Frio", "Vida") { tint(it, 0.92f, 1.0f, 1.1f) },
        Filter("sunset", "Pôr do sol", "Vida") { split(it, floatArrayOf(0.02f, -0.02f, 0.06f), floatArrayOf(0.1f, 0.04f, -0.08f), 1f); sat(it, 1.1f) },
        Filter("pink", "Rosado", "Vida") { tint(it, 1.06f, 0.97f, 1.03f); curve(it, 0.03f, 0.95f, 1f) },
        Filter("food", "Comida", "Vida") { tint(it, 1.05f, 1.02f, 0.94f); sat(it, 1.25f); contrast(it, 1.06f) },
        // Cinema
        Filter("teal", "Cinema", "Cinema") { split(it, floatArrayOf(-0.05f, 0.03f, 0.08f), floatArrayOf(0.08f, 0.03f, -0.05f), 1f); contrast(it, 1.12f); sat(it, 0.95f) },
        Filter("drama", "Dramático", "Cinema") { contrast(it, 1.3f); sat(it, 0.85f); curve(it, 0f, 1.08f, 1f) },
        Filter("matte", "Fosco", "Cinema") { curve(it, 0.08f, 1f, 0.95f); sat(it, 0.9f) },
        Filter("moody", "Sombrio", "Cinema") { curve(it, 0.02f, 1.15f, 0.95f); tint(it, 0.95f, 0.98f, 1.05f); sat(it, 0.8f) },
        Filter("blockbuster", "Ação", "Cinema") { split(it, floatArrayOf(-0.03f, 0.04f, 0.09f), floatArrayOf(0.1f, 0.05f, -0.04f), 1.2f); contrast(it, 1.2f) },
        Filter("night", "Noite", "Cinema") { tint(it, 0.85f, 0.95f, 1.15f); curve(it, 0f, 1.1f, 0.95f) },
        // Retrô
        Filter("vintage", "Vintage", "Retrô") { curve(it, 0.06f, 1f, 0.94f); tint(it, 1.06f, 1.0f, 0.86f); sat(it, 0.8f) },
        Filter("sepia", "Sépia", "Retrô") { val l = luma(it); it[0] = clamp(l * 1.07f + 0.08f); it[1] = clamp(l * 0.95f + 0.04f); it[2] = clamp(l * 0.75f) },
        Filter("faded", "Desbotado", "Retrô") { curve(it, 0.1f, 0.95f, 0.92f); sat(it, 0.7f) },
        Filter("70s", "Anos 70", "Retrô") { tint(it, 1.1f, 1.0f, 0.8f); curve(it, 0.05f, 1f, 0.95f); sat(it, 0.9f) },
        Filter("polar", "Polaroide", "Retrô") { curve(it, 0.07f, 0.92f, 0.97f); split(it, floatArrayOf(0f, 0.03f, 0.05f), floatArrayOf(0.05f, 0.03f, -0.03f), 1f) },
        Filter("film", "Filme", "Retrô") { contrast(it, 1.08f); split(it, floatArrayOf(0f, 0.02f, 0.04f), floatArrayOf(0.04f, 0.02f, -0.02f), 1f); sat(it, 0.88f) },
        // P&B
        Filter("bw", "P&B", "P&B") { bw(it) },
        Filter("noir", "Noir", "P&B") { bw(it); contrast(it, 1.4f) },
        Filter("silver", "Prata", "P&B") { bw(it); curve(it, 0.05f, 0.9f, 0.95f); tint(it, 0.98f, 1f, 1.03f) },
        Filter("soft_bw", "P&B suave", "P&B") { bw(it); contrast(it, 0.85f) },
    )

    fun byId(id: String?) = all.firstOrNull { it.id == id }

    val groups get() = all.map { it.group }.distinct()

    /** Aplica o filtro (com intensidade) a uma cor RGB 0..1. */
    fun apply(f: Filter, rgb: FloatArray, amount: Float) {
        val r0 = rgb[0]; val g0 = rgb[1]; val b0 = rgb[2]
        f.fn(rgb)
        rgb[0] = r0 + (rgb[0] - r0) * amount
        rgb[1] = g0 + (rgb[1] - g0) * amount
        rgb[2] = b0 + (rgb[2] - b0) * amount
    }

    /** Cubo N×N×N (ARGB) para a LUT da GPU, já misturado com a intensidade. */
    fun cube(f: Filter, amount: Float, n: Int = 17): Array<Array<IntArray>> {
        val c = FloatArray(3)
        return Array(n) { r ->
            Array(n) { g ->
                IntArray(n) { b ->
                    c[0] = r / (n - 1f); c[1] = g / (n - 1f); c[2] = b / (n - 1f)
                    apply(f, c, amount)
                    (0xFF shl 24) or ((c[0] * 255).toInt().coerceIn(0, 255) shl 16) or
                        ((c[1] * 255).toInt().coerceIn(0, 255) shl 8) or (c[2] * 255).toInt().coerceIn(0, 255)
                }
            }
        }
    }

    /** Miniatura de prévia do filtro (CPU, para a lista). */
    fun preview(src: Bitmap, f: Filter?, amount: Float = 1f): Bitmap {
        if (f == null) return src
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val c = FloatArray(3)
        for (i in px.indices) {
            val p = px[i]
            c[0] = ((p shr 16) and 0xFF) / 255f; c[1] = ((p shr 8) and 0xFF) / 255f; c[2] = (p and 0xFF) / 255f
            apply(f, c, amount)
            px[i] = (p and (0xFF shl 24)) or ((c[0] * 255).toInt().coerceIn(0, 255) shl 16) or
                ((c[1] * 255).toInt().coerceIn(0, 255) shl 8) or (c[2] * 255).toInt().coerceIn(0, 255)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    @Suppress("unused")
    private fun mix(a: Float, b: Float, k: Float) = a + (b - a) * max(0f, min(1f, k))
}
