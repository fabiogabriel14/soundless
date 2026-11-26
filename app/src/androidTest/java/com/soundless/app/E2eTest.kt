package com.soundless.app

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.soundless.app.ai.AiAudioEngine
import com.soundless.app.ai.AiSettings
import com.soundless.app.core.CleanSettings
import com.soundless.app.core.Engine
import com.soundless.app.core.ExportFormat
import com.soundless.app.core.ExportOptions
import com.soundless.app.core.LyricVideo
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.RenderRequest
import com.soundless.app.core.SubWord
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.core.TrimRange
import com.soundless.app.export.ExportRunner
import com.soundless.app.media.MediaProbe
import com.soundless.app.subtitles.ModelManager
import com.soundless.app.subtitles.SubTranslator
import com.soundless.app.subtitles.Transcriber
import com.soundless.app.subtitles.WhisperModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import kotlin.math.sqrt

/**
 * Fluxos reais, rodados no emulador do CI antes de cada versão. Tudo que importa vai
 * para o logcat com a etiqueta "E2E" (texto reconhecido, traduções, tempos).
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class E2eTest {
    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun log(msg: String) = Log.i("E2E", msg)

    private fun asset(name: String): File {
        val f = File(ctx.cacheDir, "e2e_$name")
        if (!f.exists()) InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { i -> f.outputStream().use { i.copyTo(it) } }
        return f
    }

    private fun media(f: File): MediaInfo = MediaProbe.probe(ctx, Uri.fromFile(f))

    private fun words(text: String, startMs: Long = 0, stepMs: Long = 300): List<SubWord> =
        text.split(' ').mapIndexed { i, w -> SubWord(w, startMs + i * stepMs, startMs + i * stepMs + stepMs - 40) }

    private inline fun <T> timed(label: String, f: () -> T): T {
        val t0 = System.currentTimeMillis()
        val r = f()
        log("$label: ${System.currentTimeMillis() - t0} ms")
        return r
    }

    @Test
    fun a1_detectLanguage() {
        val en = SubTranslator.detectLanguage("Ask not what your country can do for you, ask what you can do for your country")
        val pt = SubTranslator.detectLanguage("Não pergunte o que o seu país pode fazer por você, pergunte o que você pode fazer pelo seu país")
        log("detect en=$en pt=$pt")
        assertEquals("en", en)
        assertEquals("pt", pt)
    }

    @Test
    fun a2_translateSwitchAndBack() = runBlocking {
        val text = "Ask not what your country can do for you. Ask what you can do for your country."
        val doc = SubtitleDoc(words(text), language = "auto")
        val pt = timed("traduzir en→pt") { SubTranslator.translate(doc, "pt", SubTranslator.Mode.Replace) { _, _ -> } }
        log("pt: " + pt.words.joinToString(" ") { it.text } + " · falhas=${SubTranslator.lastFailures}")
        assertEquals("pt", pt.language)
        assertEquals("en", pt.sourceLanguage)
        assertTrue(pt.words.isNotEmpty())
        assertEquals(0, SubTranslator.lastFailures)
        val es = timed("trocar pt→es (parte do original)") { SubTranslator.translate(pt, "es", SubTranslator.Mode.Replace) { _, _ -> } }
        log("es: " + es.words.joinToString(" ") { it.text })
        assertEquals("en", es.sourceLanguage)
        assertEquals(0, SubTranslator.lastFailures)
        val back = SubTranslator.translate(es, "en", SubTranslator.Mode.Replace) { _, _ -> }
        assertEquals(text, back.words.joinToString(" ") { it.text })
        val bi = SubTranslator.translate(doc, "pt", SubTranslator.Mode.Bilingual) { _, _ -> }
        val cues = bi.cues()
        val missing = cues.count { bi.translationIndexFor(it) == null }
        log("bilíngue: ${bi.translation.map { it.text }} · blocos sem tradução=$missing de ${cues.size}")
        assertEquals(0, missing)
    }

    @Test
    fun b1_parakeetTranscribes() = runBlocking {
        val models = ModelManager(ctx)
        if (!models.isReady(WhisperModel.Parakeet)) timed("baixar Parakeet") { models.download(WhisperModel.Parakeet) { } }
        val m = media(asset("en.wav"))
        val res = timed("transcrever ${m.durationMs} ms (Parakeet)") {
            Transcriber(ctx).run(m, CleanSettings(), TrimRange(), WhisperModel.Parakeet, models.file(WhisperModel.Parakeet), "auto") { _, _ -> }
        }
        val text = res.words.joinToString(" ") { it.text }
        log("Parakeet: $text")
        log("tempos: " + res.words.joinToString(" ") { "${it.text}@${it.startMs}" })
        assertTrue(text.lowercase().contains("country"))
    }

    @Test
    fun c1_separationAndStudio() = runBlocking {
        val engine = AiAudioEngine(ctx)
        val m = media(asset("en.wav"))
        for (s in listOf(AiSettings(separate = true, voice = 1f, music = 0f), AiSettings(studio = true))) {
            for (model in engine.needed(s)) if (!engine.isReady(model)) timed("baixar ${model.label}") { engine.download(model) { } }
            val f = timed("IA ${if (s.separate) "separação" else "estúdio"}") { engine.render(m, s) { _, _ -> } }
            val rms = wavRms(f)
            log("IA ${if (s.separate) "separação" else "estúdio"}: ${f.length()} bytes, rms=$rms")
            assertTrue(f.length() > 100_000)
            assertTrue("áudio da IA saiu mudo", rms > 0.005)
        }
    }

    @Test
    fun c2_musicModeTranscribesVocals() = runBlocking {
        val models = ModelManager(ctx)
        if (!models.isReady(WhisperModel.Parakeet)) models.download(WhisperModel.Parakeet) { }
        val engine = AiAudioEngine(ctx)
        val m = media(asset("en.wav"))
        val vocals = engine.render(m, AiSettings(separate = true, voice = 1f, music = 0f)) { _, _ -> }
        val vm = m.copy(uri = Uri.fromFile(vocals), sampleRate = 48000, channels = 2)
        val res = Transcriber(ctx).run(vm, CleanSettings().copy(engine = Engine.Off), TrimRange(), WhisperModel.Parakeet, models.file(WhisperModel.Parakeet), "auto", music = true) { _, _ -> }
        val text = res.words.joinToString(" ") { it.text }
        log("modo música: $text")
        assertTrue(text.lowercase().contains("country"))
    }

    @Test
    fun d1_lyricVideoExport() = runBlocking {
        val m = media(asset("en.wav"))
        val doc = SubtitleDoc(words("Ask not what your country can do for you", 200, 400), language = "en")
        val req = RenderRequest(
            m, CleanSettings(), ExportOptions(format = ExportFormat.Mp4), TrimRange(), null, doc, true, false,
            lyric = LyricVideo(enabled = true),
        )
        val fonts = (ctx.applicationContext as SoundlessApp).container.fonts
        val out = kotlinx.coroutines.withTimeout(300_000) { timed("exportar vídeo com letra") { ExportRunner(ctx, fonts).run(req) { } } }
        val uri = out.outputs.first().uri
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        val mimes = (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
        val dur = (0 until ex.trackCount).maxOf { ex.getTrackFormat(it).getLong(MediaFormat.KEY_DURATION) }
        ex.release()
        log("vídeo com letra: faixas=$mimes duração=${dur / 1000} ms")
        assertTrue(mimes.any { it?.startsWith("video/") == true })
        assertTrue(mimes.any { it?.startsWith("audio/") == true })
        assertTrue(dur / 1000 > m.durationMs - 500)
    }

    /** Vídeo com muitos cortes e legenda queimada: antes cada trecho alocava um quadro inteiro (estourava a memória). */
    @Test
    fun d2_videoExportManyCutsMemory() = runBlocking {
        val fonts = (ctx.applicationContext as SoundlessApp).container.fonts
        // 1) gera um vídeo de teste (o próprio vídeo com letra)
        val m0 = media(asset("en.wav"))
        val doc = SubtitleDoc(words("Ask not what your country can do for you ask what you can do", 100, 250), language = "en")
        val lyric = ExportRunner(ctx, fonts).run(
            RenderRequest(m0, CleanSettings(), ExportOptions(format = ExportFormat.Mp4), TrimRange(), null, doc, true, false, lyric = LyricVideo(enabled = true)),
        ) { }
        val src = File(ctx.cacheDir, "e2e_video.mp4")
        ctx.contentResolver.openInputStream(lyric.outputs.first().uri)!!.use { i -> src.outputStream().use { i.copyTo(it) } }
        val m = media(src)
        log("vídeo de teste: ${m.width}x${m.height} ${m.durationMs} ms hasVideo=${m.hasVideo}")
        // 2) exporta com 30 cortes + legenda queimada + mixer
        val keep = (0 until 30).map { k -> (k * 120L)..(k * 120L + 90L) }.filter { it.last < m.durationMs }
        val rt = Runtime.getRuntime()
        var peak = 0L
        val watcher = Thread { while (!Thread.currentThread().isInterrupted) { peak = maxOf(peak, rt.totalMemory() - rt.freeMemory()); try { Thread.sleep(50) } catch (e: InterruptedException) { break } } }
        watcher.start()
        val mix = com.soundless.app.core.MixPresets.all.first { it.id == "condenser" }.apply(CleanSettings())
        val out = try {
            kotlinx.coroutines.withTimeout(300_000) {
                timed("exportar vídeo com ${keep.size} cortes") {
                    ExportRunner(ctx, fonts).run(RenderRequest(m, mix, ExportOptions(format = ExportFormat.Mp4), TrimRange(), null, doc, true, false, keep = keep)) { }
                }
            }
        } finally { watcher.interrupt() }
        log("memória Java no pico: ${peak / 1_048_576} MB (limite ${rt.maxMemory() / 1_048_576} MB)")
        assertTrue(out.outputs.isNotEmpty())
        assertTrue("memória demais: ${peak / 1_048_576} MB", peak < 160L * 1_048_576)
    }

    /** Mixer: cada som pronto gera áudio válido (sem NaN, sem estourar) e o reverb deixa cauda. */
    @Test
    fun e1_mixerPresets() {
        for (p in com.soundless.app.core.MixPresets.all) {
            val s = p.apply(CleanSettings())
            val chain = com.soundless.app.engine.PostChain(2).also { it.configure(s) }
            val n = 48_000
            val buf = FloatArray(n * 2) { i -> val t = i / 2; if (t < n / 2) (0.3 * kotlin.math.sin(2 * Math.PI * 220 * t / 48_000.0)).toFloat() else 0f }
            chain.process(buf, n)
            val finite = buf.all { it.isFinite() }
            val peak = buf.maxOf { kotlin.math.abs(it) }
            val tail = (n / 2 + 2400 until n / 2 + 24_000).maxOf { kotlin.math.abs(buf[it * 2]) }
            log("mixer ${p.id}: pico=%.3f cauda=%.4f".format(peak, tail))
            assertTrue("${p.id}: NaN", finite)
            assertTrue("${p.id}: estourou", peak <= 1.0f)
            if (s.reverb > 0f) assertTrue("${p.id}: sem reverb", tail > 0.001f)
        }
    }

    /** Mixer em voz de verdade: quanto cada som pronto muda o áudio (tem que ser audível). */
    @Test
    fun e2_mixerIsAudible() {
        val b = asset("en.wav").readBytes()
        val n = (b.size - 44) / 2
        val voice = FloatArray(n) { i -> ((b[44 + 2 * i + 1].toInt() shl 8) or (b[44 + 2 * i].toInt() and 0xFF)).toShort() / 32768f }
        for (p in com.soundless.app.core.MixPresets.all.filter { it.id != "natural" }) {
            val s = p.apply(CleanSettings())
            val chain = com.soundless.app.engine.PostChain(1).also { it.configure(s) }
            val buf = voice.copyOf()
            chain.process(buf, n)
            var d = 0.0; var e = 0.0
            for (i in 0 until n) { val x = voice[i].toDouble(); val y = buf[i].toDouble(); d += (y - x) * (y - x); e += x * x }
            val diffDb = 10 * kotlin.math.log10(d / e.coerceAtLeast(1e-12))
            log("mixer ${p.id}: diferença do original = %.1f dB".format(diffDb))
            assertTrue("${p.id}: quase não muda (%.1f dB)".format(diffDb), diffDb > -14)
        }
    }

    private fun wavRms(f: File): Double {
        val b = f.readBytes()
        var acc = 0.0
        var n = 0
        var i = 44
        while (i + 1 < b.size) {
            val v = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)).toShort() / 32768.0
            acc += v * v; n++; i += 2
        }
        return sqrt(acc / n.coerceAtLeast(1))
    }
}
