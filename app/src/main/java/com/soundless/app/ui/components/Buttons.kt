package com.soundless.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.soundless.app.ui.theme.Palette
import com.soundless.app.ui.theme.card
import com.soundless.app.ui.theme.Type

@Composable
fun PrimaryButton(icon: ImageVector?, text: String, modifier: Modifier = Modifier.fillMaxWidth(), enabled: Boolean = true, onClick: () -> Unit) =
    ButtonBase(icon, text, modifier, if (enabled) Color.Unspecified else Palette.Raised, if (enabled) Palette.OnSignal else Palette.TextFaint, null, enabled, onClick)

@Composable
fun SecondaryButton(icon: ImageVector?, text: String, modifier: Modifier = Modifier.fillMaxWidth(), enabled: Boolean = true, onClick: () -> Unit) =
    ButtonBase(icon, text, modifier, Palette.Raised, if (enabled) Palette.Text else Palette.TextFaint, null, enabled, onClick, glass = true)

@Composable
private fun ButtonBase(
    icon: ImageVector?, text: String, modifier: Modifier, bg: Color, fg: Color, border: Color?, enabled: Boolean, onClick: () -> Unit, glass: Boolean = false,
) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .height(50.dp)
            .clip(shape)
            // principal: degradê amarelo-claro para lilás; secundário: pílula grafite
            .then(if (bg == Color.Unspecified) Modifier.background(Palette.Hero) else Modifier.background(bg))
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Type.Label.copy(color = fg, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
    }
}

/** Botão de ícone circular com contorno opcional. */
@Composable
fun IconBtn(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    outlined: Boolean = false,
    size: Dp = 44.dp,
    tint: Color? = null,
) {
    val color = tint ?: when {
        !enabled -> Palette.TextFaint.copy(alpha = 0.5f)
        active -> Palette.Signal
        else -> Palette.Text
    }
    Box(
        modifier
            .size(size)
            .then(
                if (outlined || active) Modifier.card(CircleShape, selected = active)
                else Modifier.clip(CircleShape),
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = color, modifier = Modifier.size(size * 0.42f)) }
}

/** Chip selecionável. */
@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Palette.Signal else Palette.Raised)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (selected) Palette.OnSignal else Palette.TextDim, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = Type.Label.copy(color = if (selected) Palette.OnSignal else Palette.Text))
    }
}

/** Caixa de diálogo no estilo do app. */
@Composable
fun AppDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Palette.PanelSolid)
                .border(1.dp, Palette.LineStrong, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) { content() }
    }
}

@Composable
fun TextInputDialog(
    title: String,
    initial: String,
    confirm: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    hint: String? = null,
) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AppDialog(onDismiss) {
        Text(title, style = Type.Title)
        if (hint != null) Text(hint, style = Type.Small, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(14.dp))
        BasicTextField(
            value = text,
            onValueChange = { text = it.take(60) },
            singleLine = true,
            textStyle = Type.Body.copy(color = Palette.Text),
            cursorBrush = SolidColor(Palette.Signal),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) onConfirm(text.trim()) }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Bg)
                .border(1.dp, Palette.LineStrong, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 12.dp),
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(null, "Cancelar", Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton(null, confirm, Modifier.weight(1f), enabled = text.isNotBlank()) { onConfirm(text.trim()) }
        }
    }
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, danger: Boolean = false, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AppDialog(onDismiss) {
        Text(title, style = Type.Title)
        Spacer(Modifier.height(8.dp))
        Text(body, style = Type.Body)
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(null, "Cancelar", Modifier.weight(1f), onClick = onDismiss)
            if (danger) {
                Row(
                    Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(12.dp)).background(Palette.Danger).clickable(onClick = onConfirm),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) { Text(confirm, style = Type.Label.copy(color = Palette.Bg)) }
            } else {
                PrimaryButton(null, confirm, Modifier.weight(1f), onClick = onConfirm)
            }
        }
    }
}

/** Rótulo de seção em caixa-alta. */
@Composable
fun Overline(text: String, modifier: Modifier = Modifier, color: Color = Palette.TextFaint) {
    // título de seção: claro e maior que o texto de apoio, para cada bloco ficar bem definido
    Text(text.replaceFirstChar { it.uppercase() }, style = Type.Overline.copy(color = if (color == Palette.TextFaint) Palette.Text else color), modifier = modifier.padding(top = 4.dp, bottom = 2.dp))
}
