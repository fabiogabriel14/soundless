package com.soundless.app.ui.subtitles

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import com.soundless.app.core.label
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusEvent
import kotlinx.coroutines.launch
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.soundless.app.core.MediaInfo
import com.soundless.app.core.SubAnimation
import com.soundless.app.core.SubBox
import com.soundless.app.core.SubTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import com.soundless.app.core.SubtitleDoc
import com.soundless.app.core.SubtitlePresets
import com.soundless.app.core.TextCase
import com.soundless.app.subtitles.Languages
import com.soundless.app.subtitles.WhisperModel
import com.soundless.app.ui.components.Chip
import com.soundless.app.ui.components.ConfirmDialog
import com.soundless.app.ui.components.IconBtn
import com.soundless.app.ui.components.Overline
import com.soundless.app.ui.components.ParamFader
import com.soundless.app.ui.components.PrimaryButton
import com.soundless.app.ui.components.SecondaryButton
import com.soundless.app.ui.components.Segmented
import com.soundless.app.ui.components.TextInputDialog
import com.soundless.app.ui.components.ToolBar
import com.soundless.app.ui.components.ToolItem
import com.soundless.app.ui.components.Toggle
import com.soundless.app.ui.editor.fmtTime
import com.soundless.app.ui.editor.MenuItem
import com.soundless.app.ui.icons.Ph
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.card
import com.soundless.app.ui.theme.Type
import java.util.Locale
import kotlin.math.abs

/** Ações que dependem da Activity (seletores de arquivo, player). */
class SubtitleHost(
    val pickFont: () -> Unit,
    val seek: (Long) -> Unit,
    val pause: () -> Unit,
    val generate: () -> Unit,
)

private enum class SubTool(val label: String, val icon: ImageVector) {
    Dynamic("Estilos", Ph.Lightning),
    Effects("Efeitos", Ph.Sparkle),
    Sounds("Sons", Ph.SpeakerSimpleHigh),
    Hook("Título", Ph.TextT),
    Translate("Traduzir", Ph.Translate),
    Emoji("Emojis", Ph.Smiley),
    Text("Corrigir", Ph.PencilSimple),
    Font("Fonte", Ph.TextAa),
    Color("Cor", Ph.Palette),
    Style("Estilo", Ph.PaintBucket),
    Position("Posição", Ph.ArrowsOutCardinal),
    Timing("Tempo", Ph.ClockCounterClockwise),
    /** Só áudio: vídeo com letra (fundo atrás das legendas). */
    Lyric("Fundo", Ph.FrameCorners),
}

/**
 * Área de legendas abaixo da prévia fixa. Uma barra diz O QUE está sendo editado
 * (todas as legendas ou uma palavra) e as ferramentas valem para esse alvo,
 * sem controles duplicados.
 */
@UnstableApi
@Composable
fun SubtitleTools(
    vm: SubtitlesViewModel,
    media: MediaInfo,
    host: SubtitleHost,
    positionMs: Long,
    modifier: Modifier = Modifier,
    /** Teclado aberto: esconde barras para o campo de texto ficar à vista. */
    compact: Boolean = false,
    /** Onda do áudio (para a linha do tempo das legendas). */
    peaks: FloatArray? = null,
    /** Abre direto nesta ferramenta, sozinha (pelo nome, ex.: "Sounds"): sem a barra de ferramentas. */
    only: String? = null,
    /** Ferramentas que ficam de fora (têm o seu próprio botão no editor). */
    exclude: Set<String> = emptySet(),
    /** Abre nesta ferramenta (com a barra normal), ex.: "Text" para corrigir a palavra tocada. */
    start: String? = null,
) {
    val u by vm.ui.collectAsState()
    val doc = u.doc
    Column(modifier) {
        if (doc == null || doc.words.isEmpty()) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (val ph = u.phase) {
                    is SubPhase.Working -> WorkingCard(ph, vm::cancel)
                    is SubPhase.Error -> { ErrorCard(ph.message, host.generate); GenerateCard(vm, u.model, u.language, host.generate) }
                    SubPhase.Idle -> GenerateCard(vm, u.model, u.language, host.generate)
                }
            }
            return@Column
        }
        val fixed = only?.let { n -> SubTool.entries.firstOrNull { it.name == n } }
        val startTool = start?.let { n -> SubTool.entries.firstOrNull { it.name == n } }
        var tool by rememberSaveable(only, start) { mutableStateOf(fixed ?: startTool ?: if (u.dynamicApplied) SubTool.Dynamic else SubTool.Text) }
        LaunchedEffect(tool) { vm.setEditingHook(tool == SubTool.Hook) }
        val selected = u.selected?.takeIf { it in doc.words.indices }

        if (!compact && fixed == null) {
            TargetBar(vm, doc, selected, u.canUndo, u.canRedo, host, u.moveScope, positionMs)
            // só áudio: "Fundo" vem primeiro (vídeo com letra)
            val tools = (if (media.hasVideo) SubTool.entries.filter { it != SubTool.Lyric } else listOf(SubTool.Lyric) + SubTool.entries.filter { it != SubTool.Lyric })
                .filter { it.name !in exclude }
            ToolBar(
                tools.map { ToolItem(it.label, it.icon) }, tools.indexOf(tool).coerceAtLeast(0),
                onSelect = { tool = tools[it] },
            )
        }
        // palavra escolhida no Texto: barra fixa (não rola com a lista)
        // (fica também com o teclado aberto: é nela que está o campo sendo digitado; se sumisse,
        // o campo perdia o foco e o teclado fechava na hora)
        if (tool == SubTool.Text && selected != null && selected in doc.words.indices) TextWordBar(vm, doc, selected)
        // prévia fixa só quando o vídeo não mostra nenhuma legenda neste ponto (senão o próprio
        // vídeo já é a prévia, e a faixa só ocuparia espaço)
        // prévia do efeito sempre visível com essas ferramentas (antes sumia e voltava conforme o vídeo tocava)
        if (!compact && tool in setOf(SubTool.Effects, SubTool.Style, SubTool.Color, SubTool.Font)) {
            val sample = remember(doc, selected) { previewSample(doc, selected) }
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) { EffectPreview(vm, sample) }
        }
        Column(
            // cada ferramenta abre sempre do começo
            Modifier.weight(1f).verticalScroll(remember(tool) { androidx.compose.foundation.ScrollState(0) }).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            (u.phase as? SubPhase.Working)?.let { WorkingCard(it, vm::cancel) }
            u.notice?.let { n ->
                Row(
                    Modifier.fillMaxWidth().card(RoundedCornerShape(10.dp))
                        .clickable { vm.clearNotice() }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Ph.Info, null, tint = Palette.Signal, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(n, style = Type.Small.copy(color = Palette.Text), modifier = Modifier.weight(1f))
                    Icon(Ph.X, "Fechar", tint = Palette.TextFaint, modifier = Modifier.size(14.dp))
                }
            }
            // alvo "Legenda desta tela" (sem palavra escolhida): as ferramentas mexem só nela
            val blockFirst = if (selected == null && u.moveScope == MoveScope.Block) vm.blockStart(null, positionMs) else null
            when (tool) {
                SubTool.Dynamic -> {
                    // uma só biblioteca de visuais: com destaque dinâmico ou simples
                    var simple by rememberSaveable { mutableStateOf(!u.dynamicApplied && doc.style.templateId != null) }
                    Segmented(listOf(false, true), simple, { if (it) "Simples" else "Com destaque" }, { simple = it }, Modifier.fillMaxWidth().padding(bottom = 10.dp))
                    if (simple) TemplatesTool(vm, doc) else DynamicTool(vm, doc, u.dynamicTheme, u.energy, u.dynamicApplied)
                }
                SubTool.Effects -> EffectsTool(vm, doc, selected)
                SubTool.Sounds -> SoundsTool(vm, doc, selected, positionMs, host)
                SubTool.Hook -> HookTool(vm, doc)
                SubTool.Translate -> TranslateTool(vm, doc, u, host)
                SubTool.Emoji -> EmojiTool(vm, doc, selected, u.autoEmoji, host)
                SubTool.Text -> TextTool(vm, doc, selected, positionMs, host)
                SubTool.Font -> FontTool(vm, doc, selected, host, blockFirst)
                SubTool.Color -> ColorTool(vm, doc, selected, blockFirst)
                SubTool.Style -> StyleTool(vm, doc, selected, blockFirst)
                SubTool.Position -> PositionTool(vm, doc, selected, u.moveScope, positionMs)
                SubTool.Timing -> TimingTool(vm, doc, selected, positionMs, media.durationMs, host, peaks)
                SubTool.Lyric -> LyricTool(vm, u.lyric)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ---------------------------------------------------------------- barra de alvo

@UnstableApi
@Composable
private fun TargetBar(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int?, canUndo: Boolean, canRedo: Boolean, host: SubtitleHost, scope: MoveScope, positionMs: Long) {
    var menu by remember { mutableStateOf(false) }
    var scopeMenu by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmRegen by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf(false) }
    var replaceFrom by remember { mutableStateOf<String?>(null) }

    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val word = selected?.let { doc.words[it] }
        Row(
            Modifier
                .weight(1f)
                .card(RoundedCornerShape(10.dp), selected = word != null)
                .border(1.dp, if (word != null) Palette.Signal.copy(alpha = 0.55f) else Palette.Line, RoundedCornerShape(10.dp))
                .padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (word != null) Text(
                "“${word.text.trim()}”",
                style = Type.Label.copy(color = Palette.Signal),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(vertical = 9.dp),
            ) else Box(Modifier.weight(1f)) {
                // alvo do arraste/pinça na prévia: só a legenda da tela ou todas do vídeo
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { scopeMenu = true }.padding(vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(scope.label, style = Type.Label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Icon(Ph.CaretDown, null, tint = Palette.TextDim, modifier = Modifier.padding(end = 8.dp).size(14.dp))
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = scopeMenu, onDismissRequest = { scopeMenu = false },
                    containerColor = Palette.PanelSolid, shape = RoundedCornerShape(16.dp),
                ) {
                    MoveScope.entries.forEach { m ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = {
                                Column(Modifier.padding(vertical = 4.dp)) {
                                    Text(m.label, style = Type.Label.copy(color = if (m == scope) Palette.Signal else Palette.Text))
                                    Text(m.hint, style = Type.Small)
                                }
                            },
                            onClick = { vm.setMoveScope(m); scopeMenu = false },
                        )
                    }
                    val first = vm.blockStart(null, positionMs)
                    val own = first?.let { doc.words[it].posX != null || doc.words[it].posY != null } == true
                    if (own && first != null) {
                        androidx.compose.material3.HorizontalDivider(color = Palette.Line)
                        androidx.compose.material3.DropdownMenuItem(
                            text = {
                                Column(Modifier.padding(vertical = 4.dp)) {
                                    Text("Usar esta posição em todas", style = Type.Label)
                                    Text("Todas as legendas do vídeo vão para onde está a da tela.", style = Type.Small)
                                }
                            },
                            onClick = { vm.alignAllTo(first); vm.setMoveScope(MoveScope.All); scopeMenu = false },
                        )
                    }
                }
            }
            if (selected != null) {
                val accent = com.soundless.app.core.DynamicLayout.isAccent(doc.words[selected])
                IconBtn(if (accent) Ph.StarFill else Ph.Star, if (accent) "Tirar do destaque" else "Colocar em destaque",
                    { vm.toggleAccent(selected) }, size = 34.dp, active = accent)
                // tira só esta palavra da legenda (o som do vídeo não muda)
                IconBtn(Ph.Trash, "Apagar esta palavra da legenda", { vm.deleteWord(selected) }, size = 34.dp)
                IconBtn(Ph.CaretLeft, "Palavra anterior", { vm.selectRelative(-1); doc.words.getOrNull(selected - 1)?.let { host.seek(it.startMs + 10) } }, enabled = selected > 0, size = 34.dp)
                IconBtn(Ph.CaretRight, "Próxima palavra", { vm.selectRelative(1); doc.words.getOrNull(selected + 1)?.let { host.seek(it.startMs + 10) } }, enabled = selected < doc.words.lastIndex, size = 34.dp)
                IconBtn(Ph.X, "Voltar a editar todas", { vm.select(null) }, size = 34.dp)
            }
        }
        IconBtn(Ph.ArrowUUpLeft, "Desfazer", vm::undo, enabled = canUndo, size = 38.dp)
        IconBtn(Ph.ArrowUUpRight, "Refazer", vm::redo, enabled = canRedo, size = 38.dp)
        IconBtn(Ph.DotsThreeVertical, "Mais opções", { menu = true }, size = 38.dp)
    }

    if (menu) {
        com.soundless.app.ui.components.AppDialog({ menu = false }) {
            Text("Legendas", style = Type.Title)
            Text("${doc.words.size} palavras · ${doc.cues().size} blocos" + (SubSource.entries.firstOrNull { it.key == doc.audioSource }?.let { " · geradas com: ${it.label.lowercase()}" } ?: ""), style = Type.Small)
            Spacer(Modifier.height(10.dp))
            MenuItem(Ph.MagnifyingGlass, "Substituir palavra em todo o texto") { menu = false; replacing = true }
            MenuItem(Ph.ArrowCounterClockwise, "Remover estilos de todas as palavras") { menu = false; vm.resetAllWordStyles() }
            MenuItem(Ph.ArrowsClockwise, "Gerar de novo") { menu = false; confirmRegen = true }
            MenuItem(Ph.Trash, "Apagar legendas", danger = true) { menu = false; confirmClear = true }
        }
    }
    if (confirmClear) ConfirmDialog("Apagar as legendas?", "Texto e estilos deste arquivo serão removidos.", "Apagar", danger = true,
        onConfirm = { vm.clearAll(); confirmClear = false }, onDismiss = { confirmClear = false })
    if (confirmRegen) {
        val su by vm.ui.collectAsState()
        com.soundless.app.ui.components.AppDialog({ confirmRegen = false; vm.setAudioSource(null) }) {
            Text("Gerar de novo?", style = Type.Title)
            Text("As edições de texto e de palavras serão substituídas. O estilo geral é mantido.", style = Type.Small, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            SourcePicker(su.audioSource, music = su.audioOnly, onPick = vm::setAudioSource)
            Spacer(Modifier.height(12.dp))
            PrimaryButton(Ph.ArrowsClockwise, "Gerar", enabled = su.audioSource != null) { confirmRegen = false; host.generate() }
            SecondaryButton(null, "Cancelar", Modifier.fillMaxWidth().padding(top = 8.dp)) { confirmRegen = false; vm.setAudioSource(null) }
        }
    }
    if (replacing) TextInputDialog("Substituir palavra", "", "Próximo", { replaceFrom = it; replacing = false }, { replacing = false },
        hint = "Ex.: um nome que saiu errado.")
    replaceFrom?.let { from ->
        TextInputDialog("Trocar “$from” por", from, "Substituir", { vm.replaceAll(from, it); replaceFrom = null }, { replaceFrom = null })
    }
}

// ---------------------------------------------------------------- ferramentas

@UnstableApi
@Composable
private fun DynamicTool(vm: SubtitlesViewModel, doc: SubtitleDoc, themeId: String, energy: com.soundless.app.core.Energy, applied: Boolean) {
    LabeledRow("Energia") {
        Segmented(com.soundless.app.core.Energy.entries.toList(), energy, { it.label }, { e -> vm.applyDynamic(themeId, e) }, Modifier.fillMaxWidth())
        Text(
            when (energy) {
                com.soundless.app.core.Energy.Low -> "Poucas palavras em destaque, tudo centralizado."
                com.soundless.app.core.Energy.Mid -> "Destaques frequentes e alinhamento variando."
                com.soundless.app.core.Energy.High -> "Blocos curtos, mais destaques, posições e inclinações variadas."
            },
            style = Type.Small, modifier = Modifier.padding(top = 6.dp),
        )
    }
    val emojiOn by vm.ui.collectAsState()
    Toggle("Emojis automáticos", emojiOn.autoEmoji, { on -> vm.setAutoEmoji(on) }, hint = "Emoji que combina acima das palavras de destaque.")
    com.soundless.app.core.DynamicThemes.groups.forEach { (group, themes) ->
    Overline(group, Modifier.padding(top = 10.dp, bottom = 4.dp))
    themes.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { th ->
                val on = applied && th.id == themeId
                val sample = remember(th.id) { com.soundless.app.core.DynamicLayout.sample(th) }
                Column(
                    Modifier
                        .weight(1f)
                        .card(RoundedCornerShape(12.dp))
                        .border(if (on) 2.dp else 1.dp, if (on) Palette.Signal else Palette.Line, RoundedCornerShape(12.dp))
                        .clickable { vm.applyDynamic(th.id, energy) },
                ) {
                    Box(Modifier.fillMaxWidth().height(110.dp).videoBackdrop(vm)) {
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                            drawIntoCanvas { c ->
                                val scale = 0.5f
                                val vw = size.width / scale
                                val vh = size.height / scale * 1.9f
                                val nc = c.nativeCanvas
                                nc.save()
                                nc.scale(scale, scale)
                                nc.translate(0f, (size.height / scale - vh) / 2f)
                                vm.renderer.draw(nc, vw.toInt(), vh.toInt(), sample, sample.cues(), 1700)
                                nc.restore()
                            }
                        }
                    }
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(th.name, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text), modifier = Modifier.weight(1f))
                            if (on) Icon(Ph.Check, null, tint = Palette.Signal, modifier = Modifier.size(14.dp))
                        }
                        Text(th.note, style = Type.Small, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    }
    if (applied) {
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Refazer escolhas", false, { vm.applyDynamic() }, icon = Ph.ArrowsClockwise)
            Chip("Voltar ao simples", false, { vm.clearDynamic() }, icon = Ph.ArrowCounterClockwise)
        }
        Hint("Toque duas vezes numa palavra para destacar.")
    }
}

