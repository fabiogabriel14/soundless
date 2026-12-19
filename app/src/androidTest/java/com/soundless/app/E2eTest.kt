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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import com.soundless.app.ui.editor.withTotal
import kotlin.math.abs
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

    /**
     * "Som da voz" com a limpeza de ruído LIGADA (como o usuário usa): exporta o mesmo áudio
     * com o estilo Natural e com outros estilos e mede a diferença no arquivo final.
     */
    @Test
    fun e3_mixerWithCleanerExport() = runBlocking {
        val m = media(asset("en.wav"))
        val runner = ExportRunner(ctx, (ctx.applicationContext as SoundlessApp).container.fonts)
        fun pcm24(f: java.io.InputStream): FloatArray {
            val b = f.readBytes()
            val ch = ((b[23].toInt() and 0xFF) shl 8) or (b[22].toInt() and 0xFF)
            val bits = ((b[35].toInt() and 0xFF) shl 8) or (b[34].toInt() and 0xFF)
            val bps = bits / 8
            val n = (b.size - 44) / (bps * ch)
            return FloatArray(n) { i ->
                val at = 44 + i * bps * ch
                if (bits == 24) (((b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or (b[at + 2].toInt() shl 16)) / 8_388_608f)
                else ((((b[at + 1].toInt()) shl 8) or (b[at].toInt() and 0xFF)).toShort() / 32768f)
            }
        }
        suspend fun render(s: CleanSettings): FloatArray {
            val r = runner.run(RenderRequest(m, s, ExportOptions(format = ExportFormat.Wav), TrimRange(), null, null, false, false)) { }
            return ctx.contentResolver.openInputStream(r.outputs.first().uri)!!.use { pcm24(it) }
        }
        // encorpar: um 120 Hz puro passa a ter harmônicos em 240/360 Hz
        run {
            val pc = com.soundless.app.engine.PostChain(1)
            fun bandRatio(full: Float): Double {
                pc.configure(CleanSettings(fullness = full, leveling = 0f, limiter = false)); pc.reset()
                val n = 48000; val b = FloatArray(n) { (0.2 * kotlin.math.sin(2 * Math.PI * 120 * it / 48000.0)).toFloat() }
                pc.process(b, n)
                fun goertzel(f: Double): Double { val w = 2 * Math.PI * f / 48000; val c = 2 * kotlin.math.cos(w); var s1 = 0.0; var s2 = 0.0
                    for (i in 12000 until n) { val s0 = b[i] + c * s1 - s2; s2 = s1; s1 = s0 }; return s1 * s1 + s2 * s2 - c * s1 * s2 }
                return 10 * kotlin.math.log10((goertzel(240.0) + goertzel(360.0)) / goertzel(120.0) + 1e-12)
            }
            val off = bandRatio(0f); val on = bandRatio(80f)
            log("encorpar: harmônicos %.1f dB → %.1f dB".format(off, on))
            assertTrue("encorpar não gera harmônicos", on - off > 20)
        }
        val base = CleanSettings() // limpeza de ruído no padrão (IA ligada)
        log("motor da limpeza: ${base.engine}")
        val natural = render(base)
        for (id in listOf("condenser", "radio", "warm", "phone")) {
            val p = com.soundless.app.core.MixPresets.all.first { it.id == id }
            val out = render(p.apply(base))
            val n = minOf(out.size, natural.size)
            var d = 0.0; var e = 0.0
            for (i in 0 until n) { val x = natural[i].toDouble(); val y = out[i].toDouble(); d += (y - x) * (y - x); e += x * x }
            val diffDb = 10 * kotlin.math.log10(d / e.coerceAtLeast(1e-12))
            log("som da voz '$id' com limpeza ligada: diferença = %.1f dB".format(diffDb))
            assertTrue("$id quase não muda o som (%.1f dB)".format(diffDb), diffDb > -10)
        }
    }

    /**
     * Parede 3D: a caixa de seleção (e o toque) tem que cair em cima do texto desenhado,
     * com a perspectiva e com o cenário andando. Antes ficava no lugar "reto".
     */
    @Test
    fun f9s_wall3dSelectionBox() {
        val outDir = File(ctx.filesDir, "e2e_frames").apply { mkdirs() }
        val rr = com.soundless.app.subtitles.SubtitleRenderer((ctx.applicationContext as SoundlessApp).container.fonts)
        val W = 540; val H = 960
        val base = SubtitleDoc(words("cervejaria maloca", 0, 600))
        val doc = base.copy(style = base.style.copy(wall3d = true, positionY = 0.75f, animation = com.soundless.app.core.SubAnimation.None, color = android.graphics.Color.WHITE, activeColor = android.graphics.Color.WHITE, strokePct = 0f, shadow = false))
        // cenário que andou 12% para a esquerda e 6% para cima desde o começo da legenda
        val scene: (Long, FloatArray) -> Boolean = { ms, out -> out[0] = -0.12f * ms / 1000f; out[1] = -0.06f * ms / 1000f; true }
        val sheet = android.graphics.Bitmap.createBitmap(W * 2, H, android.graphics.Bitmap.Config.ARGB_8888)
        listOf<((Long, FloatArray) -> Boolean)?>(null, scene).forEachIndexed { k, sc ->
            val bmp = android.graphics.Bitmap.createBitmap(W, H, android.graphics.Bitmap.Config.ARGB_8888)
            bmp.eraseColor(android.graphics.Color.BLACK)
            val c = android.graphics.Canvas(bmp)
            val boxes = rr.draw(c, W, H, doc, doc.cues(), 900, scene = sc)
            // caixa do que foi desenhado de verdade
            var l = W; var t = H; var r = -1; var b = -1
            for (y in 0 until H step 2) for (x in 0 until W step 2) if ((bmp.getPixel(x, y) and 0xFF) > 60) { l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); b = maxOf(b, y) }
            val u = android.graphics.RectF(boxes.first().rect); boxes.forEach { u.union(it.rect) }
            val ink = android.graphics.RectF(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
            val inter = android.graphics.RectF()
            val iou = if (inter.setIntersect(u, ink)) inter.width() * inter.height() / (u.width() * u.height() + ink.width() * ink.height() - inter.width() * inter.height()) else 0f
            log("parede 3D ${if (sc == null) "parada" else "andando"}: seleção $u, texto $ink, IoU %.2f".format(iou))
            c.drawRect(u, android.graphics.Paint().apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = 3f; color = 0xFFFFC107.toInt() })
            android.graphics.Canvas(sheet).drawBitmap(bmp, (k * W).toFloat(), 0f, null)
            assertTrue("seleção fora do texto na parede 3D (IoU $iou)", iou > 0.7f)
            // tocar no meio do texto acha uma palavra
            assertNotNull("toque no texto não achou palavra", rr.hitTest(boxes, ink.centerX(), ink.centerY(), 10f))
        }
        File(outDir, "parede3d_selecao.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
    }

    /** Parede 3D com letra enorme: o bloco desenhado cabe na tela, então dá para arrastar. */
    @Test
    fun f9v_wall3dBigFits() {
        val rr = com.soundless.app.subtitles.SubtitleRenderer((ctx.applicationContext as SoundlessApp).container.fonts)
        val W = 540; val H = 960
        val base = SubtitleDoc(words("CERVEJARIA MALOCA", 0, 600))
        for (ang in listOf(-25f, 0f, 25f)) {
            val doc = base.copy(style = base.style.copy(wall3d = true, wallAngle = ang, sizePct = 14f, positionX = 0.8f))
            val bmp = android.graphics.Bitmap.createBitmap(W, H, android.graphics.Bitmap.Config.ARGB_8888)
            val boxes = rr.draw(android.graphics.Canvas(bmp), W, H, doc, doc.cues(), 900)
            val u = android.graphics.RectF(boxes.first().rect); boxes.forEach { u.union(it.rect) }
            log("parede 3D grande ($ang°): $u")
            assertTrue("bloco 3D passou da largura da tela ($u)", u.width() <= W * 0.97f)
        }
        // câmera andou 35% para a direita desde que a legenda apareceu: pedir a legenda bem à
        // esquerda tem que valer (antes a trava era antes do deslocamento e ela ficava presa)
        val scene: (Long, FloatArray) -> Boolean = { ms, out -> out[0] = if (ms > 500) 0.35f else 0f; out[1] = 0f; true }
        val small = SubtitleDoc(words("aonde", 0, 1500))
        val d2 = small.copy(style = small.style.copy(wall3d = true, positionX = 0.05f, positionY = 0.5f))
        val bmp = android.graphics.Bitmap.createBitmap(W, H, android.graphics.Bitmap.Config.ARGB_8888)
        val bx = rr.draw(android.graphics.Canvas(bmp), W, H, d2, d2.cues(), 900, scene = scene)
        val cxDrawn = bx.first().rect.centerX() / W
        log("parede 3D com câmera andando: centro desenhado %.2f".format(cxDrawn))
        assertTrue("legenda presa com a câmera andando (centro $cxDrawn)", cxDrawn < 0.47f)
        // no 3D a legenda pode ficar fora da tela (presa ao cenário) e volta quando pedida
        val d3 = small.copy(style = small.style.copy(wall3d = true, positionX = 1.3f, positionY = 0.5f))
        val out = rr.draw(android.graphics.Canvas(bmp), W, H, d3, d3.cues(), 900)
        assertTrue("3D deveria permitir fora da tela", out.first().rect.left > W)
    }

    /** "Aparece junto com a anterior": a palavra entra no mesmo instante; salvar mantém; desmarcar volta. */
    @Test
    fun f9t_wordTogether() {
        val base = SubtitleDoc(words("aqui na cervejaria maloca", 0, 400))
        val ws = base.words.toMutableList(); ws[3] = ws[3].copy(withPrev = true)
        val doc = base.copy(words = ws)
        val r = com.soundless.app.core.TogetherTiming.resolve(doc)
        assertEquals(r.words[2].startMs, r.words[3].startMs)
        assertEquals(doc.words[3].startMs, 1200L)   // o tempo original continua guardado
        val store = com.soundless.app.subtitles.SubtitleStore(ctx)
        val probe = Uri.parse("content://e2e/together")
        store.save(probe, doc)
        assertTrue(store.load(probe)!!.words[3].withPrev)
        // no desenho: no instante da terceira palavra, a quarta já aparece
        val rr = com.soundless.app.subtitles.SubtitleRenderer((ctx.applicationContext as SoundlessApp).container.fonts)
        val st = doc.copy(style = doc.style.copy(animation = com.soundless.app.core.SubAnimation.Karaoke))
        fun visibleAt(d: SubtitleDoc, t: Long): Int {
            val bmp = android.graphics.Bitmap.createBitmap(540, 960, android.graphics.Bitmap.Config.ARGB_8888)
            return rr.draw(android.graphics.Canvas(bmp), 540, 960, d, d.cues(), t).size
        }
        log("junto: caixas no instante 850 ms = ${visibleAt(st, 850)}")
        // "Maloca." numa legenda separada (quebra automática): juntar com "cervejaria"
        val w2 = base.words.toMutableList(); w2[2] = w2[2].copy(breakAfter = true)
        val split = base.copy(words = w2)
        assertTrue(split.cues().none { 2 in it.wordIdx && 3 in it.wordIdx })
        w2[2] = w2[2].copy(breakAfter = false, joinNext = true)
        val joined = base.copy(words = w2)
        assertTrue("cervejaria e maloca não ficaram na mesma legenda", joined.cues().any { 2 in it.wordIdx && 3 in it.wordIdx })
    }

    /**
     * Alvo das mudanças: "Todas" muda o geral (e leva as legendas com posição própria juntas,
     * sem pular); "Desta tela" muda só a legenda da tela (posição, inclinação, 3D, tamanho, cor).
     */
    @Test
    fun f9u_targetScopes() {
        val src = File(ctx.cacheDir, "e2e_video.mp4")
        if (!src.exists()) return
        val m = runBlocking { media(src) }
        val app = ctx.applicationContext as SoundlessApp
        val ws = words("aqui na cervejaria maloca", 0, 500).toMutableList()
        ws[1] = ws[1].copy(breakAfter = true)
        ws[2] = ws[2].copy(posX = 0.3f, posY = 0.4f)
        app.container.subtitles.save(m.uri, SubtitleDoc(ws))
        val vm = com.soundless.app.ui.subtitles.SubtitlesViewModel(app)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync { vm.attach(m) }
        fun d() = vm.ui.value.doc!!
        val gx = d().style.positionX; val gy = d().style.positionY
        // Todas: arrastar a legenda que tem posição própria leva todas o MESMO tanto (sem pulo)
        vm.setMoveScope(com.soundless.app.ui.subtitles.MoveScope.All)
        vm.moveTo(2, 0.35f, 0.45f)
        assertEquals(0.35f, d().words[2].posX!!, 0.001f)
        assertEquals(gx + 0.05f, d().style.positionX, 0.001f)
        assertEquals(gy + 0.05f, d().style.positionY, 0.001f)
        vm.setRotation(null, 10f)
        assertEquals(10f, d().style.rotation, 0.01f)
        // Desta tela: só a segunda legenda
        vm.setMoveScope(com.soundless.app.ui.subtitles.MoveScope.Block)
        vm.setRotation(2, -5f)
        vm.setDepth(2, 8f)
        vm.blockWordStyle(2) { it.copy(color = 0xFFFF0000.toInt()) }
        vm.setBlockScale(2, 1.5f)
        val cues = d().cues()
        assertEquals(10f, d().cueRotation(cues[0]), 0.01f)
        assertEquals(-5f, d().cueRotation(cues[1]), 0.01f)
        assertEquals(8f, d().cueDepth(cues[1]), 0.01f)
        assertEquals(d().style.depthPct, d().cueDepth(cues[0]), 0.01f)
        assertEquals(0xFFFF0000.toInt(), d().words[3].style.color)
        assertEquals(null, d().words[0].style.color)
        assertEquals(1.5f, d().words[3].style.scale!!, 0.01f)
        // salvar e abrir de novo mantém tudo
        app.container.subtitles.save(m.uri, d())
        val back = app.container.subtitles.load(m.uri)!!
        assertEquals(8f, back.words[2].depth!!, 0.01f)
        assertEquals(10f, back.style.rotation, 0.01f)
        // folha: as duas legendas desenhadas
        val outDir = File(ctx.filesDir, "e2e_frames").apply { mkdirs() }
        val rr = com.soundless.app.subtitles.SubtitleRenderer(app.container.fonts)
        val sheet = android.graphics.Bitmap.createBitmap(540 * 2, 960, android.graphics.Bitmap.Config.ARGB_8888)
        listOf(200L, 1200L).forEachIndexed { k, t ->
            val bmp = android.graphics.Bitmap.createBitmap(540, 960, android.graphics.Bitmap.Config.ARGB_8888)
            bmp.eraseColor(0xFF333B44.toInt())
            val bx = rr.draw(android.graphics.Canvas(bmp), 540, 960, d(), d().cues(), t)
            assertTrue("legenda $k não desenhou", bx.isNotEmpty())
            android.graphics.Canvas(sheet).drawBitmap(bmp, k * 540f, 0f, null)
        }
        File(outDir, "alvo_geral_e_desta_tela.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        app.container.subtitles.save(m.uri, SubtitleDoc(emptyList()))
    }

    /** Modelo Maloca: palavra tônica na fonte do logo, em vermelho. Folha para revisão. */
    @Test
    fun f9m_malocaTheme() = runBlocking {
        val outDir = File(ctx.filesDir, "e2e_frames").apply { mkdirs() }
        val fonts = (ctx.applicationContext as SoundlessApp).container.fonts
        val rr = com.soundless.app.subtitles.SubtitleRenderer(fonts)
        val theme = com.soundless.app.core.DynamicThemes.byId("maloca")
        assertEquals("maloca", theme.id)
        val src = SubtitleDoc(words("hoje tem chopp gelado aqui na maloca pessoal", 0, 380))
        val d = com.soundless.app.core.DynamicLayout.generate(src, theme, com.soundless.app.core.Energy.Mid)
        val cs = d.cues()
        val times = longArrayOf(200, 700, 1300, 1900, 2600, 3200)
        val W = 270; val H = 480
        val sheet = android.graphics.Bitmap.createBitmap(W * 3, H * 2 + 200, android.graphics.Bitmap.Config.ARGB_8888)
        val sc = android.graphics.Canvas(sheet)
        sc.drawColor(0xFF161616.toInt())
        val bmp = android.graphics.Bitmap.createBitmap(540, 960, android.graphics.Bitmap.Config.ARGB_8888)
        times.forEachIndexed { i, t ->
            val c = android.graphics.Canvas(bmp)
            // fundo de "foto" de bar: gradiente quente
            c.drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 540f, 960f, 0xFF3B2418.toInt(), 0xFF8A5A2B.toInt(), android.graphics.Shader.TileMode.CLAMP) })
            rr.draw(c, 540, 960, d, cs, t)
            sc.drawBitmap(bmp, android.graphics.Rect(0, 0, 540, 960), android.graphics.Rect((i % 3) * W, (i / 3) * H, (i % 3) * W + W - 2, (i / 3) * H + H - 2), null)
        }
        // amostra da fonte pura
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.typeface("maloca"); textSize = 64f; color = 0xFFD82526.toInt() }
        sc.drawText("MALOCA ÇÃO 0123!", 16f, H * 2 + 90f, p)
        p.color = android.graphics.Color.WHITE
        sc.drawText("ABCDEFGHIJKLMNOPQ", 16f, H * 2 + 170f, p)
        File(outDir, "maloca.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        assertTrue("fonte Maloca não carregou", fonts.typeface("maloca") != android.graphics.Typeface.DEFAULT_BOLD)
    }

    /** Zoom vai e volta: entra rápido, segura, volta rápido; um trecho sim, outro não. Ênfases espaçadas. */
    @Test
    fun f8z_zoomInOut() {
        val segs = listOf(0L..3000L, 3000L..6000L, 6000L..9000L, 9000L..12000L)
        val plan = com.soundless.app.core.MotionPlan(segs, com.soundless.app.core.VideoEdit(transition = com.soundless.app.core.Transition.InOut, intensity = 0.5f), emptyList(), null)
        val st = com.soundless.app.core.MotionState()
        fun z(ms: Long): Float { plan.at(ms, st); return st.scale }
        assertEquals(1f, z(1500), 0.001f)              // trecho 0: sem zoom
        assertTrue(z(3100) in 1.02f..1.19f)           // entrando suave
        assertEquals(1.2f, z(3600), 0.005f)           // segurando perto (médio = 120%)
        assertEquals(1.2f, z(4000), 0.005f)
        assertEquals(1f, z(5500), 0.001f)             // já voltou antes do fim do trecho
        assertEquals(1f, z(7000), 0.001f)             // trecho 2: descansa
        assertEquals(1.2f, z(9600), 0.005f)           // trecho 3: de novo
        // ênfase: palavras fortes a cada 1 s geram zoom só a cada ~3,5 s
        val imp = (0 until 10).map { (it * 1000L)..(it * 1000L + 300) }
        val p2 = com.soundless.app.core.MotionPlan(listOf(0L..12000L), com.soundless.app.core.VideoEdit(emphasisZoom = true), imp, null)
        fun z2(ms: Long): Float { p2.at(ms, st); return st.scale }
        assertTrue(z2(250) > 1.03f)
        assertEquals(1f, z2(1250), 0.001f)
        assertTrue(z2(4250) > 1.03f)
    }

    /** Efeitos à mão: blocos com nível (110/120/135%), entrada e saída secas ou suaves. */
    @Test
    fun f8m_manualCameraFx() {
        val fx = listOf(
            com.soundless.app.core.CamFx(1000, com.soundless.app.core.CamMove.Zoom, 2000, 1, inMs = 300, outMs = 300),
            com.soundless.app.core.CamFx(5000, com.soundless.app.core.CamMove.Zoom, 1000, 0, inMs = 0, outMs = 0),
            com.soundless.app.core.CamFx(8000, com.soundless.app.core.CamMove.Flash, 200, 2),
            com.soundless.app.core.CamFx(10000, com.soundless.app.core.CamMove.SlowZoom, 2000, 2, inMs = 0, outMs = 0),
            com.soundless.app.core.CamFx(12500, com.soundless.app.core.CamMove.Glitch, 400, 1),
            com.soundless.app.core.CamFx(13200, com.soundless.app.core.CamMove.Whip, 260, 1),
        )
        // estilo automático ligado, mas com a lista à mão ele não vale
        val edit = com.soundless.app.core.VideoEdit(transition = com.soundless.app.core.Transition.PunchIn, emphasisZoom = true, fx = fx, fxManual = true)
        val plan = com.soundless.app.core.MotionPlan(listOf(0L..4000L, 4000L..14000L), edit, listOf(4500L..4700L), null)
        val st = com.soundless.app.core.MotionState()
        fun z(ms: Long): Float { plan.at(ms, st); return st.scale }
        assertEquals(1f, z(500), 0.001f)
        assertEquals(1.1f, z(1150), 0.01f)       // metade da entrada suave
        assertEquals(1.2f, z(2000), 0.005f)      // médio = 120%
        assertEquals(1.1f, z(2850), 0.01f)       // metade da saída suave
        assertEquals(1f, z(3100), 0.001f)
        assertEquals(1f, z(4600), 0.001f)        // ênfase automática NÃO vale
        assertEquals(1.1f, z(5001), 0.005f)      // entrada seca: já entra em 110%
        assertEquals(1.1f, z(5990), 0.005f)
        assertEquals(1f, z(6001), 0.001f)        // saída seca
        plan.at(8050, st); assertTrue(st.flash > 0.2f)
        assertEquals(1.075f, z(11000), 0.01f)    // aproximar devagar (forte = 115%) na metade
        assertTrue(z(11950) > 1.14f)
        // glitch separa as cores; chicote borra na horizontal; nada disso fora do bloco
        plan.at(12600, st); assertTrue("glitch sem rgb: ${st.rgb}", st.rgb > 0f)
        plan.at(13330, st); assertTrue("chicote sem borrão: ${st.blurX}", kotlin.math.abs(st.blurX) > 0f)
        plan.at(13800, st); assertEquals(0f, st.rgb, 0.0001f); assertEquals(0f, st.blurX, 0.0001f)
        // rampa rápida de zoom gera desfoque radial
        plan.at(1150, st); assertTrue("zoom sem desfoque: ${st.zoomBlur}", st.zoomBlur > 0f)

        // afastar: começa perto e termina no quadro normal
        val out = com.soundless.app.core.MotionPlan(listOf(0L..5000L), com.soundless.app.core.VideoEdit(fxManual = true,
            fx = listOf(com.soundless.app.core.CamFx(1000, com.soundless.app.core.CamMove.ZoomOut, 1000, 1, amount = 1.2f))), emptyList(), null)
        out.at(1010, st); assertTrue("afastar não começa perto: ${st.scale}", st.scale > 1.18f)
        out.at(1990, st); assertTrue("afastar não termina aberto: ${st.scale}", st.scale < 1.01f)

        // travar a cabeça: rosto andando de um lado a outro e mudando de tamanho fica no centro
        // (horizontal), na altura natural e do mesmo tamanho
        val fs = (0..100).map { i -> val t = i * 100L; t to com.soundless.app.core.FaceSample(t, 0.2f + 0.6f * i / 100f, 0.3f, 0.10f + 0.10f * i / 100f) }
        val ft = com.soundless.app.core.FaceTrack.fromSamples(fs, precise = true)!!
        val lockEdit = com.soundless.app.core.VideoEdit(followCam = true, followFace = true, followSmooth = 0f, followZoom = 1.2f)
        val lp = com.soundless.app.core.MotionPlan(listOf(0L..10_000L), lockEdit, emptyList(), ft)
        val m = FloatArray(9)
        val sizes = mutableListOf<Float>()
        for (t in listOf(1500L, 5000L, 8500L)) {
            lp.at(t, st)
            com.soundless.app.core.Camera.matrix(9f / 16f, null, st, m)
            val f = ft.at(t)!!
            val ox = m[0] * (2f * f.first - 1f) + m[2]
            val oy = m[4] * (1f - 2f * f.second) + m[5]
            val outY = (1f - oy) / 2f
            log("trava t=$t rosto=(${f.first}, ${f.second}) → tela x=${(ox + 1f) / 2f} y=$outY escala=${m[0]}")
            assertEquals("cabeça fora do centro em $t", 0f, ox, 0.03f)
            assertEquals("cabeça fora da altura em $t", st.lockY, outY, 0.03f)
            // tamanho na tela quase constante: altura do rosto × escala
            val shown = ft.sizeAt(t)!! * m[4]
            log("  tamanho na tela ${shown}")
            sizes += shown
        }
        assertTrue("tamanho da cabeça mudou: $sizes", sizes.max() / sizes.min() < 1.15f)
        // nunca mostra borda: o quadro cobre a tela toda
        lp.at(9000, st); com.soundless.app.core.Camera.matrix(9f / 16f, null, st, m)
        assertTrue(m[0] - abs(m[2]) >= 0.999f && m[4] - abs(m[5]) >= 0.999f)

        // diretor automático: troca de enquadramento nos cortes, zoom nas frases-chave sem exagero
        val talk = words("Olha isso. Eu ganhei 300 reais em um dia! Você sabe como? Vou te mostrar o passo a passo agora. Primeiro abra o app. Depois escolha o vídeo. E pronto, acabou.", 0, 330)
        val keep = listOf(0L..4000L, 4300L..9000L, 9300L..16000L)
        val dir = com.soundless.app.core.AutoDirector.plan(keep, talk, null)
        log("diretor: " + dir.joinToString { "${it.move.name}@${it.atMs}+${it.durMs} ${(it.scale * 100).toInt()}%" })
        assertTrue(dir.isNotEmpty())
        assertTrue("zoom em toda frase", dir.count { it.move == com.soundless.app.core.CamMove.Zoom && it.inMs > 0 } <= 2)
        assertTrue("sem troca no corte", dir.any { it.atMs == 4300L && it.inMs == 0 })
        assertTrue(dir.zipWithNext().all { (a, b) -> a.atMs <= b.atMs })
        assertTrue("sem fechamento", dir.any { it.move == com.soundless.app.core.CamMove.ZoomOut })

        // zoom em etapas: devagar até 130%, segura, volta seco, aproxima rápido de novo
        val S = com.soundless.app.core.StepCurve.Linear
        val steps = listOf(
            com.soundless.app.core.ZoomStep(1000, 1.3f, S),
            com.soundless.app.core.ZoomStep(500, 1.3f),
            com.soundless.app.core.ZoomStep(0, 1f),
            com.soundless.app.core.ZoomStep(200, 1.2f, com.soundless.app.core.StepCurve.Fast),
        )
        val sz = com.soundless.app.core.CamFx(2000, com.soundless.app.core.CamMove.Zoom).withSteps(steps)
        assertEquals(1700, sz.durMs)
        assertEquals(1.15f, sz.zoomAt(500f), 0.01f)       // meio da subida constante
        assertEquals(1.3f, sz.zoomAt(1200f), 0.001f)       // segurando
        assertTrue(sz.zoomAt(1505f) < 1.05f)               // voltou seco
        assertEquals(1.2f, sz.zoomAt(1700f), 0.001f)       // aproximou de novo
        val sp = com.soundless.app.core.MotionPlan(listOf(0L..6000L), com.soundless.app.core.VideoEdit(fxManual = true, fx = listOf(sz)), emptyList(), null)
        sp.at(3200, st); assertEquals(1.3f, st.scale, 0.01f)
        // salvar e abrir mantém as etapas; esticar o bloco estica todas juntas
        val sj = com.soundless.app.data.EditCodec.editToJson(com.soundless.app.core.VideoEdit(fxManual = true, fx = listOf(sz)))
        assertEquals(listOf(sz), com.soundless.app.data.EditCodec.editFromJson(sj).fx)
        val longer = sz.withTotal(3400)
        assertEquals(listOf(2000, 1000, 0, 400), longer.steps.map { it.durMs })
        // salvar e abrir de novo
        val js = com.soundless.app.data.EditCodec.editToJson(edit)
        val back = com.soundless.app.data.EditCodec.editFromJson(org.json.JSONObject(js.toString()))
        assertEquals(edit.fx, back.fx)
        assertTrue(back.fxManual)
        // projeto antigo (chegar/ficar/voltar) abre como bloco equivalente
        val old = org.json.JSONObject().put("fxm", true).put("fx", org.json.JSONArray().put(
            org.json.JSONObject().put("t", 1000).put("m", "PushBack").put("a", 0.5).put("i", 1000).put("h", 1000).put("o", 500).put("e", "Linear")))
        val mig = com.soundless.app.data.EditCodec.editFromJson(old).fx.single()
        assertEquals(com.soundless.app.core.CamFx(1000, com.soundless.app.core.CamMove.Zoom, 2500, 1, 800, 500), mig)
        // sugestão: zoom seco de 110% em um corte sim, um não
        val sug = com.soundless.app.core.MotionPlan(listOf(0L..3000L, 3000L..6000L, 6000L..9000L, 9000L..12000L), com.soundless.app.core.VideoEdit(), emptyList(), null).suggested()
        assertEquals(listOf(3000L, 9000L), sug.map { it.atMs })
        assertTrue(sug.all { it.level == 0 && it.inMs == 0 && it.outMs == 0 })
    }

    /** Música na linha do tempo: entra e sai no ponto escolhido, com fades; efeito filtra de verdade. */
    @Test
    fun f8u_musicWindow() {
        val m = com.soundless.app.core.MusicSettings(uri = "x", volumeDb = 0f, duckDb = 0f, fadeInMs = 1000, fadeOutMs = 1000, inMs = 2000, outMs = 8000)
        val env = com.soundless.app.core.DuckEnvelope.build(m, 10_000, BooleanArray(1000))
        assertEquals(0f, env.at(1500), 0.001f)        // antes de entrar
        assertEquals(0.5f, env.at(2500), 0.05f)       // subindo
        assertEquals(1f, env.at(5000), 0.01f)         // cheia
        assertEquals(0.5f, env.at(7500), 0.05f)       // descendo
        assertEquals(0f, env.at(8500), 0.001f)        // já saiu
        // sem repetir: para no fim da música (20 s de arquivo, começando em 15 s → 5 s tocando)
        val m2 = m.copy(outMs = -1, loop = false, lengthMs = 20_000, startMs = 15_000)
        assertEquals(7000L, m2.endIn(30_000))
        assertEquals(30_000L, m2.copy(loop = true).endIn(30_000))
        // efeito "Abafada" corta agudo (5 kHz) e deixa grave (200 Hz)
        fun rms(fx: com.soundless.app.core.MusicFx, hz: Double): Double {
            val p = com.soundless.app.engine.MusicFxProcessor().also { it.effect = fx }
            p.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(48000, 1, androidx.media3.common.C.ENCODING_PCM_16BIT))
            p.flush()
            val n = 48000
            val bb = java.nio.ByteBuffer.allocateDirect(n * 2).order(java.nio.ByteOrder.nativeOrder())
            for (i in 0 until n) bb.putShort((Math.sin(2 * Math.PI * hz * i / 48000) * 12000).toInt().toShort())
            bb.flip(); p.queueInput(bb)
            val out = p.output.order(java.nio.ByteOrder.nativeOrder())
            var acc = 0.0; var k = 0
            while (out.remaining() >= 2) { val v = out.short.toDouble(); if (k > 4800) acc += v * v; k++ }
            return Math.sqrt(acc / (k - 4800))
        }
        val hiOrig = rms(com.soundless.app.core.MusicFx.None, 5000.0)
        val hiMuf = rms(com.soundless.app.core.MusicFx.Muffled, 5000.0)
        val loMuf = rms(com.soundless.app.core.MusicFx.Muffled, 200.0)
        log("abafada: 5 kHz ${hiMuf / hiOrig}, 200 Hz ${loMuf / hiOrig}")
        assertTrue(hiMuf < hiOrig * 0.05)
        assertTrue(loMuf > hiOrig * 0.8)
        // atraso: a música começa a soar só depois de inMs (aqui 100 ms = 4800 amostras)
        run {
            val flat = com.soundless.app.core.DuckEnvelope.build(com.soundless.app.core.MusicSettings(uri = "x", volumeDb = 0f, duckDb = 0f, fadeInMs = 0, fadeOutMs = 0), 2000, BooleanArray(200))
            val d = com.soundless.app.engine.DuckProcessor(flat, 100)
            d.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(48000, 1, androidx.media3.common.C.ENCODING_PCM_16BIT))
            d.flush()
            val bb = java.nio.ByteBuffer.allocateDirect(9600 * 2).order(java.nio.ByteOrder.nativeOrder())
            repeat(9600) { bb.putShort(10000) }
            bb.flip(); d.queueInput(bb)
            val o = d.output.order(java.nio.ByteOrder.nativeOrder())
            val v = ShortArray(9600) { o.short }
            assertEquals(0, v[4790].toInt())
            assertTrue(v[4900] > 9000)
        }
        // salvar e abrir de novo
        val back = com.soundless.app.data.EditCodec.musicFromJson(org.json.JSONObject(com.soundless.app.data.EditCodec.musicToJson(m2.copy(effect = com.soundless.app.core.MusicFx.Radio)).toString()))
        assertEquals(m2.copy(effect = com.soundless.app.core.MusicFx.Radio), back)
    }

    /**
     * Biblioteca de letreiros: cada modelo em 7 momentos (antes do destaque, a entrada letra a
     * letra e o elemento gráfico crescendo, assentado e a saída). Folha: letreiro.png.
     */
    @Test
    fun f6l_letteringThemes() {
        val outDir = File(ctx.filesDir, "e2e_frames").apply { mkdirs() }
        val rr = com.soundless.app.subtitles.SubtitleRenderer((ctx.applicationContext as SoundlessApp).container.fonts)
        val ws = words("isso muda tudo no seu vídeo hoje mesmo", 0, 320).toMutableList()
        ws[2] = ws[2].copy(style = ws[2].style.copy(accent = true))
        val src = SubtitleDoc(ws)
        val T = com.soundless.app.core.DynamicThemes
        val sets = listOf(T.letteringThemes, T.impactThemes, T.graphicThemes, T.letterThemes)
        val themes = sets.flatten()
        assertTrue(themes.size >= 32)
        assertEquals(themes.size, themes.map { it.id }.toSet().size)
        val W = 162; val H = 288
        val cols = 7
        val bmp = android.graphics.Bitmap.createBitmap(540, 960, android.graphics.Bitmap.Config.ARGB_8888)
        val bg = android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 540f, 960f, 0xFF6B7280.toInt(), 0xFF1F2937.toInt(), android.graphics.Shader.TileMode.CLAMP) }
        val drawn = mutableListOf<Boolean>()
        sets.forEachIndexed { si, set ->
            val sheet = android.graphics.Bitmap.createBitmap(W * cols, H * set.size, android.graphics.Bitmap.Config.ARGB_8888)
            val sc = android.graphics.Canvas(sheet)
            set.forEachIndexed { row, th ->
                val d = com.soundless.app.core.DynamicLayout.generate(src, th, com.soundless.app.core.Energy.Mid)
                val cs = d.cues()
                val cue = cs.first { 2 in it.wordIdx }
                val acc = d.words[2].startMs
                val settled = maxOf(acc + 200, minOf(acc + 900, cue.endMs - 160))
                val times = longArrayOf(acc - 120, acc + 60, acc + 160, acc + 320, settled, cue.endMs - 90, cue.endMs - 20)
                times.forEachIndexed { col, t ->
                    val c = android.graphics.Canvas(bmp)
                    c.drawRect(0f, 0f, 540f, 960f, bg)
                    rr.draw(c, 540, 960, d, cs, t)
                    sc.drawBitmap(bmp, android.graphics.Rect(0, 0, 540, 960), android.graphics.Rect(col * W, row * H, col * W + W - 2, row * H + H - 2), null)
                }
                val boxes = rr.draw(android.graphics.Canvas(bmp), 540, 960, d, cs, settled)
                log("letreiro ${th.id}: deco=${d.style.accentDeco} saída=${d.style.exitStyle} anim=${th.accentAnim} destaque=${boxes.any { it.index == 2 }}")
                drawn += boxes.any { it.index == 2 }
            }
            File(outDir, "letreiro_${si + 1}.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
            sheet.recycle()
        }
        assertTrue("destaque não desenhado: $drawn", drawn.all { it })
        // salvar e abrir mantém a composição
        themes.forEach { th ->
            val d0 = com.soundless.app.core.DynamicLayout.generate(src, th, com.soundless.app.core.Energy.Low)
            val back = com.soundless.app.subtitles.SubtitleStore.fromJson(org.json.JSONObject(com.soundless.app.subtitles.SubtitleStore.toJson(d0).toString()))
            assertEquals(d0.style.accentDeco, back.style.accentDeco)
            assertEquals(d0.style.decoColor, back.style.decoColor)
            assertEquals(d0.style.wordExit, back.style.wordExit)
            assertEquals(d0.style.exitStyle, back.style.exitStyle)
            assertEquals(d0.style.accentLoop, back.style.accentLoop)
            assertEquals(d0.style.overlapPct, back.style.overlapPct, 0.01f)
        }
        // projetos com os letreiros antigos continuam abrindo
        assertEquals("lt_fantasma", com.soundless.app.core.DynamicThemes.byId("lt_fantasma").id)
    }

    /** Família Aesthetic: frase fantasma que acende, destaque em neon, linhas escalonadas. */
    @Test
    fun f6_aestheticThemes() = runBlocking {
        val outDir = File(ctx.filesDir, "e2e_frames").apply { mkdirs() }
        val rr = com.soundless.app.subtitles.SubtitleRenderer((ctx.applicationContext as SoundlessApp).container.fonts)
        val src = SubtitleDoc(words("vamos fazer muito dinheiro com edição", 0, 380))
        val ids = listOf("ae_verde", "ae_violeta", "ae_oldtv", "ae_dourado")
        val times = longArrayOf(60, 300, 700, 1150, 1600, 2300)
        val W = 270; val H = 480
        val sheet = android.graphics.Bitmap.createBitmap(W * times.size, H * ids.size, android.graphics.Bitmap.Config.ARGB_8888)
        val sc = android.graphics.Canvas(sheet)
        val bmp = android.graphics.Bitmap.createBitmap(540, 960, android.graphics.Bitmap.Config.ARGB_8888)
        ids.forEachIndexed { ri, id ->
            val theme = com.soundless.app.core.DynamicThemes.byId(id)
            assertEquals(id, theme.id)
            val d = com.soundless.app.core.DynamicLayout.generate(src, theme, com.soundless.app.core.Energy.Mid)
            assertTrue(d.style.stagger)
            assertEquals(com.soundless.app.core.SubAnimation.Ghost, d.style.animation)
            val cs = d.cues()
            times.forEachIndexed { ti, t ->
                bmp.eraseColor(0xFF0B0B0F.toInt())
                rr.draw(android.graphics.Canvas(bmp), 540, 960, d, cs, t)
                sc.drawBitmap(bmp, android.graphics.Rect(0, 0, 540, 960), android.graphics.Rect(ti * W, ri * H, ti * W + W - 2, ri * H + H - 2), null)
            }
        }
        File(outDir, "aesthetic.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }

        // fantasma: palavra ainda não dita já aparece, mas bem mais apagada que depois de dita
        val d = com.soundless.app.core.DynamicLayout.generate(src, com.soundless.app.core.DynamicThemes.byId("ae_verde"), com.soundless.app.core.Energy.Low)
        val cs = d.cues()
        fun bright(t: Long): Double {
            bmp.eraseColor(0xFF000000.toInt())
            rr.draw(android.graphics.Canvas(bmp), 540, 960, d, cs, t)
            var sum = 0.0
            for (y in 0 until 960 step 3) for (x in 0 until 540 step 3) sum += android.graphics.Color.red(bmp.getPixel(x, y))
            return sum
        }
        val early = bright(cs[0].startMs + 40)
        val late = bright(cs[0].endMs - 30)
        log("aesthetic: brilho início ${early.toInt()} fim ${late.toInt()}")

        // prévia apagada não adianta a fala: "você" não aparece antes do destaque "sim"
        run {
            val base = SubtitleDoc(words("gente agora sim você", 0, 400)).let { it.copy(style = com.soundless.app.core.DynamicThemes.byId("ae_verde").base.copy(maxWordsPerLine = 6, maxLines = 3)) }
            val ws = base.words.mapIndexed { i, w ->
                when (i) {
                    2 -> w.copy(lineBreak = true, style = com.soundless.app.core.WordStyle(fontId = "instrument_italic", scale = 2.4f, color = 0xFF4ADE80.toInt(), anim = com.soundless.app.core.SubAnimation.BlurIn))
                    1 -> w.copy(lineBreak = true)
                    else -> w
                }
            }
            val dd = base.copy(words = ws)
            val cs2 = dd.cues()
            fun inkAt(t: Long, idx: Int): Int {
                bmp.eraseColor(0xFF000000.toInt())
                val boxes = rr.draw(android.graphics.Canvas(bmp), 540, 960, dd, cs2, t)
                val r = boxes.first { it.index == idx }.rect
                var n = 0
                for (y in r.top.toInt().coerceAtLeast(0) until r.bottom.toInt().coerceAtMost(960)) for (x in r.left.toInt().coerceAtLeast(0) until r.right.toInt().coerceAtMost(540)) {
                    val c = bmp.getPixel(x, y); if (maxOf(android.graphics.Color.red(c), android.graphics.Color.green(c)) > 40) n++
                }
                return n
            }
            val before = inkAt(dd.words[2].startMs - 150, 3)
            val after = inkAt(dd.words[3].startMs + 400, 3)
            log("ordem: 'você' antes do destaque=$before depois=$after")
            assertEquals(0, before)
            assertTrue(after > 20)
        }
        assertTrue("fantasma não aparece", early > 0)
        assertTrue("palavras não acendem", late > early * 1.6)
        sheet.recycle(); bmp.recycle()
    }

    /** Efeitos de título: arco, arco-íris, máquina de escrever e TV antiga. */
    @Test
    fun f7_titleEffects() = runBlocking {
        val outDir = File(ctx.filesDir, "e2e_frames").apply { mkdirs() }
        val rr = com.soundless.app.subtitles.SubtitleRenderer((ctx.applicationContext as SoundlessApp).container.fonts)
        val ids = listOf("arco", "arcoiris", "maquina", "tv")
        val times = longArrayOf(80, 250, 500, 900, 1500, 2600)
        val W = 270; val H = 480
        val sheet = android.graphics.Bitmap.createBitmap(W * times.size, H * ids.size, android.graphics.Bitmap.Config.ARGB_8888)
        val sc = android.graphics.Canvas(sheet)
        val bmp = android.graphics.Bitmap.createBitmap(540, 960, android.graphics.Bitmap.Config.ARGB_8888)
        fun ink(): Int { var n = 0; for (y in 0 until 960 step 3) for (x in 0 until 540 step 3) { val c = bmp.getPixel(x, y); if (maxOf(android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c)) > 120) n++ }; return n }
        ids.forEachIndexed { ri, id ->
            val hook = com.soundless.app.core.HookTitle(if (id == "maquina") "Máquina de escrever" else "Seu título aqui", id, 3000, 0.4f)
            val inks = IntArray(times.size)
            times.forEachIndexed { ti, t ->
                bmp.eraseColor(0xFF0B0B0F.toInt())
                rr.drawHook(android.graphics.Canvas(bmp), 540, 960, hook, t)
                inks[ti] = ink()
                sc.drawBitmap(bmp, android.graphics.Rect(0, 0, 540, 960), android.graphics.Rect(ti * W, ri * H, ti * W + W - 2, ri * H + H - 2), null)
            }
            log("título $id: ${inks.joinToString()}")
            assertTrue("$id não desenha", inks[4] > 50)
            assertTrue("$id não anima", inks.toSet().size > 1)
        }
        File(outDir, "titulos.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        // máquina de escrever: no começo só algumas letras
        val hk = com.soundless.app.core.HookTitle("Máquina de escrever", "maquina", 3000, 0.4f)
        bmp.eraseColor(0xFF000000.toInt()); rr.drawHook(android.graphics.Canvas(bmp), 540, 960, hk, 200); val a = ink()
        bmp.eraseColor(0xFF000000.toInt()); rr.drawHook(android.graphics.Canvas(bmp), 540, 960, hk, 2000); val b = ink()
        assertTrue("máquina de escrever não digita ($a → $b)", b > a * 2)
        sheet.recycle(); bmp.recycle()
    }

    /** Modelos: baixa da cópia do Soundless; se a cópia falhar, baixa da origem. */
    @Test
    fun f8_modelMirror() = runBlocking {
        val dir = File(ctx.cacheDir, "mirror_test").apply { deleteRecursively(); mkdirs() }
        val m = com.soundless.app.ai.AiModel.Studio
        val a = File(dir, "a.onnx")
        com.soundless.app.data.ModelDownloads.fetchFirst(listOf(com.soundless.app.data.ModelMirror.url(m.mirror)), a) { }
        log("cópia: ${a.length()} bytes")
        assertTrue("cópia não baixou", a.length() > m.sizeMb * 900_000L)
        // cópia quebrada → cai para a origem
        val b = File(dir, "b.onnx")
        com.soundless.app.data.ModelDownloads.fetchFirst(listOf(com.soundless.app.data.ModelMirror.url("nao-existe.onnx"), m.url), b) { }
        log("origem (plano B): ${b.length()} bytes")
        assertEquals(a.length(), b.length())
        assertTrue(a.readBytes().contentEquals(b.readBytes()))
        dir.deleteRecursively()
        Unit
    }

    /**
     * Título com tempo, entrada/saída e logo: some antes de começar, aparece no meio, sai no fim;
     * o logo (PNG) é desenhado com o texto embaixo. Folha de quadros para revisão.
     */
    @Test
    fun f9w_hookTimingAndLogo() {
        val outDir = File(ctx.filesDir, "e2e_frames").apply { mkdirs() }
        val r = com.soundless.app.subtitles.SubtitleRenderer((ctx.applicationContext as SoundlessApp).container.fonts)
        // logo de teste: círculo laranja com miolo transparente
        val logoFile = File(ctx.cacheDir, "e2e_logo.png")
        android.graphics.Bitmap.createBitmap(400, 200, android.graphics.Bitmap.Config.ARGB_8888).apply {
            val c = android.graphics.Canvas(this)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF7A1A.toInt() }
            c.drawRoundRect(0f, 0f, 400f, 200f, 60f, 60f, p)
            p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
            c.drawCircle(200f, 100f, 60f, p)
            logoFile.outputStream().use { compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        val W = 540; val H = 960
        fun shot(h: com.soundless.app.core.HookTitle, t: Long): android.graphics.Bitmap {
            val bm = android.graphics.Bitmap.createBitmap(W, H, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bm)
            c.drawColor(0xFF2A3440.toInt())
            val doc = SubtitleDoc(emptyList(), hook = h)
            r.draw(c, W, H, doc, doc.cues(), t, outputMs = t)
            return bm
        }
        fun ink(bm: android.graphics.Bitmap): Int {
            var n = 0
            for (y in 0 until H step 4) for (x in 0 until W step 4) if (bm.getPixel(x, y) != 0xFF2A3440.toInt()) n++
            return n
        }
        val h = com.soundless.app.core.HookTitle("Meu canal", startMs = 1000, durationMs = 2000,
            inAnim = com.soundless.app.core.HookIn.Pop, outAnim = com.soundless.app.core.HookOut.Shrink, image = logoFile.path, imageScale = 0.5f, positionY = 0.4f)
        val before = ink(shot(h, 500)); val mid = ink(shot(h, 2000)); val after = ink(shot(h, 3100))
        log("título: antes $before · meio $mid · depois $after")
        assertEquals(0, before)
        assertEquals(0, after)
        assertTrue("título com logo não apareceu", mid > 800)
        // folha: entrada, meio, saída (cada animação de entrada e saída)
        val ins = com.soundless.app.core.HookIn.entries
        val outs = com.soundless.app.core.HookOut.entries
        val cw = W / 3; val ch = H / 3
        val sheet = android.graphics.Bitmap.createBitmap(cw * ins.size, ch * 2, android.graphics.Bitmap.Config.ARGB_8888)
        val sc = android.graphics.Canvas(sheet)
        val ls = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        ins.forEachIndexed { i, a -> sc.drawBitmap(shot(h.copy(inAnim = a), 1000 + 150), null, android.graphics.RectF(i * cw.toFloat(), 0f, (i + 1f) * cw, ch.toFloat()), ls) }
        outs.forEachIndexed { i, a -> sc.drawBitmap(shot(h.copy(outAnim = a), 2850), null, android.graphics.RectF(i * cw.toFloat(), ch.toFloat(), (i + 1f) * cw, 2f * ch), ls) }
        File(outDir, "titulo_animacoes.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        File(outDir, "titulo_logo.png").outputStream().use { shot(h, 2000).compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        // salvar e ler de volta mantém tudo
        val store = com.soundless.app.subtitles.SubtitleStore(ctx)
        val probe = Uri.parse("content://e2e/hook")
        store.save(probe, SubtitleDoc(words("oi", 0, 300), hook = h))
        val back = store.load(probe)?.hook
        log("título salvo: $back")
        assertEquals(h, back)
    }

    /** Parede 3D: mede o movimento do cenário e a legenda anda junto. Novas animações 3D. */
    /** Parede 3D com sombra e os modelos de Retenção: uma folha de quadros para revisão visual. */
    @Test
    fun f9z_wallShadowAndRetention() {
        val outDir = File(ctx.filesDir, "e2e_frames").apply { mkdirs() }
        val r = com.soundless.app.subtitles.SubtitleRenderer((ctx.applicationContext as SoundlessApp).container.fonts)
        val W = 270; val H = 480
        val sheet = android.graphics.Bitmap.createBitmap(W * 4, H * 3, android.graphics.Bitmap.Config.ARGB_8888)
        val sc = android.graphics.Canvas(sheet)
        var cell = 0
        fun shot(doc: SubtitleDoc, t: Long, bg: Int): android.graphics.Bitmap {
            val bm = android.graphics.Bitmap.createBitmap(540, 960, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bm)
            c.drawColor(bg)
            r.draw(c, 540, 960, doc, doc.cues(), t)
            val k = cell++
            sc.drawBitmap(bm, null, android.graphics.Rect((k % 4) * W, (k / 4) * H, (k % 4 + 1) * W, (k / 4 + 1) * H), null)
            return bm
        }
        val wall = 0xFF7A6E62.toInt()
        val base = SubtitleDoc(words("agora sim", 0, 500)).let { d ->
            d.copy(style = d.style.copy(transIn = com.soundless.app.core.SubTransition.None, animation = com.soundless.app.core.SubAnimation.None, wall3d = true, wallAngle = -24f, sizePct = 9f))
        }
        val withShadow = shot(base, 700, wall)
        val without = shot(base.copy(style = base.style.copy(wallShadow = false)), 700, wall)
        // modelos de Retenção: um quadro de cada no meio da fala
        val phrase = SubtitleDoc(words("isso muda tudo no seu vídeo", 0, 320).mapIndexed { i, w -> if (i == 2) w.copy(style = com.soundless.app.core.WordStyle(accent = true)) else w })
        for (p in com.soundless.app.core.SubtitlePresets.all.filter { it.category == "Retenção" }) {
            shot(phrase.copy(style = com.soundless.app.core.SubtitlePresets.applied(p)), 860, 0xFF2A2D33.toInt())
        }
        File(outDir, "parede_retencao.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        // sombra: quanto a imagem escureceu em relação à parede
        fun shade(b: android.graphics.Bitmap): Long {
            var sum = 0L
            val bl = (0x7A * 299 + 0x6E * 587 + 0x62 * 114) / 1000
            for (y in 0 until 960 step 2) for (x in 0 until 540 step 2) {
                val p = b.getPixel(x, y)
                val l = ((p shr 16 and 255) * 299 + (p shr 8 and 255) * 587 + (p and 255) * 114) / 1000
                if (l < bl - 12) sum += bl - l
            }
            return sum
        }
        val a = shade(withShadow); val b = shade(without)
        log("parede: escurecimento com sombra $a · sem $b")
        assertTrue(a > b + 20_000)
    }

    @Test
    fun f9_wall3d() = runBlocking {
        // movimento: textura que anda 6 px para a direita e 4 para baixo entre dois quadros
        val w = 144; val h = 256
        val rnd = java.util.Random(7)
        val tex = Array(h + 40) { IntArray(w + 40) { val v = rnd.nextInt(256); (0xFF shl 24) or (v shl 16) or (v shl 8) or v } }
        // borra um pouco (textura parecida com foto)
        val a = IntArray(w * h) { i -> tex[i / w + 20][i % w + 20] }
        val b = IntArray(w * h) { i -> tex[i / w + 20 - 4][i % w + 20 - 6] }
        val sm = com.soundless.app.media.SceneMotion(w, h)
        sm.feed(a, null, 1, 1)
        val d = sm.feed(b, null, 1, 1)!!
        log("cenário: dx=%.1f px dy=%.1f px".format(d.first * w, d.second * h))
        assertEquals(6f, d.first * w, 0.6f); assertEquals(4f, d.second * h, 0.6f)

        // render: com o cenário andando 10% para a direita, a legenda anda junto
        val rr = com.soundless.app.subtitles.SubtitleRenderer((ctx.applicationContext as SoundlessApp).container.fonts)
        val doc = SubtitleDoc(words("parede", 0, 1600)).let { it.copy(style = it.style.copy(wall3d = true)) }
        val cues = doc.cues()
        val bmp = android.graphics.Bitmap.createBitmap(540, 960, android.graphics.Bitmap.Config.ARGB_8888)
        fun centerX(scene: ((Long, FloatArray) -> Boolean)?): Float {
            bmp.eraseColor(0)
            rr.draw(android.graphics.Canvas(bmp), 540, 960, doc, cues, 1000, scene = scene)
            var sx = 0.0; var n = 0
            for (y in 0 until 960 step 2) for (x in 0 until 540 step 2) if (android.graphics.Color.alpha(bmp.getPixel(x, y)) > 128) { sx += x; n++ }
            return if (n == 0) -1f else (sx / n).toFloat()
        }
        val still = centerX(null)
        val moved = centerX { ms, out -> out[0] = ms / 10000f; out[1] = 0f; true } // 1 s depois do início: +10%
        log("parede 3D: centro %.0f → %.0f".format(still, moved))
        assertTrue(still > 0)
        assertEquals(54f, moved - still, 8f)

        // as novas animações desenham e terminam de frente
        for (an in listOf(com.soundless.app.core.SubAnimation.Unfold, com.soundless.app.core.SubAnimation.Door, com.soundless.app.core.SubAnimation.ZoomOut, com.soundless.app.core.SubAnimation.Drop3D)) {
            val dd = SubtitleDoc(words("teste", 0, 900)).let { it.copy(style = it.style.copy(animation = an)) }
            bmp.eraseColor(0); rr.draw(android.graphics.Canvas(bmp), 540, 960, dd, dd.cues(), 800)
            var n = 0; for (y in 0 until 960 step 3) for (x in 0 until 540 step 3) if (android.graphics.Color.alpha(bmp.getPixel(x, y)) > 128) n++
            log("animação ${an.name}: $n")
            assertTrue("${an.name} não aparece", n > 30)
        }
        bmp.recycle()
        Unit
    }

    /** Gravador: a voz ouvida no fone e o arquivo gravado (aberto no editor) saem sem o chiado. */
    @Test
    fun e4_recorderCleans() = runBlocking {
        val sr = 48_000
        val rnd = java.util.Random(3)
        fun noisy(n: Int) = FloatArray(n) { (rnd.nextGaussian() * 0.03).toFloat() + 0.15f * kotlin.math.sin(2 * Math.PI * 220 * it / sr).toFloat() * (if ((it / (sr / 2)) % 2 == 0) 1f else 0f) }
        fun rms(a: FloatArray, from: Int, to: Int): Double { var s = 0.0; for (i in from until to) s += a[i] * a[i]; return kotlin.math.sqrt(s / (to - from)) }
        // 1) caminho do fone (o mesmo do gravador)
        val live = com.soundless.app.engine.LiveState(CleanSettings(), live = true)
        val pipe = androidx.media3.common.audio.AudioProcessingPipeline(com.google.common.collect.ImmutableList.copyOf<androidx.media3.common.audio.AudioProcessor>(com.soundless.app.engine.CleanerProcessor.chain(live)))
        pipe.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(sr, 1, androidx.media3.common.C.ENCODING_PCM_16BIT))
        pipe.flush()
        val input = noisy(sr * 3)
        val out = ArrayList<Float>()
        val bb = java.nio.ByteBuffer.allocateDirect(960 * 2).order(java.nio.ByteOrder.nativeOrder())
        var i = 0
        while (i < input.size) {
            bb.clear(); for (j in 0 until 960) bb.putShort((input[i + j] * 32767).toInt().coerceIn(-32768, 32767).toShort()); bb.flip()
            var guard = 0
            while (bb.hasRemaining() && guard++ < 50) {
                pipe.queueInput(bb)
                val o = pipe.output.order(java.nio.ByteOrder.nativeOrder())
                while (o.remaining() >= 2) out.add(o.short / 32768f)
            }
            if (guard >= 50) { log("gravador (fone): o limpador parou de aceitar áudio (operacional=${pipe.isOperational})"); break }
            i += 960
        }
        val o = out.toFloatArray()
        log("gravador (fone): entrou ${input.size} saiu ${o.size} amostras; erro do motor: ${live.engineError}")
        // trechos só de ruído (segundos 1,5–2,0 e 2,5–3,0 da entrada; a saída tem atraso pequeno)
        val inN = rms(input, (sr * 1.55).toInt(), (sr * 1.95).toInt())
        val outN = if (o.size > sr * 2) rms(o, (sr * 1.6).toInt(), (sr * 1.95).toInt()) else 1.0
        val dropLive = 20 * kotlin.math.log10(inN / outN.coerceAtLeast(1e-9))
        log("gravador (fone): ruído caiu %.1f dB".format(dropLive))
        // 2) arquivo gravado (16 bits, como o gravador salva), limpo pelo mesmo caminho do vídeo
        val wav = File(ctx.cacheDir, "e2e_rec.wav")
        com.soundless.app.media.WavWriter(wav, sr, 1, 16).use { it.write(input, input.size) }
        val runner = ExportRunner(ctx, (ctx.applicationContext as SoundlessApp).container.fonts)
        val r = runner.run(RenderRequest(media(wav), CleanSettings(), ExportOptions(format = ExportFormat.Wav), TrimRange(), null, null, false, false)) { }
        val bytes = ctx.contentResolver.openInputStream(r.outputs.first().uri)!!.use { it.readBytes() }
        val n = (bytes.size - 44) / 3
        val clean = FloatArray(n) { k -> val at = 44 + k * 3; (((bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8) or (bytes[at + 2].toInt() shl 16)) / 8_388_608f) }
        val fileN = rms(clean, (sr * 1.6).toInt(), (sr * 1.95).toInt())
        val dropFile = 20 * kotlin.math.log10(inN / fileN.coerceAtLeast(1e-9))
        log("gravador (arquivo): ruído caiu %.1f dB".format(dropFile))
        assertTrue("fone não limpa (%.1f dB)".format(dropLive), dropLive > 10)
        assertTrue("arquivo gravado não limpa (%.1f dB)".format(dropFile), dropFile > 10)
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

    /**
     * Legendas: todos os efeitos de palavra, todas as transições e todos os modelos desenham
     * sem erro, as transições mudam de fato o quadro e cada quadro sai rápido. Gera folhas de
     * contato (PNG) para conferência visual.
     */
    @Test
    fun f1_subtitleEffectsRender() {
        val fonts = (ctx.applicationContext as SoundlessApp).container.fonts
        val r = com.soundless.app.subtitles.SubtitleRenderer(fonts)
        val outDir = File(ctx.filesDir, "e2e_frames").apply { deleteRecursively(); mkdirs() }
        val W = 360
        val H = 640
        val bmp = android.graphics.Bitmap.createBitmap(W, H, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        fun frame(doc: SubtitleDoc, t: Long): IntArray {
            bmp.eraseColor(0xFF30343A.toInt())
            r.draw(cv, W, H, doc, doc.cues(), t)
            val px = IntArray(W * H); bmp.getPixels(px, 0, W, 0, 0, W, H); return px
        }
        fun diff(a: IntArray, b: IntArray): Double { var d = 0L; for (i in a.indices) if (a[i] != b[i]) d++; return d.toDouble() / a.size }
        val base = SubtitleDoc(words("isso muda tudo agora", 0, 400)).let { it.copy(style = it.style.copy(maxWordsPerLine = 4, maxLines = 1, positionY = 0.5f)) }

        // folha de contato: linhas = itens, colunas = instantes
        fun sheet(name: String, rows: List<Pair<String, SubtitleDoc>>, times: LongArray) {
            val cw = 180; val ch = 120
            val sheet = android.graphics.Bitmap.createBitmap(cw * times.size + 150, ch * rows.size, android.graphics.Bitmap.Config.ARGB_8888)
            val sc = android.graphics.Canvas(sheet)
            sc.drawColor(0xFF15171A.toInt())
            val label = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = -1; textSize = 15f }
            rows.forEachIndexed { ri, (n, d) ->
                sc.drawText(n, 6f, ri * ch + ch / 2f, label)
                times.forEachIndexed { ti, t ->
                    frame(d, t)
                    val src = android.graphics.Rect(0, H / 2 - 120, W, H / 2 + 120)
                    sc.drawBitmap(bmp, src, android.graphics.Rect(150 + ti * cw, ri * ch, 150 + ti * cw + cw - 2, ri * ch + ch - 2), null)
                }
            }
            File(outDir, "$name.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
            sheet.recycle()
        }

        // 1) cada transição de bloco: o início é diferente do quadro final, e a saída anima
        val noMove = base.copy(style = base.style.copy(animation = com.soundless.app.core.SubAnimation.None))
        val dead = mutableListOf<String>()
        for (tr in com.soundless.app.core.SubTransition.entries) {
            val d = noMove.copy(style = noMove.style.copy(transIn = tr, transOut = tr))
            val early = frame(d, 40)
            val settled = frame(d, 1200)
            val exit = frame(d, d.cues().last().endMs + 170) // sem legenda depois: a saída é após o fim
            val dIn = diff(early, settled)
            val dOut = diff(exit, settled)
            log("transição ${tr.name}: entrada ${"%.3f".format(dIn)} saída ${"%.3f".format(dOut)}")
            if (tr != com.soundless.app.core.SubTransition.None && (dIn < 0.002 || dOut < 0.002)) dead += tr.name
        }
        sheet("transicoes", com.soundless.app.core.SubTransition.entries.map { tr ->
            tr.label to noMove.copy(style = noMove.style.copy(transIn = tr, transOut = tr))
        }, longArrayOf(30, 90, 170, 260, 600, 1960, 2040, 2110))

        // 2) cada efeito de palavra muda algo ao longo do tempo
        val words = mutableListOf<String>()
        for (a in com.soundless.app.core.SubAnimation.entries) {
            val d = base.copy(style = base.style.copy(animation = a, transIn = com.soundless.app.core.SubTransition.None))
            val f1 = frame(d, 430); val f2 = frame(d, 700); val f3 = frame(d, 900)
            val dd = maxOf(diff(f1, f2), diff(f2, f3))
            log("efeito ${a.name}: ${"%.3f".format(dd)}")
            if (a != com.soundless.app.core.SubAnimation.None && dd < 0.001) words += a.name
        }
        sheet("efeitos", com.soundless.app.core.SubAnimation.entries.map { a ->
            a.label to base.copy(style = base.style.copy(animation = a, transIn = com.soundless.app.core.SubTransition.None))
        }, longArrayOf(30, 420, 470, 540, 640, 860, 1300))

        // 3) todos os modelos desenham, com custo de quadro medido
        var worst = 0L
        var worstName = ""
        for (p in com.soundless.app.core.SubtitlePresets.all) {
            val d = base.copy(style = p.style.copy(positionY = 0.5f))
            for (t in longArrayOf(20, 120, 420, 900, 1500, 1650)) {
                // melhor de 2: um soluço do emulador (GC, fonte carregando) não reprova; efeito lento de verdade sim
                var ns = Long.MAX_VALUE
                repeat(2) { val t0 = System.nanoTime(); frame(d, t); ns = minOf(ns, System.nanoTime() - t0) }
                if (ns > worst) { worst = ns; worstName = p.name }
            }
        }
        log("modelos: ${com.soundless.app.core.SubtitlePresets.all.size}, quadro mais lento ${worst / 1_000_000} ms ($worstName)")
        com.soundless.app.core.SubtitlePresets.all.chunked(40).forEachIndexed { k, part ->
            sheet("modelos_$k", part.map { p -> p.name to base.copy(style = p.style.copy(positionY = 0.5f)) }, longArrayOf(60, 200, 520, 1300))
        }

        // 4) efeitos por legenda e modo variado: legendas vizinhas nunca repetem a entrada
        val many = SubtitleDoc(words((1..24).joinToString(" ") { "palavra$it" }, 0, 300)).let { it.copy(style = it.style.copy(maxWordsPerLine = 2, maxLines = 1, varyIn = true, varyWords = true)) }
        val cs = many.cues()
        for (i in 1 until cs.size) {
            assertTrue(many.cueTransIn(cs[i], i) != many.cueTransIn(cs[i - 1], i - 1))
            assertTrue(many.cueWordAnim(cs[i], i) != many.cueWordAnim(cs[i - 1], i - 1))
        }
        // persistência dos efeitos por legenda
        val custom = many.copy(words = many.words.mapIndexed { i, w -> if (i == 0) w.copy(cueIn = com.soundless.app.core.SubTransition.Swing, cueAnim = com.soundless.app.core.SubAnimation.Cascade) else w },
            style = many.style.copy(gradientColor = 0xFFFF0000.toInt(), depthPct = 8f, outline2Pct = 5f))
        val back = com.soundless.app.subtitles.SubtitleStore.fromJson(com.soundless.app.subtitles.SubtitleStore.toJson(custom))
        assertEquals(com.soundless.app.core.SubTransition.Swing, back.words[0].cueIn)
        assertEquals(com.soundless.app.core.SubAnimation.Cascade, back.words[0].cueAnim)
        assertEquals(custom.style, back.style)

        bmp.recycle()
        assertTrue("transições sem efeito visível: $dead", dead.isEmpty())
        assertTrue("efeitos de palavra parados: $words", words.isEmpty())
        assertTrue("quadro lento demais: ${worst / 1_000_000} ms", worst < 120_000_000L)
    }


    /** Sons de entrada: cada um gera áudio válido; a trilha e a mistura no WAV saem no lugar certo. */
    @Test
    fun f2_subtitleSfx() {
        for (k in com.soundless.app.core.SubSfx.entries) {
            val x = com.soundless.app.core.SfxSynth.render(k, 22_050)
            if (k == com.soundless.app.core.SubSfx.None) continue
            assertTrue("${k.name} vazio", x.isNotEmpty() && x.all { it.isFinite() } && x.maxOf { kotlin.math.abs(it) } > 0.5f)
        }
        val doc = SubtitleDoc(words("um dois três quatro cinco seis sete oito", 0, 500)).let { it.copy(style = it.style.copy(maxWordsPerLine = 2, maxLines = 1, sfx = com.soundless.app.core.SubSfx.Pop, sfxEvery = true)) }
        val evs = com.soundless.app.export.SfxTrack.events(doc, listOf(0L..4000L))
        val times = evs.map { it.ms }
        log("sons em: $times")
        assertEquals(4, times.size)
        val f = File(ctx.cacheDir, "e2e_sfx.wav")
        com.soundless.app.export.SfxTrack.writeTrack(f, evs, 4000)
        assertEquals(44L + 4000L * 32000 / 1000 * 2, f.length())
        // padrão: só nos destaques, nunca dois sons em menos de 2,5 s
        val long = SubtitleDoc(words((1..40).joinToString(" ") { "palavra$it" }, 0, 300)).let { it.copy(style = it.style.copy(maxWordsPerLine = 2, maxLines = 1, sfx = com.soundless.app.core.SubSfx.Whoosh)) }
        val ev = com.soundless.app.core.SfxSynth.events(long)
        val cs = long.cues()
        log("sons (destaques): ${ev.size} de ${cs.size} legendas")
        assertTrue(ev.size < cs.size / 2)
        for (k in 1 until ev.size) assertTrue(cs[ev[k]].startMs - cs[ev[k - 1]].startMs >= 2500)
        // com corte no meio, os instantes encolhem
        val cut = com.soundless.app.export.SfxTrack.events(doc, listOf(0L..1000L, 2000L..4000L)).map { it.ms }
        log("com corte: $cut")
        assertTrue(cut.last() < times.last())

        // sons colocados à mão: só onde foram postos, com a duração escolhida
        val manual = SubtitleDoc(words("um dois três quatro", 0, 500)).copy(sounds = listOf(
            com.soundless.app.core.SubSound(200, com.soundless.app.core.SubSfx.Riser, 2000, -8f),
            com.soundless.app.core.SubSound(1500, com.soundless.app.core.SubSfx.AirHit),
            com.soundless.app.core.SubSound(2600, com.soundless.app.core.SubSfx.Glitch, 300),
        ))
        val me = com.soundless.app.export.SfxTrack.events(manual, listOf(0L..1000L, 2000L..4000L))
        log("à mão: $me")
        // o do meio caiu no trecho cortado; o último vem 1 s antes por causa do corte
        assertEquals(listOf(200L, 1600L), me.map { it.ms })
        assertEquals(com.soundless.app.core.SubSfx.Riser, me[0].kind)
        assertEquals(2000, com.soundless.app.core.SfxSynth.render(com.soundless.app.core.SubSfx.Riser, 32_000, 1f, 2000).size * 1000 / 32_000)
        assertEquals(manual.sounds[0].endMs, 2200L)
        // não esticável mantém a duração natural
        assertEquals(com.soundless.app.core.SubSfx.AirHit.naturalMs.toLong(), com.soundless.app.core.SubSound(0, com.soundless.app.core.SubSfx.AirHit, 3000).lengthMs)
        val back = com.soundless.app.subtitles.SubtitleStore.fromJson(org.json.JSONObject(com.soundless.app.subtitles.SubtitleStore.toJson(manual).toString()))
        assertEquals(manual.sounds, back.sounds)
        // biblioteca gravada: todos os sons existem, abrem e o ponto forte fica dentro do som
        for (l in com.soundless.app.core.SoundLib.bundled) {
            val x = com.soundless.app.media.UserSounds.pcm(l.id, 32_000)
            assertTrue("${l.id} vazio", x.size > 32_000 * l.ms / 1000 * 9 / 10 && x.maxOf { kotlin.math.abs(it) } > 0.5f)
            assertTrue("${l.id} sync fora", l.syncMs in 0..l.ms)
        }
        // som da biblioteca colocado: cortar o final encurta; salva e abre igual; entra na trilha
        val w = com.soundless.app.core.SoundLib.find("a:whoosh-medium-medium")!!
        val lib = com.soundless.app.core.SubSound(1000L - w.syncMs, com.soundless.app.core.SubSfx.None, 0, -10f, w.id, w.ms)
        assertEquals(w.ms.toLong(), lib.lengthMs)
        assertEquals(200L, lib.copy(durMs = 200).lengthMs)
        val ld = SubtitleDoc(words("um dois", 0, 500)).copy(sounds = listOf(lib, lib.copy(atMs = 2000, durMs = 200)))
        val lback = com.soundless.app.subtitles.SubtitleStore.fromJson(org.json.JSONObject(com.soundless.app.subtitles.SubtitleStore.toJson(ld).toString()))
        assertEquals(ld.sounds, lback.sounds)
        val lev = com.soundless.app.export.SfxTrack.events(ld, listOf(0L..4000L))
        assertEquals(listOf(lib.atMs, 2000L), lev.map { it.ms })
        val f3 = File(ctx.cacheDir, "e2e_sfx3.wav")
        com.soundless.app.export.SfxTrack.writeTrack(f3, lev, 3000)
        assertTrue(f3.length() > 44)
        // separar um pacote pelos silêncios: 3 sons com 0,4 s de silêncio entre eles
        val pk = FloatArray(44_100 * 3).also { a -> for (k in 0 until 3) for (i in 0 until 8000) a[k * 22_000 + 2000 + i] = kotlin.math.sin(i * 0.05f) * 0.8f }
        assertEquals(3, com.soundless.app.media.UserSounds.split(pk, 44_100).size)
        // só sons à mão (automático desligado) também geram trilha
        val f2 = File(ctx.cacheDir, "e2e_sfx2.wav")
        com.soundless.app.export.SfxTrack.writeTrack(f2, me, 3000)
        assertTrue(f2.length() > 44)
        // todos os sons da biblioteca em sequência (para ouvir): e2e_frames/sons.wav
        var t = 0L
        val reel = com.soundless.app.core.SoundLib.bundled.map { l -> com.soundless.app.export.SfxTrack.Ev(t, com.soundless.app.core.SubSfx.None, 0, -6f, l.id).also { t += l.ms + 450 } }
        com.soundless.app.export.SfxTrack.writeTrack(File(File(ctx.filesDir, "e2e_frames").apply { mkdirs() }, "sons.wav"), reel, t)
    }

    /** Projeto que perdeu o acesso: nome legível e reconhecimento do mesmo arquivo aberto de novo. */
    @Test
    fun f3_projectRecovery() {
        val n = com.soundless.app.media.MediaProbe.friendlyName("eb9ac66e-9cad-418b-9d1a-d3eb4c1f2a33.mp4")
        log("nome: $n")
        assertTrue(n.startsWith("Vídeo ") && n.endsWith(".mp4"))
        assertEquals("Minha aula.mp4", com.soundless.app.media.MediaProbe.friendlyName("Minha aula.mp4"))
        val store = (ctx.applicationContext as SoundlessApp).container.projects
        val old = Uri.parse("content://sumiu/1")
        store.upsert(com.soundless.app.data.Project(old, "Aula", 9000, true, 0, CleanSettings(), null, TrimRange(), sizeBytes = 123456))
        val found = store.findSame(Uri.parse("content://novo/2"), 123456, 9100)
        assertEquals(old, found?.uri)
        assertEquals(null, store.findSame(Uri.parse("content://novo/2"), 999, 9100))
        store.remove(old)
    }

    /** Cortes com contexto: tomadas repetidas, pausas que respeitam a frase e corte pelo texto. */
    @Test
    fun f4_contextCuts() {
        // "eu fui no. eu fui no mercado ontem." -> a primeira tentativa sai
        fun ws(text: String, gapAfter: Map<Int, Long> = emptyMap()): List<com.soundless.app.core.SubWord> {
            var t = 0L
            return text.split(" ").mapIndexed { i, w -> val s = t; t += 300 + (gapAfter[i] ?: 60); com.soundless.app.core.SubWord(w, s, s + 300) }
        }
        val retake = SubtitleDoc(ws("Hoje eu vou mostrar. Hoje eu vou mostrar como limpar o áudio.", mapOf(3 to 700L)), language = "pt")
        val found = com.soundless.app.core.Disfluencies.detect(retake).filter { it.kind == com.soundless.app.core.DisfluencyKind.Retake }
        log("tomadas: ${found.map { it.text }}")
        assertEquals(1, found.size)
        assertEquals(listOf(0, 1, 2, 3), found[0].wordIdx)
        // no meio da frase: "eu fui no eu fui no mercado"
        val mid = SubtitleDoc(ws("ontem eu fui no eu fui no mercado comprar pão."), language = "pt")
        val f2 = com.soundless.app.core.Disfluencies.detect(mid).filter { it.kind == com.soundless.app.core.DisfluencyKind.Retake }
        log("recomeço: ${f2.map { it.text }}")
        assertTrue(f2.any { it.wordIdx == listOf(1, 2, 3) })
        // frases parecidas mas diferentes não contam
        val ok = SubtitleDoc(ws("Eu gosto de café. Eu gosto de chá também."), language = "pt")
        assertTrue(com.soundless.app.core.Disfluencies.detect(ok).none { it.kind == com.soundless.app.core.DisfluencyKind.Retake })

        // pausas: dentro da frase (sem pontuação) uma pausa de 600 ms fica; depois de ponto, sai
        val w = listOf(
            com.soundless.app.core.SubWord("vamos", 0, 300), com.soundless.app.core.SubWord("falar", 900, 1200),
            com.soundless.app.core.SubWord("disso.", 1300, 1700), com.soundless.app.core.SubWord("Agora", 2600, 2900),
        )
        val map = com.soundless.app.core.SpeechMap(null, 0, 0f)
        val keep = map.keepWithoutPauses(0L..3000L, w, 450, 110)!!
        log("trechos: $keep")
        assertTrue("pausa dentro da frase não pode sumir", keep.any { 300L in it && 900L in it })
        assertTrue("pausa entre frases deve ser cortada", keep.none { 2000L in it })

        // câmera que segue: com zoom 1,5× o centro da tela fica no rosto (aqui em x=0,4; y=0,45)
        val track = com.soundless.app.core.FaceTrack.build((0..50).map { i -> i * 200L to (0.4f to 0.45f) })!!
        val plan = com.soundless.app.core.MotionPlan(listOf(0L..10_000L), com.soundless.app.core.VideoEdit(followCam = true, followZoom = 1.5f), emptyList(), track)
        val st = com.soundless.app.core.MotionState()
        plan.at(5000, st)
        val m = FloatArray(9)
        com.soundless.app.core.Camera.matrix(9f / 16f, null, st, m)
        val srcX = -m[2] / m[0]
        val srcY = -m[5] / m[4]
        log("câmera que segue: centro da tela vem de x=${(srcX + 1) / 2}, y=${(1 - srcY) / 2} · zoom ${m[0]}")
        assertEquals(0.4f, (srcX + 1) / 2, 0.03f)
        assertEquals(0.45f, (1 - srcY) / 2, 0.03f)
        assertEquals(1.5f, m[0], 0.01f)

        // juntar/separar legendas
        val six = SubtitleDoc(words("um dois três quatro cinco seis", 0, 300)).let { it.copy(style = it.style.copy(maxWordsPerLine = 2, maxLines = 1)) }
        assertEquals(listOf(0, 1), six.cues()[0].wordIdx)
        val joined = six.copy(words = six.words.mapIndexed { i, w -> if (i == 1) w.copy(joinNext = true) else w })
        assertEquals(listOf(0, 1, 2), joined.cues()[0].wordIdx)
        val split = six.copy(words = six.words.mapIndexed { i, w -> if (i == 0) w.copy(breakAfter = true) else w })
        assertEquals(listOf(0), split.cues()[0].wordIdx)

        // pausado no fim do vídeo: a última legenda continua à vista para tocar e mover
        val rr = com.soundless.app.subtitles.SubtitleRenderer((ctx.applicationContext as SoundlessApp).container.fonts)
        val bb = android.graphics.Bitmap.createBitmap(360, 640, android.graphics.Bitmap.Config.ARGB_8888)
        val end = six.cues().last().endMs + 2000
        assertTrue(rr.draw(android.graphics.Canvas(bb), 360, 640, six, six.cues(), end).isEmpty())
        assertTrue(rr.draw(android.graphics.Canvas(bb), 360, 640, six, six.cues(), end, hold = true).isNotEmpty())

        // saída única: com pausa depois da legenda, a saída não pode tocar duas vezes
        run {
            val gap = SubtitleDoc(words("aê pessoal", 300, 300) + words("faz o era aí", 3000, 300)).let { d ->
                d.copy(style = d.style.copy(transIn = com.soundless.app.core.SubTransition.Fade, transOut = com.soundless.app.core.SubTransition.Fade, varyIn = false))
            }
            val cs = gap.cues()
            val c0 = cs[0]
            fun alpha(t: Long): Int {
                val bm = android.graphics.Bitmap.createBitmap(360, 640, android.graphics.Bitmap.Config.ARGB_8888)
                rr.draw(android.graphics.Canvas(bm), 360, 640, gap, cs, t)
                var mx = 0
                for (y in 0 until 640 step 2) for (x in 0 until 360 step 2) mx = maxOf(mx, android.graphics.Color.alpha(bm.getPixel(x, y)))
                return mx
            }
            // do meio da legenda até o fim da saída a opacidade só pode cair (nunca volta)
            var last = 256; var rises = 0
            var t = (c0.startMs + c0.endMs) / 2
            while (t < c0.endMs + 700) { val a = alpha(t); if (a > last + 40) rises++; last = a; t += 30 }
            log("saída única: voltas=$rises")
            assertEquals(0, rises)
        }

        // destaques: UMA lista e UM visual. Dinâmico → modelo → dinâmico mantém as mesmas palavras;
        // com o modelo, todos os destaques ficam com a cor do modelo (nunca duas cores)
        val theme = com.soundless.app.core.DynamicThemes.all.first { it.id == "hype" }
        val marked = SubtitleDoc(words("isso muda tudo no seu vídeo agora", 0, 300).mapIndexed { i, w -> if (i == 2 || i == 5) w.copy(style = com.soundless.app.core.WordStyle(accent = true)) else w })
        val dyn = com.soundless.app.core.DynamicLayout.generate(marked, theme, com.soundless.app.core.Energy.High)
        val accIdx = dyn.words.indices.filter { com.soundless.app.core.Accents.isAccent(dyn.words[it]) }
        val tpl = com.soundless.app.core.SubtitlePresets.all.first { it.category == "Retenção" }
        val asTpl = com.soundless.app.core.DynamicLayout.clear(dyn).copy(style = com.soundless.app.core.SubtitlePresets.applied(tpl))
        val res = com.soundless.app.core.Accents.resolve(asTpl)
        val colors = accIdx.map { res.words[it].style.color }.toSet()
        log("destaques $accIdx · cores no modelo $colors · cor do modelo ${Integer.toHexString(asTpl.style.accentMain)}")
        assertTrue(accIdx.isNotEmpty())
        assertEquals(setOf<Int?>(asTpl.style.accentMain), colors)
        assertTrue(res.words.indices.filter { it !in accIdx }.all { res.words[it].style.color == null })
        assertEquals(accIdx, asTpl.words.indices.filter { com.soundless.app.core.Accents.isAccent(asTpl.words[it]) })
        val back = com.soundless.app.core.DynamicLayout.generate(asTpl, theme, com.soundless.app.core.Energy.High)
        assertEquals(accIdx, back.words.indices.filter { com.soundless.app.core.Accents.isAccent(back.words[it]) })
        // estrela numa palavra nova: mesmo visual de destaque do modelo
        val extra = (marked.words.indices - accIdx.toSet()).first()
        val starred = com.soundless.app.core.Accents.resolve(com.soundless.app.core.DynamicLayout.toggleAccent(asTpl, extra, isolate = false))
        assertEquals(asTpl.style.accentMain, starred.words[extra].style.color)
    }

    /** Recorte da pessoa: a máscara é gerada para o vídeo todo e lida por instante. */
    @Test
    fun f5_personMask() = runBlocking {
        val src = File(ctx.cacheDir, "e2e_video.mp4")
        if (!src.exists()) return@runBlocking
        val m = com.soundless.app.media.MediaProbe.probe(ctx, Uri.fromFile(src))
        val f = File(ctx.cacheDir, "e2e_mask.pmsk").apply { delete() }
        val t0 = System.currentTimeMillis()
        com.soundless.app.media.PersonMasks.compute(ctx, m, f) { }
        log("máscara: ${System.currentTimeMillis() - t0} ms para ${m.durationMs} ms de vídeo, ${f.length()} bytes")
        val mf = com.soundless.app.media.PersonMaskFile(f)
        assertTrue(mf.count >= m.durationMs / 125)
        assertTrue(mf.at(m.durationMs / 2) != null)
        // a máscara apaga o texto onde houver pessoa (aqui, com máscara cheia, some tudo)
        val r = com.soundless.app.subtitles.SubtitleRenderer((ctx.applicationContext as SoundlessApp).container.fonts)
        val doc = SubtitleDoc(words("texto atrás", 0, 400)).let { it.copy(style = it.style.copy(behind = true, transIn = com.soundless.app.core.SubTransition.None)) }
        val bmp = android.graphics.Bitmap.createBitmap(360, 640, android.graphics.Bitmap.Config.ARGB_8888)
        val full = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ALPHA_8).apply { eraseColor(android.graphics.Color.BLACK) }
        val mat = com.soundless.app.media.PersonMasks.matrix(8, 8, 360, 640, 9f / 16f, null, null, 0)
        r.draw(android.graphics.Canvas(bmp), 360, 640, doc, doc.cues(), 600, behind = com.soundless.app.media.BehindMask(full, mat))
        val px = IntArray(360 * 640); bmp.getPixels(px, 0, 360, 0, 0, 360, 640)
        val visible = px.count { (it ushr 24) > 40 }
        log("pixels visíveis com a pessoa na frente: $visible")
        assertTrue(visible < 50)
        // só UMA palavra atrás: a outra continua visível; e a palavra movida sai do lugar
        val one = SubtitleDoc(words("atrás frente", 0, 400)).let { d ->
            d.copy(style = d.style.copy(transIn = com.soundless.app.core.SubTransition.None, animation = com.soundless.app.core.SubAnimation.None),
                words = d.words.mapIndexed { i, w -> if (i == 0) w.copy(style = w.style.copy(behind = true)) else w })
        }
        bmp.eraseColor(0)
        val boxes = r.draw(android.graphics.Canvas(bmp), 360, 640, one, one.cues(), 600, behind = com.soundless.app.media.BehindMask(full, mat))
        bmp.getPixels(px, 0, 360, 0, 0, 360, 640)
        val left = boxes.first { it.index == 0 }.rect
        val right = boxes.first { it.index == 1 }.rect
        fun ink(rc: android.graphics.RectF): Int { var n = 0; for (y in rc.top.toInt().coerceAtLeast(0) until rc.bottom.toInt().coerceAtMost(640)) for (x in rc.left.toInt().coerceAtLeast(0) until rc.right.toInt().coerceAtMost(360)) if ((px[y * 360 + x] ushr 24) > 40) n++; return n }
        log("palavra atrás: ${ink(left)} px · palavra na frente: ${ink(right)} px")
        assertTrue(ink(left) < 20 && ink(right) > 200)
        val moved = one.copy(words = one.words.mapIndexed { i, w -> if (i == 1) w.copy(style = w.style.copy(dy = -0.2f)) else w })
        val b2 = r.draw(android.graphics.Canvas(bmp), 360, 640, moved, moved.cues(), 600)
        val r2 = b2.first { it.index == 1 }.rect
        log("palavra movida: ${right.centerY()} -> ${r2.centerY()}")
        assertTrue(right.centerY() - r2.centerY() > 100)
        // caixa de fundo (linha) só atrás das palavras que já apareceram
        val boxed = SubtitleDoc(words("primeira segunda", 0, 1000)).let { d ->
            d.copy(style = d.style.copy(box = com.soundless.app.core.SubBox.Line, animation = com.soundless.app.core.SubAnimation.Reveal, transIn = com.soundless.app.core.SubTransition.None))
        }
        bmp.eraseColor(0)
        val b3 = r.draw(android.graphics.Canvas(bmp), 360, 640, boxed, boxed.cues(), 300)
        bmp.getPixels(px, 0, 360, 0, 0, 360, 640)
        // miolo da segunda palavra (o contorno/sombra da primeira encosta na borda)
        val second = android.graphics.RectF(b3.first { it.index == 1 }.rect).apply { inset(width() * 0.25f, height() * 0.15f) }
        log("caixa sobre palavra que ainda não apareceu: ${ink(second)} px")
        assertTrue(ink(second) < 30)
        mf.close()
    }

    /**
     * Telas reais do app: abre o editor com um vídeo e legendas, passa por cada aba e
     * ferramenta e salva capturas (para revisar o visual). Falha só se o app travar.
     */
    @Test
    fun g1_uiScreens() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val app = ctx.applicationContext as SoundlessApp
        val out = File(ctx.filesDir, "e2e_frames").apply { mkdirs() }
        val dev = androidx.test.uiautomator.UiDevice.getInstance(inst)
        runCatching { inst.uiAutomation.grantRuntimePermission(ctx.packageName, android.Manifest.permission.POST_NOTIFICATIONS) }
        runCatching { inst.uiAutomation.grantRuntimePermission(ctx.packageName, android.Manifest.permission.RECORD_AUDIO) }
        app.container.prefs.onboarded = true
        // vídeo de teste (o do d2) + legendas prontas com estilo dinâmico
        var src = File(ctx.cacheDir, "e2e_video.mp4")
        if (!src.exists()) runBlocking {
            val m0 = media(asset("en.wav"))
            val d = SubtitleDoc(words("Ask not what your country can do for you", 100, 250), language = "en")
            val r = ExportRunner(ctx, app.container.fonts).run(
                RenderRequest(m0, CleanSettings(), ExportOptions(format = ExportFormat.Mp4), TrimRange(), null, d, true, false, lyric = LyricVideo(enabled = true, presetId = "por-do-sol")),
            ) { }
            ctx.contentResolver.openInputStream(r.outputs.first().uri)!!.use { i -> src.outputStream().use { i.copyTo(it) } }
        }
        val uri = Uri.fromFile(src)
        val doc = SubtitleDoc(words("Isso muda tudo no seu vídeo agora mesmo com legenda bonita", 200, 330), language = "pt")
        val dyn = com.soundless.app.core.DynamicLayout.generate(doc, com.soundless.app.core.DynamicThemes.all.first(), com.soundless.app.core.Energy.Mid)
        app.container.subtitles.save(uri, dyn)

        android.os.StrictMode.setVmPolicy(android.os.StrictMode.VmPolicy.LAX)
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).setClassName(ctx, "com.soundless.app.MainActivity")
            .setDataAndType(uri, "video/mp4").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        ctx.startActivity(intent)
        // o emulador às vezes mostra "System UI isn't responding": fecha esperando
        fun dismiss() {
            repeat(3) {
                val w = runCatching { dev.findObject(androidx.test.uiautomator.By.text("Wait")) ?: dev.findObject(androidx.test.uiautomator.By.text("Aguardar")) }.getOrNull()
                if (w != null) { runCatching { w.click() }; Thread.sleep(800) } else return
            }
        }
        fun shot(name: String) {
            dismiss()
            dev.waitForIdle(1500)
            Thread.sleep(900)
            inst.uiAutomation.takeScreenshot()?.let { b ->
                File(out, "ui_$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
                b.recycle()
            }
            log("captura $name")
        }
        fun tap(text: String): Boolean {
            dismiss()
            // um painel aberto cobre a barra de categorias: fecha ("Pronto") e procura de novo
            var o = dev.wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(text)), 2500)
            if (o == null) {
                dev.findObject(androidx.test.uiautomator.By.desc("Pronto"))?.click()
                Thread.sleep(600)
                o = dev.wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(text)), 3000)
            }
            if (o == null) { log("não achei: $text"); return false }
            o.click(); return true
        }
        // a barra de ferramentas rola na horizontal: rola o contêiner rolável dela
        fun toolRow(): androidx.test.uiautomator.UiObject2? {
            var o = runCatching { dev.findObject(androidx.test.uiautomator.By.text("Efeitos")) ?: dev.findObject(androidx.test.uiautomator.By.text("Título")) }.getOrNull()
            while (o != null && !o.isScrollable) o = runCatching { o!!.parent }.getOrNull()
            return o
        }
        fun tapTool(text: String): Boolean {
            for (dir in listOf(androidx.test.uiautomator.Direction.RIGHT, androidx.test.uiautomator.Direction.LEFT)) repeat(5) {
                val hit = runCatching { dev.findObject(androidx.test.uiautomator.By.text(text))?.click() }.getOrNull()
                if (hit != null) return true
                runCatching {
                    // arrasta a própria barra de ferramentas (acha a altura dela por um rótulo visível)
                    val names = listOf("Estilos", "Efeitos", "Sons", "Título", "Traduzir", "Emojis", "Corrigir", "Fonte", "Cor", "Estilo", "Posição", "Tempo")
                    val any = names.firstNotNullOfOrNull { n -> dev.findObject(androidx.test.uiautomator.By.text(n)) }
                    if (any != null) {
                        val y = any.visibleBounds.centerY()
                        val w = dev.displayWidth
                        if (dir == androidx.test.uiautomator.Direction.RIGHT) dev.swipe(w * 8 / 10, y, w * 3 / 10, y, 25) else dev.swipe(w * 3 / 10, y, w * 8 / 10, y, 25)
                    } else toolRow()?.scroll(dir, 0.6f)
                }
                Thread.sleep(400)
            }
            log("não achei ferramenta: $text"); return false
        }
        repeat(6) { dismiss(); if (dev.wait(androidx.test.uiautomator.Until.hasObject(androidx.test.uiautomator.By.text("Legendas")), 5000)) return@repeat }
        shot("01_audio")
        if (tap("Cortes")) {
            shot("02_cortes")
            if (tap("Câmera")) {
                shot("02b_camera")
                // o cartão "Zoom" fica logo abaixo do resumo: rola pouco até ele aparecer
                var found = dev.findObject(androidx.test.uiautomator.By.textContains("Aproxima e volta"))
                // sobe um pouco; se passou do ponto, desce aos poucos até o cartão aparecer inteiro
                for (dy in listOf(-8, 4, 4, 4, 4, 4)) {
                    if (found != null && runCatching { found!!.visibleBounds.height() >= 10 }.getOrDefault(false)) break
                    val y0 = dev.displayHeight * 78 / 100
                    dev.swipe(dev.displayWidth / 2, y0, dev.displayWidth / 2, y0 + dev.displayHeight * dy / 100, 150); Thread.sleep(700)
                    found = dev.findObject(androidx.test.uiautomator.By.textContains("Aproxima e volta"))
                }
                if (found?.let { runCatching { it.click(); true }.getOrDefault(false) } == true) {
                    Thread.sleep(1500); shot("02c_zoom_colocado")
                    if (runCatching { dev.findObject(androidx.test.uiautomator.By.textContains("Forte 135")).click(); true }.getOrDefault(false)) { Thread.sleep(1200); shot("02d_zoom_forte") }
                }
                // fecha o painel: o efeito aparece como bloco na faixa Câmera
                dev.findObject(androidx.test.uiautomator.By.desc("Pronto"))?.click(); Thread.sleep(900)
                shot("02e_faixas_com_efeito")
                // arrastar na parte de baixo das faixas (sem bloco) rola a linha do tempo
                val yb = dev.displayHeight * 80 / 100
                dev.swipe(dev.displayWidth * 7 / 10, yb, dev.displayWidth * 3 / 10, yb, 40); Thread.sleep(700)
                shot("02f_faixas_roladas")
                // tocar num cartão de legenda na faixa: abre o menu Legendas na palavra, pronto para corrigir
                dev.click(dev.displayWidth * 16 / 100, dev.displayHeight * 523 / 640); Thread.sleep(1500)
                shot("02g_legenda_tocada")
                val opened = dev.findObject(androidx.test.uiautomator.By.clazz("android.widget.EditText")) != null
                log("menu legenda aberto? $opened campo: " + (dev.findObject(androidx.test.uiautomator.By.clazz("android.widget.EditText")) != null))
                assertTrue("tocar na legenda não abriu o menu", opened)
                dev.pressBack(); Thread.sleep(600); dev.pressBack(); Thread.sleep(600)
            }
        }
        if (tap("Música")) shot("03_musica")
        if (tap("Legendas")) {
            shot("04_legendas")
            for ((i, t) in listOf("Tempo", "Estilo", "Corrigir", "Posição", "Cor", "Fonte", "Título", "Estilos", "Efeitos").withIndex()) {
                if (runCatching { tapTool(t) }.getOrDefault(false)) shot("%02d_%s".format(5 + i, t.lowercase().replace("í", "i").replace("ç", "c").replace("ã", "a").replace("é", "e")))
            }
            // ferramentas rolam: captura também a parte de baixo de Efeitos
            if (tapTool("Efeitos")) {
                dev.swipe(dev.displayWidth / 2, dev.displayHeight * 9 / 10, dev.displayWidth / 2, dev.displayHeight * 6 / 10, 30)
                shot("16_efeitos_baixo")
            }
            // sons à mão: colocar um no ponto do vídeo e ver o bloco na faixa de sons
            if (runCatching { tapTool("Sons") }.getOrDefault(false)) {
                shot("16b_sons")
                val add = dev.findObject(androidx.test.uiautomator.By.desc("Colocar Whoosh"))
                if (add != null) { add.click(); Thread.sleep(800); shot("16c_som_colocado") }
            }
        }
        // deitado: vídeo fixo de um lado, ferramentas do outro; o vídeo não pode ficar minúsculo
        runCatching {
            dev.setOrientationLandscape(); Thread.sleep(2500); dismiss()
            shot("19_horizontal")
            val tv = dev.findObject(androidx.test.uiautomator.By.clazz("android.view.TextureView"))
            val b = tv?.visibleBounds
            val dens = ctx.resources.displayMetrics.density
            log("horizontal: vídeo ${b?.width()}x${b?.height()} px (tela ${dev.displayWidth}x${dev.displayHeight})")
            if (b != null) assertTrue("vídeo pequeno demais na horizontal: ${b.height() / dens} dp", b.height() / dens >= 160f)
            if (tap("Cortes")) shot("20_horizontal_cortes")
            if (tap("Legendas")) shot("21_horizontal_legendas")
        }.also { dev.setOrientationNatural(); Thread.sleep(1500) }.getOrThrow()
        if (tap("Exportar")) {
            shot("17_exportar")
            dev.swipe(dev.displayWidth / 2, dev.displayHeight * 9 / 10, dev.displayWidth / 2, dev.displayHeight * 4 / 10, 30)
            shot("18_exportar_baixo")
            dev.pressBack()
        }
        dev.pressBack(); dev.pressBack()
        shot("19_inicio")
        assertTrue(File(out, "ui_01_audio.png").exists())
    }

}
