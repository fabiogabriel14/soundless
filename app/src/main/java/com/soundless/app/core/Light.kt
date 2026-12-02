package com.soundless.app.core

import org.json.JSONObject

/**
 * Luz de estúdio do vídeo. A IA acha a pessoa (recorte) e o formato do corpo; a partir
 * disso cada luz age como luz de verdade:
 * - principal: ilumina o lado da pessoa virado para ela e projeta a sombra dela na parede;
 * - preenchimento: clareia o lado oposto (suaviza a sombra no rosto);
 * - recorte: luz de trás que contorna a borda da pessoa e a separa do fundo;
 * - fundo: luz apontada para a parede atrás, em círculo suave.
 * O ambiente escurece a cena de leve para as luzes aparecerem, como num estúdio.
 * Ângulos em graus no plano da imagem: 0 = da direita, 90 = de cima, 180 = da esquerda.
 */
data class StudioLight(
    val on: Boolean = false,
    val presetId: String = "estudio",
    /** Quanto a cena original escurece (0 = nada, 1 = só as luzes). */
    val ambient: Float = 0.3f,
    // principal
    val keyAngle: Float = 135f,
    /** 0 = de lado (rasante), 1 = de frente. */
    val keyFront: Float = 0.45f,
    val keyPower: Float = 0.75f,
    val keyColor: Int = 0xFFFFF1DC.toInt(),
    /** 0 = luz dura (sombra marcada) · 1 = luz suave. */
    val keySoft: Float = 0.5f,
    // preenchimento
    val fillPower: Float = 0.25f,
    val fillColor: Int = 0xFFDCE8FF.toInt(),
    // recorte
    val rimAngle: Float = 30f,
    val rimPower: Float = 0.6f,
    val rimColor: Int = 0xFFFFFFFF.toInt(),
    // fundo (parede)
    val backPower: Float = 0.45f,
    val backColor: Int = 0xFFFFB36B.toInt(),
    /** Centro da luz na parede (0..1 do quadro) e tamanho do círculo. */
    val backX: Float = 0.7f,
    val backY: Float = 0.3f,
    val backSize: Float = 0.45f,
    /** Sombra da pessoa na parede (luz principal). */
    val shadow: Float = 0.55f,
    /** Distância da pessoa até a parede (quanto a sombra se afasta). */
    val wallDistance: Float = 0.35f,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("on", on); put("p", presetId); put("amb", ambient.toDouble())
        put("ka", keyAngle.toDouble()); put("kf", keyFront.toDouble()); put("kp", keyPower.toDouble()); put("kc", keyColor); put("ks", keySoft.toDouble())
        put("fp", fillPower.toDouble()); put("fc", fillColor)
        put("ra", rimAngle.toDouble()); put("rp", rimPower.toDouble()); put("rc", rimColor)
        put("bp", backPower.toDouble()); put("bc", backColor); put("bx", backX.toDouble()); put("by", backY.toDouble()); put("bs", backSize.toDouble())
        put("sh", shadow.toDouble()); put("wd", wallDistance.toDouble())
    }

    companion object {
        fun fromJson(o: JSONObject?): StudioLight {
            val d = StudioLight()
            if (o == null) return d
            fun f(k: String, v: Float) = o.optDouble(k, v.toDouble()).toFloat()
            return StudioLight(
                on = o.optBoolean("on", false), presetId = o.optString("p", d.presetId), ambient = f("amb", d.ambient),
                keyAngle = f("ka", d.keyAngle), keyFront = f("kf", d.keyFront), keyPower = f("kp", d.keyPower), keyColor = o.optInt("kc", d.keyColor), keySoft = f("ks", d.keySoft),
                fillPower = f("fp", d.fillPower), fillColor = o.optInt("fc", d.fillColor),
                rimAngle = f("ra", d.rimAngle), rimPower = f("rp", d.rimPower), rimColor = o.optInt("rc", d.rimColor),
                backPower = f("bp", d.backPower), backColor = o.optInt("bc", d.backColor), backX = f("bx", d.backX), backY = f("by", d.backY), backSize = f("bs", d.backSize),
                shadow = f("sh", d.shadow), wallDistance = f("wd", d.wallDistance),
            )
        }
    }
}

data class LightPreset(val id: String, val name: String, val note: String, val light: StudioLight)