@UnstableApi
@Composable
private fun TemplatesTool(vm: SubtitlesViewModel, doc: SubtitleDoc) {
    MyStylesSection(vm, doc)
    
    // miniaturas em duas colunas por categoria, desenhadas pelo mesmo renderizador da exportação
    SubtitlePresets.categories.forEach { cat ->
        Overline(cat, Modifier.padding(top = 12.dp, bottom = 4.dp))
        SubtitlePresets.all.filter { it.category == cat }.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { p -> TemplateCard(vm, doc, p, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@UnstableApi
@Composable
private fun TemplateCard(vm: SubtitlesViewModel, doc: SubtitleDoc, p: com.soundless.app.core.SubPreset, modifier: Modifier) {
    val style = remember(p) { SubtitlePresets.applied(p) }
    val on = doc.style.templateId == p.name || doc.style == style
    val sample = remember(style) { SubtitlePresets.sample(style) }
    // o modelo escolhido fica animando (entrada, palavras e saída)
    val tt = if (on) {
        val loop = rememberInfiniteTransition(label = "tpl")
        loop.animateFloat(0f, 2600f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "t").value
    } else 1300f
    Column(
        modifier
            .card(RoundedCornerShape(12.dp))
            .border(if (on) 2.dp else 1.dp, if (on) Palette.Signal else Palette.Line, RoundedCornerShape(12.dp))
            .clickable { vm.applyTemplate(p) },
    ) {
        Box(Modifier.fillMaxWidth().height(70.dp).videoBackdrop(vm)) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                drawIntoCanvas { c ->
                    // desenha como num vídeo vertical "virtual" mais alto e centraliza
                    // a faixa do meio na miniatura, para o texto ficar legível
                    val scale = 0.5f
                    val vw = size.width / scale
                    val vh = size.height / scale * 2.6f
                    val nc = c.nativeCanvas
                    nc.save()
                    nc.scale(scale, scale)
                    nc.translate(0f, (size.height / scale - vh) / 2f)
                    vm.renderer.draw(nc, vw.toInt(), vh.toInt(), sample, sample.cues(), tt.toLong())
                    nc.restore()
                }
            }
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text), modifier = Modifier.weight(1f), maxLines = 1)
                if (on) Icon(Ph.Check, null, tint = Palette.Signal, modifier = Modifier.size(14.dp))
            }
            Text(p.note, style = Type.Small, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Barra FIXA da palavra escolhida (não rola com a lista): editar o texto, levar para a linha
 * de baixo, excluir. Fica à vista enquanto você desce a lista e vê o resultado na prévia.
 */
@UnstableApi
@Composable
private fun TextWordBar(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int) {
    val focus = LocalFocusManager.current
    val w = doc.words[selected]
    // texto já selecionado: é só digitar a correção
    var tv by remember(selected) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(w.text, androidx.compose.ui.text.TextRange(0, w.text.length))) }
    val text = tv.text
    LaunchedEffect(text) { if (text != w.text) vm.wordText(selected, text) }
    // legenda tocada na faixa: o campo já vem com o cursor e o teclado aberto
    val req = remember { androidx.compose.ui.focus.FocusRequester() }
    val kb = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(selected) {
        if (vm.focusWordEdit.value) {
            vm.focusWordEdit.value = false
            kotlinx.coroutines.delay(320) // o menu termina de subir
            runCatching { req.requestFocus(); kb?.show() }
        }
    }
    val cue = remember(doc, selected) { doc.cues().firstOrNull { selected in it.wordIdx } }
    val first = cue == null || cue.wordIdx.first() == selected
    val prevBreak = selected > 0 && doc.words[selected - 1].lineBreak
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)
            .card(RoundedCornerShape(12.dp)).border(1.dp, Palette.Signal.copy(alpha = 0.4f), RoundedCornerShape(12.dp)).padding(10.dp),
    ) {
        BasicTextField(
            value = tv,
            onValueChange = { tv = if (it.text.length > 40) it.copy(text = it.text.take(40)) else it },
            singleLine = true,
            textStyle = Type.Title.copy(color = Palette.Text),
            cursorBrush = SolidColor(Palette.Signal),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth().focusRequester(req).clip(RoundedCornerShape(8.dp)).background(Palette.Bg).padding(horizontal = 10.dp, vertical = 8.dp),
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!first) Chip("Separar daqui", false, { vm.splitBefore(selected) }, icon = Ph.Scissors)
            if (!first) Chip("Descer de linha", prevBreak, { vm.toggleLineBreak(selected - 1) })
            Chip("Apagar palavra", false, { vm.deleteWord(selected) }, icon = Ph.Trash)
        }
    }
}

