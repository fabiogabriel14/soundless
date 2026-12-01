package com.soundless.app.data

import android.content.Context
import java.io.File

/**
 * Limpa sobras de versões anteriores que só ocupam espaço: projetos do editor de vídeo
 * (removido), quadros congelados, cache de estabilização, modelo antigo de separação
 * e downloads/exportações interrompidos.
 */
object Housekeeping {
    fun run(context: Context) {
        val files = context.filesDir
        val cache = context.cacheDir
        listOf(
            File(files, "vprojects"), File(files, "freeze"), File(cache, "stab"),
            File(files, "models/UVR-MDX-NET-Voc_FT.onnx"), File(files, "models/UVR-MDX-NET-Voc_FT.onnx.part"),
            File(files, "models/parakeet.tar.bz2"),
        ).forEach { runCatching { it.deleteRecursively() } }
        val old = System.currentTimeMillis() - 24L * 3600_000
        // exportações e temporários que ficaram para trás (app fechado no meio)
        cache.listFiles()?.filter { f ->
            f.isFile && f.lastModified() < old && (f.name.startsWith("export_") || f.name.endsWith(".tmp") || f.name.endsWith(".part"))
        }?.forEach { runCatching { it.delete() } }
        // montagens interrompidas
        MontageStore.dir(context).listFiles()?.filter { it.name.startsWith("tmp_") && it.lastModified() < old }?.forEach { runCatching { it.delete() } }
        // temporários da IA de áudio
        File(cache, "ai").walkTopDown().filter { it.isFile && (it.name.endsWith(".tmp") || it.name == "native.pcm") && it.lastModified() < old }
            .forEach { runCatching { it.delete() } }
        // fundos de vídeo com letra antigos
        File(cache, "lyric").listFiles()?.sortedByDescending { it.lastModified() }?.drop(6)?.forEach { runCatching { it.delete() } }
    }
}