object LightPresets {
    private const val WARM = 0xFFFFE2BF.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    val all = listOf(
        LightPreset("estudio", "Estúdio", "Principal suave de um lado, recorte do outro e luz quente na parede.", StudioLight(on = true)),
        LightPreset("rembrandt", "Rembrandt", "Luz alta a 45°, sombra marcada no rosto, fundo escuro. Clássico de retrato.",
            StudioLight(on = true, presetId = "rembrandt", ambient = 0.5f, keyAngle = 140f, keyFront = 0.35f, keyPower = 0.95f, keySoft = 0.25f,
                fillPower = 0.08f, rimPower = 0.25f, backPower = 0.15f, backColor = 0xFF8A6A4A.toInt(), shadow = 0.75f)),
        LightPreset("borboleta", "Beleza", "Luz de frente e de cima, pele uniforme, brilho suave no contorno.",
            StudioLight(on = true, presetId = "borboleta", ambient = 0.2f, keyAngle = 90f, keyFront = 0.8f, keyPower = 0.6f, keySoft = 0.85f,
                fillPower = 0.4f, rimAngle = 90f, rimPower = 0.45f, backPower = 0.35f, backColor = 0xFFFFD6E8.toInt(), backX = 0.5f, backY = 0.25f, shadow = 0.25f)),
        LightPreset("contraluz", "Contraluz", "Luz forte atrás: contorno brilhante e frente na penumbra.",
            StudioLight(on = true, presetId = "contraluz", ambient = 0.45f, keyAngle = 60f, keyFront = 0.2f, keyPower = 0.3f, fillPower = 0.12f,
                rimAngle = 70f, rimPower = 1f, rimColor = WARM, backPower = 0.7f, backColor = WARM, backX = 0.5f, backY = 0.2f, backSize = 0.6f, shadow = 0.3f)),
        LightPreset("neon", "Neon", "Recorte magenta, parede ciano, principal fria. Estilo gamer/noite.",
            StudioLight(on = true, presetId = "neon", ambient = 0.55f, keyAngle = 20f, keyFront = 0.35f, keyPower = 0.6f, keyColor = 0xFF9FD8FF.toInt(),
                fillPower = 0.15f, fillColor = 0xFFFF7AE0.toInt(), rimAngle = 160f, rimPower = 0.95f, rimColor = 0xFFFF3DCB.toInt(),
                backPower = 0.75f, backColor = 0xFF22D3EE.toInt(), backX = 0.25f, backY = 0.35f, shadow = 0.45f)),
        LightPreset("por_do_sol", "Pôr do sol", "Luz baixa e laranja de lado, sombra longa na parede.",
            StudioLight(on = true, presetId = "por_do_sol", ambient = 0.35f, keyAngle = 170f, keyFront = 0.3f, keyPower = 0.9f, keyColor = 0xFFFFA25A.toInt(), keySoft = 0.4f,
                fillPower = 0.18f, fillColor = 0xFF8FB2FF.toInt(), rimAngle = 15f, rimPower = 0.55f, rimColor = 0xFFFFC27A.toInt(),
                backPower = 0.4f, backColor = 0xFFFF8A3D.toInt(), backX = 0.2f, backY = 0.55f, shadow = 0.7f, wallDistance = 0.5f)),
        LightPreset("noir", "Noir", "Uma luz dura e mais nada: muito contraste e sombra recortada.",
            StudioLight(on = true, presetId = "noir", ambient = 0.7f, keyAngle = 150f, keyFront = 0.3f, keyPower = 1f, keyColor = WHITE, keySoft = 0.05f,
                fillPower = 0f, rimPower = 0.2f, backPower = 0.2f, backColor = WHITE, backX = 0.8f, backY = 0.2f, backSize = 0.3f, shadow = 0.9f)),
        LightPreset("janela", "Janela", "Luz natural e suave vinda de uma janela ao lado.",
            StudioLight(on = true, presetId = "janela", ambient = 0.15f, keyAngle = 175f, keyFront = 0.5f, keyPower = 0.55f, keyColor = 0xFFF2F6FF.toInt(), keySoft = 0.95f,
                fillPower = 0.3f, rimPower = 0.25f, backPower = 0.2f, backColor = 0xFFEAF2FF.toInt(), backX = 0.15f, backY = 0.4f, shadow = 0.3f)),
    )

    fun byId(id: String) = all.firstOrNull { it.id == id }
}