/**
 * A transcrição como ela vai aparecer: cada cartão é UMA legenda na tela, com as linhas dela.
 * ✂ entre duas palavras separa a legenda ali; "Juntar" une com a de baixo.
 */
@kotlin.OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@UnstableApi
@Composable
private fun TextTool(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int?, positionMs: Long, host: SubtitleHost) {
    val cues = remember(doc) { doc.cues() }
    Hint("Todas as legendas do vídeo, na ordem. Toque numa palavra para corrigir ou apagar só ela da legenda (o som não muda). ✂ separa, “Juntar” une com a de baixo. Para cortar o vídeo apagando falas, use Cortes → Pelo texto.")
    // navegação: qual legenda está tocando (ou a da palavra escolhida) e as vizinhas
    // abre do começo da lista; "Seguir o vídeo" acompanha a fala só se for ligado
    var follow by rememberSaveable { mutableStateOf(false) }
    val cur = cues.indexOfFirst { selected != null && selected in it.wordIdx }.takeIf { it >= 0 }
        ?: cues.indexOfLast { it.startMs <= positionMs }.coerceAtLeast(0)
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ph.CaretLeft, "Legenda anterior", { cues.getOrNull(cur - 1)?.let { host.seek(it.startMs + 10) } }, size = 36.dp)
        Text("${cur + 1} de ${cues.size}", style = Type.Label, modifier = Modifier.padding(horizontal = 4.dp))
        IconBtn(Ph.CaretRight, "Próxima legenda", { cues.getOrNull(cur + 1)?.let { host.seek(it.startMs + 10) } }, size = 36.dp)
        Spacer(Modifier.weight(1f))
        Chip("Seguir o vídeo", follow, { follow = !follow })
    }
    cues.forEachIndexed { k, cue ->
        val playing = positionMs >= cue.startMs && positionMs < cue.endMs
        val chosen = k == cur
        val req = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
        LaunchedEffect(chosen, follow) { if (chosen && follow) runCatching { req.bringIntoView() } }
        Column(
            Modifier.fillMaxWidth().padding(top = 8.dp)
                .bringIntoViewRequester(req)
                .card(RoundedCornerShape(12.dp), selected = chosen)
                .border(1.dp, if (playing || chosen) Palette.Signal.copy(alpha = 0.6f) else Palette.Line, RoundedCornerShape(12.dp))
                .clickable { host.seek(cue.startMs + 10) }
                .padding(10.dp),
        ) {
            Text(
                fmtTime(cue.startMs), style = Type.Value.copy(color = if (playing) Palette.Signal else Palette.TextFaint, fontSize = Type.Small.fontSize),
                modifier = Modifier.clickable { host.seek(cue.startMs + 10) },
            )
            // linhas da legenda (quebra de linha = linha nova aqui também)
            val lines = mutableListOf(mutableListOf<Int>())
            cue.wordIdx.forEach { i -> lines.last() += i; if (doc.words[i].lineBreak && i != cue.wordIdx.last()) lines += mutableListOf<Int>() }
            lines.forEach { line ->
                FlowRow(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    line.forEachIndexed { pos, i ->
                        if (pos > 0) {
                            Box(
                                Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).clickable { vm.splitBefore(i) },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Ph.Scissors, "Separar aqui", tint = Palette.TextFaint, modifier = Modifier.size(12.dp)) }
                        }
                        val w = doc.words[i]
                        val on = i == selected
                        Text(
                            w.text.trim(),
                            style = Type.Body.copy(
                                color = when { on -> Palette.Bg; !w.style.isEmpty -> Palette.Signal; else -> Palette.Text },
                                textDecoration = if (w.confidence < 0.55f) TextDecoration.Underline else null,
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (on) Palette.Signal else Palette.Panel)
                                .clickable { vm.select(i); host.pause(); host.seek(w.startMs + 10) }
                                .padding(horizontal = 7.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
        if (k < cues.lastIndex) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center) {
                Row(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.joinWithNext(cue.wordIdx.last()) }.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Ph.ArrowsInSimple, null, tint = Palette.TextFaint, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Juntar", style = Type.Small.copy(color = Palette.TextDim))
                }
            }
        }
    }
}

@UnstableApi
@Composable
private fun FontTool(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int?, host: SubtitleHost, blockFirst: Int?) {
    val user by vm.userFonts.collectAsState()
    val word = selected?.let { doc.words[it] }
    if (word == null && blockFirst != null) {
        // só a legenda da tela
        TargetNote("Mudando só a legenda desta tela.")
        val ws = doc.words[blockFirst].style
        FontPicker(vm.fonts, user, ws.fontId, { id -> vm.blockWordStyle(blockFirst) { it.copy(fontId = id) } }, host.pickFont, { vm.deleteFont(it.id) }, allowInherit = true)
        ParamFader(
            "Tamanho desta legenda", ws.scale ?: 1f, 0.5f..2.5f, 1f, { String.format(Locale.US, "%.0f%%", it * 100) },
            { v -> vm.setBlockScale(blockFirst, v) }, step = 0.05f,
        )
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Negrito", ws.bold == true, { val on = ws.bold != true; vm.blockWordStyle(blockFirst) { it.copy(bold = if (on) true else null) } }, icon = Ph.TextB)
            Chip("Itálico", ws.italic == true, { val on = ws.italic != true; vm.blockWordStyle(blockFirst) { it.copy(italic = if (on) true else null) } }, icon = Ph.TextItalic)
        }
        return
    }
    if (word == null) {
        FontPicker(vm.fonts, user, doc.style.fontId, { id -> if (id != null) vm.style { it.copy(fontId = id) } }, host.pickFont, { vm.deleteFont(it.id) })
        Hint("Segure uma fonte enviada por você para removê-la.")
        ParamFader("Tamanho", doc.style.sizePct, 2.5f..11f, 5.2f, { String.format(Locale.US, "%.1f%%", it) }, { v -> vm.style { it.copy(sizePct = v) } }, step = 0.1f)
        ParamFader("Espaço entre letras", doc.style.letterSpacing, -0.05f..0.3f, 0f, { String.format(Locale.US, "%+.2f", it) }, { v -> vm.style { it.copy(letterSpacing = v) } }, step = 0.01f, bipolar = true)
        LabeledRow("Letras") {
            Segmented(TextCase.entries.toList(), doc.style.textCase, { it.label }, { c -> vm.style { it.withCase(c) } }, Modifier.fillMaxWidth())
        }
    } else {
        val ws = word.style
        FontPicker(vm.fonts, user, ws.fontId, { id -> vm.wordStyle(selected) { it.copy(fontId = id) } }, host.pickFont, { vm.deleteFont(it.id) }, allowInherit = true)
        ParamFader(
            "Tamanho desta palavra", ws.scale ?: 1f, 0.5f..3f, 1f, { String.format(Locale.US, "%.0f%%", it * 100) },
            { v -> vm.wordStyle(selected) { it.copy(scale = if (abs(v - 1f) < 0.01f) null else v) } }, step = 0.05f,
        )
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Negrito", ws.bold == true, { vm.wordStyle(selected) { it.copy(bold = if (it.bold == true) null else true) } }, icon = Ph.TextB)
            Chip("Itálico", ws.italic == true, { vm.wordStyle(selected) { it.copy(italic = if (it.italic == true) null else true) } }, icon = Ph.TextItalic)
        }
        WordActions(vm, selected, word.text)
    }
}

@UnstableApi
@Composable
private fun ColorTool(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int?, blockFirst: Int?) {
    if (selected == null && blockFirst != null) {
        TargetNote("Mudando só a legenda desta tela.")
        val ws = doc.words[blockFirst].style
        LabeledRow("Cor desta legenda") { ColorRow(ws.color, { c -> vm.blockWordStyle(blockFirst) { it.copy(color = c) } }, allowNone = true, noneLabel = "Geral") }
        LabeledRow("Caixa atrás das palavras") { ColorRow(ws.highlight, { c -> vm.blockWordStyle(blockFirst) { it.copy(highlight = c) } }, allowNone = true, noneLabel = "Sem") }
        return
    }
    if (selected == null) {
        val st = doc.style
        LabeledRow("Texto") { ColorRow(st.color, { c -> c?.let { col -> vm.style { it.copy(color = col) } } }) }
        LabeledRow(if (st.alternateColors) "Segunda cor (alternada)" else "Palavra sendo falada") {
            ColorRow(st.activeColor, { c -> c?.let { col -> vm.style { it.copy(activeColor = col) } } })
        }
        Toggle("Cores alternadas", st.alternateColors, { on -> vm.style { it.copy(alternateColors = on) } })
        Divider()
        // palavras de destaque: UMA lista e UM visual, valem para modelos e para o modo dinâmico
        val accents = remember(doc.words) { doc.words.count { com.soundless.app.core.Accents.isAccent(it) } }
        Overline(if (accents > 0) "Palavras de destaque ($accents)" else "Palavras de destaque")
        Text(
            "Toque duas vezes numa palavra na prévia para destacar ou tirar o destaque. A cor e o tamanho valem para todas.",
            style = Type.Small, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        )
        if (accents > 0) {
            LabeledRow("Cor do destaque") { ColorRow(st.accentMain, { c -> c?.let { col -> vm.setAccentColor(col) } }) }
            ParamFader("Tamanho do destaque", st.accentScale, 1f..2.6f, 1.25f, { String.format(Locale.US, "%.0f%%", it * 100) },
                { v -> vm.setAccentScale(v) }, step = 0.05f)
        }
        Chip(if (accents > 0) "Escolher de novo automaticamente" else "Escolher automaticamente", false, { vm.repickAccents() }, icon = Ph.ArrowsClockwise)
    } else {
        val ws = doc.words[selected].style
        LabeledRow("Cor desta palavra") { ColorRow(ws.color, { c -> vm.wordStyle(selected) { it.copy(color = c) } }, allowNone = true) }
        LabeledRow("Destaque (caixa atrás)") { ColorRow(ws.highlight, { c -> vm.wordStyle(selected) { it.copy(highlight = c) } }, allowNone = true, noneLabel = "Sem") }
        WordActions(vm, selected, doc.words[selected].text)
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
private fun StyleTool(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int?, blockFirst: Int?) {
    val st = doc.style
    if (blockFirst != null) {
        // o que dá para ter só nesta legenda; o resto do estilo vale para todas
        TargetNote("Mudando só a legenda desta tela.")
        val own = doc.words[blockFirst].depth
        ParamFader("3D desta legenda", own ?: st.depthPct, 0f..20f, st.depthPct, { if (it < 0.5f) "sem" else "${it.toInt()}%" },
            { v -> vm.setDepth(blockFirst, if (v < 0.5f) 0f else v) }, step = 1f)
        Overline("Para todas as legendas", Modifier.padding(top = 12.dp))
    }
    if (selected != null) AppliesToAll(vm)
    if (selected != null) {
        val ws = doc.words[selected].style
        BehindToggle(vm, "Esta palavra atrás da pessoa", ws.behind ?: st.behind) { vm.setWordBehind(selected, it) }
        if (ws.dx != null || ws.dy != null) Chip("Palavra de volta ao lugar", false, { vm.resetWordPosition(selected) }, icon = Ph.ArrowCounterClockwise)
        Hint("Arraste a palavra selecionada na prévia para colocá-la onde quiser.")
    } else {
        BehindToggle(vm, "Legenda atrás da pessoa", st.behind) { vm.setSubsBehind(it) }
        BehindToggle(vm, "Parede 3D", st.wall3d, hint = "A legenda fica colada no cenário: anda junto quando a câmera mexe, em perspectiva.", working = "Medindo o movimento da câmera") { vm.setWall3d(it) }
        if (st.wall3d) {
            ParamFader("Inclinação da parede", st.wallAngle, -45f..45f, -24f, { "${it.toInt()}°" }, { v -> vm.setWallAngle(v) }, bipolar = true, step = 1f)
            Toggle("Letras 3D com sombra na parede", st.wallShadow, { on -> vm.style { it.copy(wallShadow = on) } },
                hint = "Letras com volume e uma sombra projetada no cenário, como se estivessem presas nele.")
        }
    }
    
    ParamFader("Contorno", st.strokePct, 0f..30f, 14f, { if (it < 0.5f) "sem" else "${it.toInt()}%" }, { v -> vm.style { it.copy(strokePct = v) } }, step = 1f)
    if (st.strokePct >= 0.5f) LabeledRow("Cor do contorno") { ColorRow(st.strokeColor, { c -> c?.let { col -> vm.style { it.copy(strokeColor = col) } } }) }
    Toggle("Sombra", st.shadow, { on -> vm.style { it.copy(shadow = on) } })
    Toggle("Brilho neon", st.glow, { on -> vm.style { it.copy(glow = on) } }, hint = "Halo na cor do texto. Fica melhor sem contorno.")
    Toggle("Linhas escalonadas", st.stagger, { on -> vm.style { it.copy(stagger = on) } }, hint = "Linhas encavaladas, uma puxada para cada lado.")
    Toggle("Degradê", st.gradientColor != null, { on -> vm.style { it.copy(gradientColor = if (on) 0xFFF472B6.toInt() else null) } }, hint = "Cor do texto em cima, segunda cor embaixo.")
    st.gradientColor?.let { g -> LabeledRow("Cor de baixo do degradê") { ColorRow(g, { c -> c?.let { col -> vm.style { it.copy(gradientColor = col) } } }) } }
    if (blockFirst == null) ParamFader("3D / sombra dura", st.depthPct, 0f..20f, 0f, { if (it < 0.5f) "sem" else "${it.toInt()}%" }, { v -> vm.setDepth(null, if (v < 0.5f) 0f else v) }, step = 1f)
    if (st.depthPct >= 0.5f) LabeledRow("Cor do 3D") { ColorRow(st.depthColor, { c -> c?.let { col -> vm.style { it.copy(depthColor = col) } } }) }
    ParamFader("Contorno externo (adesivo)", st.outline2Pct, 0f..14f, 0f, { if (it < 0.5f) "sem" else "${it.toInt()}%" }, { v -> vm.style { it.copy(outline2Pct = if (v < 0.5f) 0f else v) } }, step = 1f)
    if (st.outline2Pct >= 0.5f) LabeledRow("Cor do contorno externo") { ColorRow(st.outline2Color, { c -> c?.let { col -> vm.style { it.copy(outline2Color = col) } } }) }
    LabeledRow("Caixa de fundo") {
        Segmented(SubBox.entries.toList(), st.box, { it.label }, { b -> vm.style { it.copy(box = b) } }, Modifier.fillMaxWidth())
        Text(st.box.detail, style = Type.Small, modifier = Modifier.padding(top = 6.dp))
    }
    if (st.box != SubBox.None) {
        LabeledRow("Cor da caixa") {
            ColorRow(st.boxColor or 0xFF000000.toInt(), { c -> c?.let { col -> vm.style { it.copy(boxColor = (col and 0x00FFFFFF) or (it.boxColor and 0xFF000000.toInt())) } } })
        }
        ParamFader(
            "Opacidade da caixa", ((st.boxColor ushr 24) and 0xFF) / 255f, 0.2f..1f, 0.8f, { "${(it * 100).toInt()}%" },
            { v -> vm.style { it.copy(boxColor = (it.boxColor and 0x00FFFFFF) or ((v * 255).toInt() shl 24)) } }, step = 0.05f,
        )
    }
}

@UnstableApi
@Composable
private fun PositionTool(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int?, scope: MoveScope, positionMs: Long) {
    val st = doc.style
    // o alvo vem da barra de cima (Todas as legendas / Legenda desta tela / palavra): um lugar só
    if (selected != null) {
        TargetNote("Mudando só a palavra “${doc.words[selected].text.trim()}”. Arraste-a na prévia para colocá-la onde quiser.")
        val ws = doc.words[selected].style
        if (ws.dx != null || ws.dy != null) Chip("Palavra de volta ao lugar", false, { vm.resetWordPosition(selected) }, icon = Ph.ArrowCounterClockwise)
        Hint("Na prévia: arraste em qualquer lugar para mover, use dois dedos para aumentar e girar.")
        return
    }
    val first = vm.blockStart(null, positionMs)
    if (scope == MoveScope.Block) {
        val w = first?.let { doc.words[it] }
        if (w == null || first == null) {
            Hint("Dê play ou toque numa legenda na prévia para escolher qual mexer.")
        } else {
            TargetNote("Mudando só a legenda desta tela.")
            val x = w.posX ?: st.positionX
            val y = w.posY ?: st.positionY
            ParamFader("Horizontal", x, 0.05f..0.95f, st.positionX, { "${(it * 100).toInt()}%" }, { v -> vm.moveTo(first, v, y) }, step = 0.01f)
            ParamFader("Vertical", y, 0.05f..0.95f, st.positionY, { "${(it * 100).toInt()}%" }, { v -> vm.moveTo(first, x, v) }, step = 0.01f)
            ParamFader("Inclinação", w.rotation ?: st.rotation, -30f..30f, st.rotation, { String.format(Locale.US, "%+.0f°", it) }, { v -> vm.setRotation(first, v) }, bipolar = true, step = 1f)
            LabeledRow("Alinhamento") {
                Segmented(listOf(0, 1, 2), w.align ?: st.align, { listOf("Esquerda", "Centro", "Direita")[it] }, { a -> vm.setBlockAlign(first, a) }, Modifier.fillMaxWidth())
            }
            if (w.posX != null || w.posY != null || w.rotation != null || w.align != null || w.depth != null) {
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Voltar ao geral", false, { vm.resetBlockPosition(first) }, icon = Ph.ArrowCounterClockwise)
                }
            }
        }
    } else {
        TargetNote("Mudando todas as legendas do vídeo.")
        ParamFader("Horizontal", st.positionX, 0.05f..0.95f, 0.5f, { "${(it * 100).toInt()}%" }, { v -> vm.moveAll(v, st.positionY) }, step = 0.01f)
        ParamFader("Vertical", st.positionY, 0.05f..0.95f, 0.78f, { "${(it * 100).toInt()}%" }, { v -> vm.moveAll(st.positionX, v) }, step = 0.01f,
            hint = "Reels e TikTok: entre 65% e 80%.")
        ParamFader("Inclinação", st.rotation, -30f..30f, 0f, { String.format(Locale.US, "%+.0f°", it) }, { v -> vm.setRotation(null, v) }, bipolar = true, step = 1f)
        LabeledRow("Alinhamento") {
            Segmented(listOf(0, 1, 2), st.align, { listOf("Esquerda", "Centro", "Direita")[it] }, { a -> vm.style { it.copy(align = a) } }, Modifier.fillMaxWidth())
        }
        if (doc.words.any { it.posX != null || it.posY != null || it.rotation != null || it.depth != null }) {
            Row(Modifier.padding(top = 6.dp)) {
                Chip("Tirar os ajustes próprios das legendas", false, { vm.resetAllBlockPositions() }, icon = Ph.CrosshairSimple)
            }
        }
    }
    Hint("Na prévia: arraste em qualquer lugar para mover e use dois dedos para aumentar e girar. Vale para o que está escolhido na barra de cima.")
    Divider()
    Overline("Quebra das legendas", Modifier.padding(top = 4.dp))
    ParamFader("Palavras por linha", st.maxWordsPerLine.toFloat(), 1f..8f, 4f, { "${it.toInt()}" }, { v -> vm.style { it.copy(maxWordsPerLine = v.toInt()) } }, step = 1f)
    ParamFader("Linhas por bloco", st.maxLines.toFloat(), 1f..3f, 2f, { "${it.toInt()}" }, { v -> vm.style { it.copy(maxLines = v.toInt()) } }, step = 1f)
}

@UnstableApi
@Composable
private fun TimingTool(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int?, positionMs: Long, durationMs: Long, host: SubtitleHost, peaks: FloatArray?) {
    SubtitleTimeline(
        doc, positionMs, durationMs, selected,
        peaks = peaks,
        onSeek = host.seek,
        onSelect = { i -> vm.select(i); host.pause() },
        onRetime = { f, l, s, e -> vm.retimeCue(f, l, s, e) },
    )
    Divider()
    if (selected != null) {
        val w = doc.words[selected]
        Overline("Esta palavra")
        Row(Modifier.padding(top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(String.format(Locale.US, "%.2f s → %.2f s", w.startMs / 1000f, w.endMs / 1000f), style = Type.Value, modifier = Modifier.weight(1f))
            Chip("−50 ms", false, { vm.nudgeWord(selected, -50, -50) })
            Spacer(Modifier.width(6.dp))
            Chip("+50 ms", false, { vm.nudgeWord(selected, 50, 50) })
        }
        Divider()
    }
    Overline("Todas as legendas", Modifier.padding(top = 4.dp))
    
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(-500L, -100L, 100L, 500L).forEach { d -> Chip(if (d > 0) "+$d ms" else "$d ms", false, { vm.shiftAll(d) }) }
    }
}

// ---------------------------------------------------------------- peças

// ---------------------------------------------------------------- título de gancho

@UnstableApi
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HookTool(vm: SubtitlesViewModel, doc: SubtitleDoc) {
    val hook = doc.hook
    Hint("Texto ou logo em destaque: você escolhe quando entra, quanto tempo fica e como entra e sai.")
    val pickLogo = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.setHookImage(uri)
    }
    var text by remember(hook == null) { mutableStateOf(hook?.text ?: "") }
    val focus = LocalFocusManager.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            text,
            { v -> text = v; vm.setHook { h -> if (v.isBlank()) h?.copy(text = "") else (h ?: com.soundless.app.core.HookTitle(v)).copy(text = v) } },
            textStyle = Type.Title.copy(color = Palette.Text),
            cursorBrush = SolidColor(Palette.Signal),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(Palette.Bg)
                .border(1.dp, Palette.LineStrong, RoundedCornerShape(10.dp)).padding(12.dp),
            decorationBox = { inner ->
                if (text.isEmpty()) Text("Ex.: 3 erros que todo mundo comete", style = Type.Title.copy(color = Palette.TextFaint))
                inner()
            },
        )
    }
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Sugerir pela fala", false, {
            val t = com.soundless.app.core.HookStyles.suggest(doc)
            text = t
            vm.setHook { h -> (h ?: com.soundless.app.core.HookTitle(t)).copy(text = t) }
        }, icon = Ph.MagicWand)
        if (hook != null) Chip("Remover", false, { text = ""; vm.setHook { null } }, icon = Ph.Trash)
    }
    // logo (PNG com fundo transparente fica perfeito)
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        val logoBmp = remember(hook?.image) { hook?.image?.let { p -> runCatching { android.graphics.BitmapFactory.decodeFile(p, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap() }.getOrNull() } }
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(androidx.compose.ui.graphics.Color(0xFF2A2D33))
                .border(1.dp, Palette.Line, RoundedCornerShape(10.dp)).clickable { pickLogo.launch("image/*") },
            contentAlignment = Alignment.Center,
        ) {
            if (logoBmp != null) androidx.compose.foundation.Image(logoBmp, "Logo", Modifier.fillMaxSize().padding(6.dp), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            else androidx.compose.material3.Icon(Ph.Plus, null, tint = Palette.TextDim, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(if (hook?.image != null) "Logo no título" else "Adicionar logo", style = Type.Label.copy(color = Palette.Text))
            Text(if (hook?.image != null) "Com texto, ele fica embaixo do logo." else "Use um PNG com fundo transparente.", style = Type.Small.copy(color = Palette.TextDim))
        }
        if (hook?.image != null) Chip("Tirar", false, { vm.setHookImage(null) }, icon = Ph.Trash)
        else Chip("Escolher", false, { pickLogo.launch("image/*") }, icon = Ph.Plus)
    }
    val h = hook ?: com.soundless.app.core.HookTitle(text.ifBlank { "Seu título aqui" })
    if (h.image != null) ParamFader("Tamanho do logo", h.imageScale, 0.1f..0.9f, 0.4f, { "${(it * 100).toInt()}%" },
        { v -> vm.setHook { x -> (x ?: h).copy(imageScale = v) } }, step = 0.01f)

    Overline("Tempo", Modifier.padding(top = 12.dp))
    val lastMs = (doc.words.lastOrNull()?.endMs ?: 0L).coerceAtLeast(10_000L).coerceAtMost(180_000L)
    ParamFader("Aparece em", h.startMs / 1000f, 0f..(lastMs / 1000f), 0f, { String.format(Locale.US, "%.1f s", it) },
        { v -> vm.setHook { x -> (x ?: h).copy(startMs = (v * 1000).toLong()) } }, step = 0.1f)
    ParamFader("Fica na tela", h.durationMs / 1000f, 1f..15f, 3f, { String.format(Locale.US, "%.1f s", it) },
        { v -> vm.setHook { x -> (x ?: h).copy(durationMs = (v * 1000).toLong()) } }, step = 0.5f)
    Text(
        String.format(Locale.US, "Entra em %.1f s e sai em %.1f s.", h.startMs / 1000f, h.endMs / 1000f),
        style = Type.Small.copy(color = Palette.TextDim), modifier = Modifier.padding(top = 2.dp),
    )

    Overline("Entrada", Modifier.padding(top = 12.dp))
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.soundless.app.core.HookIn.entries.forEach { a -> Chip(a.label, h.inAnim == a, { vm.setHook { x -> (x ?: h).copy(inAnim = a) } }) }
    }
    Overline("Saída", Modifier.padding(top = 12.dp))
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.soundless.app.core.HookOut.entries.forEach { a -> Chip(a.label, h.outAnim == a, { vm.setHook { x -> (x ?: h).copy(outAnim = a) } }) }
    }

    Overline("Lugar", Modifier.padding(top = 12.dp))
    ParamFader("Altura", 1f - h.positionY, 0.05f..0.95f, 0.8f, { "${(it * 100).toInt()}%" },
        { v -> vm.setHook { x -> (x ?: h).copy(positionY = 1f - v) } }, step = 0.01f)
    if (hook != null && hook.visible) BehindToggle(vm, "Título atrás da pessoa", hook.behind) { vm.setHookBehind(it) }
    Overline("${com.soundless.app.core.HookStyles.all.size} estilos", Modifier.padding(top = 8.dp, bottom = 4.dp))
    com.soundless.app.core.HookStyles.all.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { st ->
                val on = h.styleId == st.id
                Column(
                    Modifier.weight(1f).card(RoundedCornerShape(12.dp))
                        .border(if (on) 2.dp else 1.dp, if (on) Palette.Signal else Palette.Line, RoundedCornerShape(12.dp))
                        .clickable { vm.setHook { x -> (x ?: h).copy(styleId = st.id, text = (x?.text ?: text).ifBlank { "Seu título aqui" }) } },
                ) {
                    Box(Modifier.fillMaxWidth().height(84.dp).videoBackdrop(vm)) {
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                            drawIntoCanvas { c ->
                                val sample = com.soundless.app.core.HookTitle(h.text.ifBlank { "Seu título aqui" }.take(28), st.id, 3000, 0.5f)
                                val scale = 0.5f
                                val nc = c.nativeCanvas
                                nc.save()
                                nc.scale(scale, scale)
                                val vw = size.width / scale
                                val vh = size.height / scale * 2.2f
                                nc.translate(0f, (size.height / scale - vh) / 2f)
                                vm.renderer.drawHook(nc, vw.toInt(), vh.toInt(), sample, 1500)
                                nc.restore()
                            }
                        }
                    }
                    Text(st.name, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text), modifier = Modifier.padding(10.dp))
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

// ---------------------------------------------------------------- tradução

@UnstableApi
@Composable
private fun TranslateTool(vm: SubtitlesViewModel, doc: SubtitleDoc, u: SubtitlesUi, host: SubtitleHost) {
    val busy = u.phase is SubPhase.Working
    Hint("Cada idioma baixa uma vez (~30 MB) e depois funciona offline.")
    Overline("Para qual idioma", Modifier.padding(top = 4.dp))
    com.soundless.app.subtitles.SubTranslator.languages.filter { it.code != doc.language }.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { l ->
                val on = u.translateTo == l.code
                Row(
                    Modifier.weight(1f).card(RoundedCornerShape(10.dp), selected = on)
                        .border(1.dp, if (on) Palette.Signal else Palette.Line, RoundedCornerShape(10.dp))
                        .clickable { vm.setTranslateTarget(l.code) }.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(l.flag, style = Type.Label)
                    Spacer(Modifier.width(6.dp))
                    Text(l.label, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text), maxLines = 1)
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    LabeledRow("Como mostrar") {
        Segmented(
            com.soundless.app.subtitles.SubTranslator.Mode.entries.toList(), u.translateMode, { it.label }, vm::setTranslateMode,
            Modifier.fillMaxWidth(),
        )
    }
    Text(u.translateMode.detail + ".", style = Type.Small, modifier = Modifier.padding(bottom = 8.dp))
    PrimaryButton(Ph.Translate, if (busy) "Traduzindo…" else "Traduzir", enabled = !busy, onClick = { vm.translate() })
    if (doc.translation.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Chip("Tirar a linha traduzida", false, { vm.removeTranslation() }, icon = Ph.X)
        TranslationSync(vm, doc, host)
    }
}

/**
 * Lista das frases traduzidas com o trecho original em que cada uma aparece. Se a
 * tradução cair na frase errada, dá para movê-la para a anterior ou a próxima, ou
 * esticar/encolher o começo e o fim, bloco a bloco.
 */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
private fun TranslationSync(vm: SubtitlesViewModel, doc: SubtitleDoc, host: SubtitleHost) {
    var sel by remember { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf<Int?>(null) }
    val cues = remember(doc) { doc.cues() }
    val owned = remember(doc, cues) { doc.translationCues(cues) }
    Overline("Sincronizar a tradução", Modifier.padding(top = 18.dp))
    Hint("Tradução na frase errada? Mova para a anterior ou a próxima.")
    doc.translation.forEachIndexed { i, line ->
        val on = sel == i
        val ks = owned[i].orEmpty()
        val original = ks.joinToString(" ") { k -> cues[k].wordIdx.joinToString(" ") { doc.words[it].text.trim() } }
        Column(
            Modifier.fillMaxWidth().padding(top = 6.dp).card(RoundedCornerShape(10.dp), selected = on)
                .border(1.dp, if (on) Palette.Signal else Palette.Line, RoundedCornerShape(10.dp))
                .clickable {
                    sel = if (on) null else i
                    val start = ks.firstOrNull()?.let { cues[it].startMs } ?: line.startMs
                    host.seek(start + 10)
                }
                .padding(10.dp),
        ) {
            Text(line.text.ifBlank { "(vazia)" }, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text))
            Text(
                if (original.isBlank()) "Sem frase: mova para uma frase." else "↳ $original",
                style = Type.Small.copy(color = if (original.isBlank()) Palette.Danger else Palette.TextDim),
                maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
            if (on) {
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("◀ Frase anterior", false, { sel = vm.moveTranslation(i, 0, -1) })
                    Chip("Próxima frase ▶", false, { sel = vm.moveTranslation(i, 0, 1) })
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Começo ◀", false, { sel = vm.moveTranslation(i, 1, -1) })
                    Chip("Começo ▶", false, { sel = vm.moveTranslation(i, 1, 1) })
                    Chip("Fim ◀", false, { sel = vm.moveTranslation(i, 2, -1) })
                    Chip("Fim ▶", false, { sel = vm.moveTranslation(i, 2, 1) })
                }
                Spacer(Modifier.height(6.dp))
                Chip("Editar texto", false, { editing = i }, icon = Ph.PencilSimple)
            }
        }
    }
    editing?.let { i ->
        com.soundless.app.ui.components.TextInputDialog(
            "Tradução", doc.translation.getOrNull(i)?.text ?: "", "Salvar",
            onConfirm = { t -> vm.editTranslation(i, t); editing = null }, onDismiss = { editing = null },
        )
    }
}

// ---------------------------------------------------------------- emojis

@kotlin.OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
private fun EmojiTool(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int?, auto: Boolean, host: SubtitleHost) {
    if (selected == null) {
        Toggle("Emojis automáticos", auto, { on -> vm.setAutoEmoji(on) },
            hint = "Um por legenda, nas palavras de destaque.")
        val withEmoji = doc.words.withIndex().filter { it.value.emoji != null }
        Hint(if (withEmoji.isEmpty()) "Toque numa palavra no vídeo para colocar um emoji nela." else "${withEmoji.size} palavras com emoji. Toque numa para trocar:")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            withEmoji.take(60).forEach { (i, w) ->
                Chip("${w.emoji} ${w.text.trim()}", false, { vm.select(i); host.seek(w.startMs + 10); host.pause() })
            }
        }
        return
    }
    val w = doc.words[selected]
    val suggestion = remember(w.text) { com.soundless.app.core.Emojis.forWord(w.text) }
    Hint("Emoji acima de “${w.text.trim()}”.")
    if (suggestion != null && suggestion != w.emoji) {
        Chip("Sugerido: $suggestion", false, { vm.setEmoji(selected, suggestion) }, icon = Ph.MagicWand)
        Spacer(Modifier.height(6.dp))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.soundless.app.core.Emojis.picker.forEach { e ->
            val on = w.emoji == e
            Box(
                Modifier.size(44.dp).card(RoundedCornerShape(10.dp), selected = on)
                    .border(1.dp, if (on) Palette.Signal else Palette.Line, RoundedCornerShape(10.dp))
                    .clickable { vm.setEmoji(selected, if (on) null else e) },
                contentAlignment = Alignment.Center,
            ) { Text(e, style = Type.Title) }
        }
    }
    if (w.emoji != null) {
        Spacer(Modifier.height(8.dp))
        Chip("Tirar emoji", false, { vm.setEmoji(selected, null) }, icon = Ph.X)
    }
}

@UnstableApi
@Composable
private fun WordActions(vm: SubtitlesViewModel, i: Int, text: String) {
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Copiar estilo para todas “${text.trim().take(10)}”", false, { vm.applyStyleToSame(i) }, icon = Ph.Copy)
    }
    Row(Modifier.padding(top = 8.dp)) {
        Chip("Restaurar estilo da palavra", false, { vm.resetWordStyle(i) }, icon = Ph.ArrowCounterClockwise)
    }
}

@UnstableApi
@Composable
private fun TargetNote(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Signal.copy(alpha = 0.10f)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Ph.Info, null, tint = Palette.Signal, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = Type.Small.copy(color = Palette.Text), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun AppliesToAll(vm: SubtitlesViewModel) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Bg)
            .clickable { vm.select(null) }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Ph.Info, null, tint = Palette.TextDim, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(8.dp))
        Text("Estes ajustes valem para todas as legendas.", style = Type.Small.copy(color = Palette.TextDim), modifier = Modifier.weight(1f))
    }
}

/**
 * "Atrás da pessoa": o texto passa por trás de quem está no vídeo. Na primeira vez o app
 * recorta a pessoa em todo o vídeo (no aparelho) e guarda o resultado.
 */
@UnstableApi
@Composable
private fun BehindToggle(vm: SubtitlesViewModel, label: String, on: Boolean, hint: String = "O texto passa por trás de você.", working: String = "Recortando você", onToggle: (Boolean) -> Unit) {
    val st by vm.maskState.collectAsState()
    Toggle(label, on, onToggle, hint = hint)
    if (on) when (val s = st) {
        is com.soundless.app.media.MaskState.Running -> Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.LinearProgressIndicator(
                progress = { s.progress }, modifier = Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = Palette.Signal, trackColor = Palette.Line,
            )
            Spacer(Modifier.width(10.dp))
            Text("$working… ${(s.progress * 100).toInt()}%", style = Type.Small)
        }
        is com.soundless.app.media.MaskState.Failed -> Text(s.message, style = Type.Small.copy(color = Palette.Danger), modifier = Modifier.padding(bottom = 8.dp))
        com.soundless.app.media.MaskState.None -> Chip("Analisar o vídeo", false, { onToggle(true) }, icon = Ph.UserFocus)
        else -> Unit
    }
}

/** Meus estilos: salvar o visual atual e reaplicar com um toque (segure para renomear/excluir). */
@kotlin.OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@UnstableApi
@Composable
private fun MyStylesSection(vm: SubtitlesViewModel, doc: SubtitleDoc) {
    val mine by vm.myStyles.collectAsState()
    var naming by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<com.soundless.app.subtitles.MyStyle?>(null) }
    var renaming by remember { mutableStateOf<com.soundless.app.subtitles.MyStyle?>(null) }
    Overline("Meus estilos", Modifier.padding(bottom = 6.dp))
    val cards: List<com.soundless.app.subtitles.MyStyle?> = listOf<com.soundless.app.subtitles.MyStyle?>(null) + mine
    cards.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { m ->
                if (m == null) {
                    // cartão "salvar o atual"
                    Column(
                        Modifier.weight(1f).height(118.dp).clip(RoundedCornerShape(12.dp))
                            .border(1.dp, Palette.LineStrong, RoundedCornerShape(12.dp))
                            .clickable { naming = true },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(Ph.Plus, null, tint = Palette.Signal, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.height(6.dp))
                        Text("Salvar estilo atual", style = Type.Label)
                    }
                } else {
                    val on = doc.style == m.style
                    val sample = remember(m.style) { SubtitlePresets.sample(m.style) }
                    Column(
                        Modifier.weight(1f).height(118.dp).card(RoundedCornerShape(12.dp))
                            .border(if (on) 2.dp else 1.dp, if (on) Palette.Signal else Palette.Line, RoundedCornerShape(12.dp))
                            .combinedClickable(onClick = { vm.applyMyStyle(m) }, onLongClick = { menuFor = m }),
                    ) {
                        Box(Modifier.fillMaxWidth().height(80.dp).videoBackdrop(vm)) {
                            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                                drawIntoCanvas { c ->
                                    val scale = 0.5f
                                    val vw = size.width / scale
                                    val vh = size.height / scale * 2.6f
                                    val nc = c.nativeCanvas
                                    nc.save(); nc.scale(scale, scale); nc.translate(0f, (size.height / scale - vh) / 2f)
                                    vm.renderer.draw(nc, vw.toInt(), vh.toInt(), sample, sample.cues(), 1300)
                                    nc.restore()
                                }
                            }
                        }
                        Row(Modifier.padding(horizontal = 10.dp).weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Text(m.name, style = Type.Label.copy(color = if (on) Palette.Signal else Palette.Text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Icon(Ph.DotsThreeVertical, "Opções", tint = Palette.TextFaint, modifier = Modifier.size(16.dp).clickable { menuFor = m })
                        }
                    }
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(8.dp))
    if (naming) TextInputDialog("Nome do estilo", "Meu estilo ${mine.size + 1}", "Salvar", { vm.saveMyStyle(it); naming = false }, { naming = false })
    renaming?.let { m -> TextInputDialog("Renomear", m.name, "Salvar", { vm.renameMyStyle(m.id, it); renaming = null }, { renaming = null }) }
    menuFor?.let { m ->
        com.soundless.app.ui.components.AppDialog({ menuFor = null }) {
            Text(m.name, style = Type.Title)
            Spacer(Modifier.height(10.dp))
            MenuItem(Ph.Check, "Aplicar") { vm.applyMyStyle(m); menuFor = null }
            MenuItem(Ph.PencilSimple, "Renomear") { renaming = m; menuFor = null }
            MenuItem(Ph.Trash, "Excluir", danger = true) { vm.deleteMyStyle(m.id); menuFor = null }
        }
    }
}

/**
 * Frase de exemplo para a prévia fixa: com o estilo geral, e — se uma palavra estiver
 * selecionada — com os efeitos da legenda dela e o estilo próprio dela (na 3ª palavra).
 */
private fun previewSample(doc: SubtitleDoc, selected: Int?): SubtitleDoc {
    val base = SubtitlePresets.sample(doc.style)
    val cues = doc.cues()
    val ci = selected?.let { s -> cues.indexOfFirst { s in it.wordIdx } }?.takeIf { it >= 0 } ?: return base
    val c = cues[ci]
    val tin = doc.cueTransIn(c, ci)
    val tout = doc.cueTransOut(c, ci)
    val an = doc.cueWordAnim(c, ci)
    // o visual da palavra entra na prévia, mas não a posição solta nem o "atrás da pessoa"
    val ws = doc.words[selected].style.copy(dx = null, dy = null, behind = null)
    return base.copy(
        style = base.style.copy(varyIn = false, varyWords = false),
        words = base.words.mapIndexed { i, w -> w.copy(cueIn = tin, cueOut = tout, cueAnim = an, style = if (i == 2) ws else w.style) },
    )
}

/** Prévia em loop do efeito (entrada, palavras e saída), desenhada pelo renderizador da exportação. */
@UnstableApi
@Composable
private fun EffectPreview(vm: SubtitlesViewModel, sample: SubtitleDoc) {
    val loop = rememberInfiniteTransition(label = "fx")
    val t by loop.animateFloat(0f, 2600f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "t")
    Box(
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(12.dp))
            .videoBackdrop(vm),
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            drawIntoCanvas { c ->
                val scale = 0.55f
                val vw = size.width / scale
                val vh = size.height / scale * 2.2f
                val nc = c.nativeCanvas
                nc.save()
                nc.scale(scale, scale)
                nc.translate(0f, (size.height / scale - vh) / 2f)
                vm.renderer.draw(nc, vw.toInt(), vh.toInt(), sample, sample.cues(), t.toLong())
                nc.restore()
            }
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransitionChips(selected: SubTransition?, allowInherit: Boolean, onPick: (SubTransition?) -> Unit) {
    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (allowInherit) Chip("Igual ao geral", selected == null, { onPick(null) })
        SubTransition.entries.forEach { t -> Chip(t.label, selected == t, { onPick(t) }) }
    }
}

/**
 * Efeitos: como cada legenda entra e sai e como as palavras aparecem. Com uma palavra
 * selecionada, os ajustes valem só para a legenda dela (ou só para a palavra).
 */
@UnstableApi
@Composable
private fun EffectsTool(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int?) {
    val st = doc.style
    val cues = remember(doc) { doc.cues() }
    val ci = selected?.let { s -> cues.indexOfFirst { s in it.wordIdx } }?.takeIf { it >= 0 }
    if (selected != null && ci != null) {
        val c = cues[ci]
        val head = doc.words[c.wordIdx.first()]
        val ws = doc.words[selected].style
        Overline("Esta legenda")
        Text(
            "“" + c.wordIdx.joinToString(" ") { doc.words[it].text.trim() } + "”",
            style = Type.Small, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp),
        )
        Text("Entrada (agora: ${doc.cueTransIn(c, ci).label})", style = Type.Small, modifier = Modifier.padding(top = 6.dp))
        TransitionChips(head.cueIn, allowInherit = true) { vm.setCueIn(selected, it) }
        Text("Saída (agora: ${doc.cueTransOut(c, ci).label})", style = Type.Small, modifier = Modifier.padding(top = 10.dp))
        TransitionChips(head.cueOut, allowInherit = true) { vm.setCueOut(selected, it) }
        Text("Efeito das palavras desta legenda (agora: ${doc.cueWordAnim(c, ci).label})", style = Type.Small, modifier = Modifier.padding(top = 10.dp))
        AnimationChips(head.cueAnim, allowInherit = true) { vm.setCueAnim(selected, it) }
        Divider()
        Overline("Só esta palavra")
        AnimationChips(ws.anim, allowInherit = true) { a -> vm.wordStyle(selected) { it.copy(anim = a) } }
        Text((ws.anim ?: doc.cueWordAnim(c, ci)).detail, style = Type.Small, modifier = Modifier.padding(top = 6.dp))
        Divider()
        AppliesToAll(vm)
        return
    }
    
    Overline("Entrada de cada legenda")
    TransitionChips(st.transIn, allowInherit = false) { t -> if (t != null) vm.style { it.copy(transIn = t) } }
    Text(st.transIn.detail, style = Type.Small, modifier = Modifier.padding(top = 6.dp))
    Overline("Saída", Modifier.padding(top = 12.dp))
    TransitionChips(st.transOut, allowInherit = false) { t -> if (t != null) vm.style { it.copy(transOut = t) } }
    ParamFader("Duração da transição", st.transMs.toFloat(), 120f..800f, 280f, { "${it.toInt()} ms" }, { v -> vm.style { it.copy(transMs = v.toInt()) } }, step = 20f)
    Toggle("Variar a entrada de cada legenda", st.varyIn, { on -> vm.style { it.copy(varyIn = on) } })
    Toggle("Variar o efeito das palavras", st.varyWords, { on -> vm.style { it.copy(varyWords = on) } })
    val custom = doc.words.count { it.cueIn != null || it.cueAnim != null || it.cueOut != null }
    if (custom > 0) {
        Hint("$custom legendas têm efeito escolhido só para elas.")
        Chip("Usar o efeito geral em todas", false, { vm.clearCueEffects() }, icon = Ph.ArrowCounterClockwise)
    }
    Divider()
    Overline("Efeito das palavras")
    AnimationChips(st.animation, allowInherit = false) { a -> if (a != null) vm.style { it.copy(animation = a) } }
    Text(st.animation.detail, style = Type.Small, modifier = Modifier.padding(top = 6.dp, bottom = 6.dp))
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnimationChips(selected: SubAnimation?, allowInherit: Boolean, onPick: (SubAnimation?) -> Unit) {
    if (allowInherit) {
        Row(Modifier.padding(top = 6.dp)) { Chip("Igual ao geral", selected == null, { onPick(null) }) }
    }
    SubAnimation.entries.groupBy { it.group }.forEach { (group, list) ->
        Text(group, style = Type.Small, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            list.forEach { an -> Chip(an.label, selected == an, { onPick(an) }) }
        }
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = Type.Small, modifier = Modifier.padding(bottom = 6.dp))

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().padding(vertical = 14.dp).height(1.dp).background(Palette.Line))

@Composable
private fun WorkingCard(ph: SubPhase.Working, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().card(RoundedCornerShape(14.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(14.dp)).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Overline(ph.label, Modifier.weight(1f), color = Palette.Signal)
            Text("${(ph.progress * 100).toInt()}%", style = Type.Value)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Line)) {
            Box(Modifier.fillMaxWidth(ph.progress.coerceIn(0.01f, 1f)).fillMaxHeight().background(Palette.Signal))
        }
        Text("Tudo roda no aparelho. Vídeos longos levam alguns minutos.", style = Type.Small, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(10.dp))
        SecondaryButton(Ph.X, "Cancelar", onClick = onCancel)
    }
}

@Composable
private fun ErrorCard(msg: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().card(RoundedCornerShape(14.dp)).border(1.dp, Palette.Danger.copy(alpha = 0.4f), RoundedCornerShape(14.dp)).padding(16.dp)) {
        Text(msg, style = Type.Body.copy(color = Palette.Text))
        Spacer(Modifier.height(10.dp))
        SecondaryButton(Ph.ArrowsClockwise, "Tentar de novo", onClick = onRetry)
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
private fun GenerateCard(vm: SubtitlesViewModel, model: WhisperModel, language: String, onGenerate: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().card(RoundedCornerShape(18.dp)).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Ph.Subtitles, null, tint = Palette.Signal, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("Legendas automáticas", style = Type.Title)
        }
        Text(
            "Transcreve a fala com o tempo de cada palavra, no próprio celular. Depois é só tocar nas palavras para editar.",
            style = Type.Small, modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(Modifier.height(14.dp))
        // um só modelo (o Recomendado): só mostra se já está no aparelho
        val ready = vm.models.isReady(WhisperModel.Parakeet)
        Row(Modifier.fillMaxWidth().card(RoundedCornerShape(14.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Modelo de legendas", style = Type.Label)
                Text(if (ready) "Baixado · pronto" else "Baixa uma vez (670 MB) e depois funciona sem internet", style = Type.Small)
            }
            if (ready) Icon(Ph.Check, null, tint = Palette.Ok, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.height(12.dp))
        Overline("Idioma da fala")
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Languages.forEach { (code, name) -> Chip(name, language == code, { vm.setLanguage(code) }) }
        }
        Spacer(Modifier.height(12.dp))
        val auto by vm.ui.collectAsState()
        SourcePicker(auto.audioSource, music = auto.audioOnly, onPick = vm::setAudioSource)
        Spacer(Modifier.height(12.dp))
        Overline("Língua da legenda")
        Segmented(
            com.soundless.app.subtitles.Translation.entries.toList(), auto.translation, { it.label }, vm::setTranslation,
            Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Text(auto.translation.detail + if (auto.translation != com.soundless.app.subtitles.Translation.None) " (a tradução embutida vai só para o inglês)." else ".",
            style = Type.Small, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(4.dp))
        Toggle("Gerar já no modo dinâmico", auto.autoDynamic, vm::setAutoDynamic,
            hint = "Ênfases com outra fonte e posição.")
        Toggle("Emojis automáticos", auto.autoEmoji, { on -> vm.setAutoEmoji(on) })
        Spacer(Modifier.height(8.dp))
        PrimaryButton(Ph.Subtitles, if (vm.models.isReady(model)) "Gerar legendas" else "Baixar modelo e gerar", enabled = auto.audioSource != null, onClick = onGenerate)
        if (auto.audioSource == null) Text("Escolha acima qual áudio usar.", style = Type.Small, modifier = Modifier.padding(top = 6.dp))
        Text("O modelo é baixado uma vez (precisa de internet só nessa hora).", style = Type.Small, modifier = Modifier.padding(top = 8.dp))
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val accel = remember { com.soundless.app.subtitles.Whisper.acceleration(ctx) }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Ph.Cpu, null, tint = Palette.TextFaint, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text("Aceleração: $accel", style = Type.Small)
        }
    }
}


// ---------------------------------------------------------------- vídeo com letra

@kotlin.OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
private fun LyricTool(vm: SubtitlesViewModel, v: com.soundless.app.core.LyricVideo) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.setLyric(v.copy(enabled = true, imageUri = uri.toString()))
        }
    }
    Hint("Escolha o fundo e exporte como Vídeo MP4.")
    Toggle("Vídeo com letra", v.enabled, { on -> vm.setLyric(v.copy(enabled = on)) }, hint = "A prévia mostra o fundo com a letra por cima.")
    if (!v.enabled) return
    Overline("Formato", Modifier.padding(top = 10.dp))
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.soundless.app.core.LyricAspect.entries.forEach { a -> Chip(a.label, v.aspect == a, { vm.setLyric(v.copy(aspect = a)) }) }
    }
    Overline("Fundo", Modifier.padding(top = 14.dp))
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        com.soundless.app.core.LyricPresets.all.forEach { p ->
            val on = v.imageUri == null && v.presetId == p.id
            Box(
                Modifier.size(width = 52.dp, height = 52.dp).clip(RoundedCornerShape(10.dp))
                    .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.Color(p.top), androidx.compose.ui.graphics.Color(p.bottom))))
                    .border(if (on) 2.dp else 1.dp, if (on) Palette.Signal else Palette.Line, RoundedCornerShape(10.dp))
                    .clickable { vm.setLyric(v.copy(presetId = p.id, imageUri = null)) },
            )
        }
        Box(
            Modifier.size(52.dp).card(RoundedCornerShape(10.dp))
                .border(if (v.imageUri != null) 2.dp else 1.dp, if (v.imageUri != null) Palette.Signal else Palette.Line, RoundedCornerShape(10.dp))
                .clickable { pick.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            contentAlignment = Alignment.Center,
        ) { Icon(Ph.Plus, "Sua imagem", tint = Palette.Text, modifier = Modifier.size(20.dp)) }
    }
    Text(if (v.imageUri != null) "Sua imagem" else com.soundless.app.core.LyricPresets.byId(v.presetId).label, style = Type.Small, modifier = Modifier.padding(top = 6.dp))
    if (v.imageUri != null) {
        com.soundless.app.ui.components.ParamFader(
            "Escurecer", v.dim, 0f..0.8f, 0.35f, { "${(it * 100).toInt()}%" }, { d -> vm.setLyric(v.copy(dim = d)) },
            hint = "Deixa a letra mais legível sobre fotos claras.", step = 0.05f,
        )
        Toggle("Desfocar a imagem", v.blur, { on -> vm.setLyric(v.copy(blur = on)) })
        Chip("Tirar a imagem", false, { vm.setLyric(v.copy(imageUri = null)) }, icon = Ph.X)
    }
    
}

/**
 * Qual áudio vira legenda. Nenhum vem marcado: o usuário decide antes de gerar.
 * Vale só para a transcrição; o vídeo exportado não muda.
 */
@Composable
internal fun SourcePicker(selected: SubSource?, music: Boolean, onPick: (SubSource) -> Unit) {
    Overline("Qual áudio usar para escrever as legendas?")
    // duas escolhas: o som como foi gravado ou o som limpo (a separação de voz fica na aba Áudio)
    val opts = listOf(SubSource.Original, SubSource.Treated)
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        opts.forEach { o ->
            val on = selected == o
            Row(
                Modifier.fillMaxWidth().card(RoundedCornerShape(14.dp), selected = on)
                    .clickable { onPick(o) }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(18.dp).clip(CircleShape)
                        .border(2.dp, if (on) Palette.Signal else Palette.TextFaint, CircleShape)
                        .padding(4.dp).clip(CircleShape).background(if (on) Palette.Signal else androidx.compose.ui.graphics.Color.Transparent),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(o.label, style = Type.Label)
                    Text(o.detail, style = Type.Small)
                }
            }
        }
    }
    Text("Isto não muda o som do vídeo exportado.", style = Type.Small, modifier = Modifier.padding(top = 6.dp))
}

/**
 * Fundo das prévias: um quadro do próprio vídeo (recortado para preencher, levemente escurecido),
 * para ver o estilo como vai ficar de verdade. Sem vídeo, cinza neutro.
 */
@Composable
private fun Modifier.videoBackdrop(vm: SubtitlesViewModel): Modifier {
    val frame by vm.previewFrame.collectAsState()
    val img = frame
    return this.background(androidx.compose.ui.graphics.Color(0xFF2A2D33)).drawBehind {
        if (img == null || size.width <= 0f || size.height <= 0f) return@drawBehind
        val sc = kotlin.math.max(size.width / img.width, size.height / img.height)
        val sw = (size.width / sc).toInt().coerceIn(1, img.width)
        val sh = (size.height / sc).toInt().coerceIn(1, img.height)
        drawImage(
            img,
            srcOffset = androidx.compose.ui.unit.IntOffset((img.width - sw) / 2, (img.height - sh) / 2),
            srcSize = androidx.compose.ui.unit.IntSize(sw, sh),
            dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()),
        )
        drawRect(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.2f))
    }
}


private fun secs(ms: Long) = String.format(java.util.Locale.US, "%.1f s", ms / 1000f).replace('.', ',')

/**
 * Efeitos sonoros como num editor profissional: uma biblioteca por família (gravados, não
 * sintetizados) e os seus sons importados. Cada som tem um ponto forte (o pico do impacto, o
 * meio do whoosh, a chegada da subida) que cai exatamente na palavra escolhida.
 */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
private fun SoundsTool(vm: SubtitlesViewModel, doc: SubtitleDoc, selected: Int?, positionMs: Long, host: SubtitleHost) {
    val sel = vm.soundSel.intValue.takeIf { it in doc.sounds.indices }
    val library by vm.library.collectAsState()
    val importing by vm.importing.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var group by rememberSaveable { mutableStateOf("Passagem") }
    var lastId by rememberSaveable { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<com.soundless.app.core.LibSound?>(null) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = runCatching {
                ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()?.substringBeforeLast('.')?.take(28)?.ifBlank { null } ?: "Som"
            group = com.soundless.app.core.SoundLib.MINE
            vm.importSounds(uri, name)
        }
    }

    // ---- som selecionado na faixa ----
    if (sel != null) {
        val s = doc.sounds[sel]
        val col = soundColor(s)
        Column(
            Modifier.fillMaxWidth().card(RoundedCornerShape(12.dp)).border(1.dp, col.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.label, style = Type.Title)
                    Text("de ${secs(s.atMs)} até ${secs(s.endMs)}", style = Type.Small)
                }
                IconBtn(Ph.Play, "Ouvir", { vm.previewSound(s) }, size = 38.dp)
                IconBtn(Ph.Trash, "Apagar este som", { vm.removeSound(sel) }, size = 38.dp)
                IconBtn(Ph.X, "Fechar", { vm.soundSel.intValue = -1 }, size = 38.dp)
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Lugar", style = Type.Small, modifier = Modifier.weight(1f))
                Chip("-0,05 s", false, { vm.changeSound(sel) { it.copy(atMs = (it.atMs - 50).coerceAtLeast(0)) }; host.seek((s.atMs - 50).coerceAtLeast(0)) })
                Chip("No cursor", false, {
                    val sync = com.soundless.app.core.SoundLib.find(s.src)?.syncMs ?: 0
                    vm.changeSound(sel) { it.copy(atMs = (positionMs - sync).coerceAtLeast(0)) }
                })
                Chip("+0,05 s", false, { vm.changeSound(sel) { it.copy(atMs = it.atMs + 50) }; host.seek(s.atMs + 50) })
            }
            ParamFader("Volume", s.db, -30f..0f, -12f, { "${it.toInt()} dB" }, { v -> vm.changeSound(sel) { it.copy(db = v) } }, step = 1f)
            Text("Na faixa de sons, arraste o bloco para mudar o lugar e a ponta direita para cortar o final. Para trocar, toque em Trocar num som da lista.", style = Type.Small, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(10.dp))
    } else {
        val target = selected?.let { doc.words.getOrNull(it)?.text?.trim() }
        Hint(
            if (target != null) "Toque em + para colocar o som na palavra “$target”. O ponto forte do som cai em cima dela."
            else "Toque em + para colocar o som no ponto do vídeo (${secs(positionMs)}), ou toque numa palavra antes.",
        )
    }

    // ---- famílias ----
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        com.soundless.app.core.SoundLib.GROUPS.forEach { g -> Chip(g, group == g, { group = g }) }
    }

    val items = library.filter { it.group == group }
    if (group == com.soundless.app.core.SoundLib.MINE) {
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp).card(RoundedCornerShape(12.dp)).border(1.dp, Palette.Signal.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                .clickable(enabled = !importing) { pick.launch(arrayOf("audio/*", "video/*")) }.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ph.Plus, null, tint = Palette.Signal, modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(if (importing) "Importando..." else "Importar sons", style = Type.Label)
                Text("Áudio ou vídeo. Um pacote com vários efeitos é separado sozinho, um som para cada.", style = Type.Small)
            }
        }
        if (items.isEmpty() && !importing) Text("Nenhum som seu ainda.", style = Type.Small, modifier = Modifier.padding(top = 8.dp))
    }
    Column(Modifier.padding(top = 6.dp)) {
        items.forEach { l ->
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(10.dp)).background(if (l.id == lastId) Palette.Raised else androidx.compose.ui.graphics.Color.Transparent),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBtn(Ph.Play, "Ouvir ${l.name}", { vm.previewLib(l.id) }, size = 38.dp)
                Box(Modifier.size(8.dp).clip(CircleShape).background(groupColor(l.group)))
                Column(Modifier.weight(1f).padding(start = 10.dp).let { m -> if (l.group == com.soundless.app.core.SoundLib.MINE) m.clickable { renaming = l } else m }) {
                    Text(l.name, style = Type.Label)
                    Text(secs(l.ms.toLong()), style = Type.Small)
                }
                if (l.group == com.soundless.app.core.SoundLib.MINE) IconBtn(Ph.Trash, "Apagar ${l.name} da biblioteca", { vm.deleteLib(l.id) }, size = 36.dp)
                if (sel != null) {
                    Chip("Trocar", false, { lastId = l.id; vm.swapLib(sel, l) })
                } else {
                    IconBtn(Ph.Plus, "Colocar ${l.name}", { lastId = l.id; vm.addLib(l, positionMs) }, size = 38.dp)
                }
            }
        }
    }

    renaming?.let { l ->
        TextInputDialog("Nome do som", l.name, "Salvar", { vm.renameLib(l.id, it); renaming = null }, { renaming = null })
    }

    if (doc.sounds.isNotEmpty()) {
        Divider()
        Overline("Sons colocados (${doc.sounds.size})")
        doc.sounds.withIndex().sortedBy { it.value.atMs }.forEach { (i, s) ->
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (i == sel) Palette.Raised else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { vm.soundSel.intValue = i; host.seek(s.atMs) }.padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(soundColor(s)))
                Text(secs(s.atMs), style = Type.Small, modifier = Modifier.padding(start = 8.dp).width(52.dp))
                Text(s.label, style = Type.Label, modifier = Modifier.weight(1f))
                Text("${s.db.toInt()} dB", style = Type.Small)
            }
        }
        SecondaryButton(Ph.Trash, "Apagar todos", Modifier.fillMaxWidth().padding(top = 8.dp)) { vm.clearSounds() }
    }

    com.soundless.app.core.SoundLib.find(lastId)?.let { l ->
        Divider()
        Overline("Atalho")
        Text("Coloca “${l.name}” em cada palavra de destaque. Depois cada um pode ser movido, trocado ou apagado.", style = Type.Small, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp))
        SecondaryButton(Ph.Star, "Colocar em cada destaque") { vm.libOnAccents(l) }
    }

    // projetos antigos: o som automático continua tocando até ser desligado
    if (doc.style.sfx != com.soundless.app.core.SubSfx.None) {
        Divider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Som automático antigo ligado (${doc.style.sfx.label})", style = Type.Small, modifier = Modifier.weight(1f))
            Chip("Desligar", false, { vm.style { it.copy(sfx = com.soundless.app.core.SubSfx.None) } })
        }
    }
}
