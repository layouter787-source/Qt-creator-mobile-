package com.amatchstudio.code.ide

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// The controls every dialog and form of the IDE is made of. One place decides their size.

/**
 * A window over the whole screen. It opens in the direction of the interface: left to itself, a dialog
 * is first drawn in the direction of the phone and only turns around at its next layout.
 */
@Composable
internal fun FullScreenDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val direction = LocalLayoutDirection.current
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        CompositionLocalProvider(LocalLayoutDirection provides direction, content = content)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DialogWindow(onDismiss: () -> Unit, content: @Composable BoxScope.(available: Dp) -> Unit) {
    FullScreenDialog(onDismiss) {
        val focus = LocalFocusManager.current
        val typing by rememberUpdatedState(WindowInsets.isImeVisible)
        BoxWithConstraints(
            // The window covers the screen, so a touch beside the card has to dismiss it here.
            // While someone types it only closes the keyboard: a stray touch must not lose the text.
            Modifier.fillMaxSize()
                .pointerInput(onDismiss) { detectTapGestures { if (typing) focus.clearFocus() else onDismiss() } }
                .systemBarsPadding().imePadding(),
        ) { content(maxHeight) }
    }
}

/** File dialogs (new, rename, move, delete): near the top, so the keyboard never covers them. */
@Composable
fun IdeFormDialog(title: String, onDismiss: () -> Unit, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    DialogWindow(onDismiss) { available ->
        val top = (available * 0.14f).coerceAtMost(IdeUiMetrics.Dialog.formTop)
        val shape = RoundedCornerShape(IdeUiMetrics.Radius.large)
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = top).padding(horizontal = 12.dp)
                .widthIn(max = IdeUiMetrics.Dialog.formMaxWidth).fillMaxWidth()
                .heightIn(max = (available - top - 12.dp).coerceAtLeast(120.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .clip(shape)
                .verticalScroll(rememberScrollState())
                .padding(IdeUiMetrics.Dialog.padding),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

/** Questions, confirmations and everything else: centred. Takes the slots of Material's AlertDialog. */
@Composable
fun IdeAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    DialogWindow(onDismissRequest) {
        val shape = RoundedCornerShape(IdeUiMetrics.Radius.card)
        Column(
            modifier.align(Alignment.Center).padding(horizontal = 24.dp, vertical = 12.dp)
                .widthIn(max = IdeUiMetrics.Dialog.alertMaxWidth).fillMaxWidth()
                .pointerInput(Unit) { detectTapGestures { } }
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .padding(IdeUiMetrics.Dialog.padding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            title?.let {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                    ProvideTextStyle(MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), it)
                }
            }
            text?.let {
                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium, it)
                    }
                }
            }
            DialogButtons(Modifier.padding(top = 8.dp)) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
    }
}

/** Buttons at the end of the row; they wrap to a second line instead of being cut. */
@Composable
fun DialogButtons(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
fun DialogConfirmButton(onClick: () -> Unit, enabled: Boolean = true, destructive: Boolean = false, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    DialogButton(if (destructive) colors.error else colors.primary, if (destructive) colors.onError else colors.onPrimary, enabled, onClick, content)
}

@Composable
fun DialogDismissButton(onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    DialogButton(Color.Transparent, colors.onSurface, enabled, onClick, content)
}

@Composable
private fun DialogButton(fill: Color, ink: Color, enabled: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).background(fill)
            .border(1.dp, if (fill == Color.Transparent) MaterialTheme.colorScheme.outline else fill, RoundedCornerShape(IdeUiMetrics.Radius.control))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            ProvideTextStyle(MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), content)
        }
    }
}

@Composable
fun FieldLabel(text: String) {
    Text(text, Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Text field with its label above it, in a frame 40 dp high (more when it has several lines). */
@Composable
fun IdeTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textStyle: TextStyle = TextStyle.Default,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
) {
    val source = remember { MutableInteractionSource() }
    val style = fieldTextStyle(textStyle)
    // A key or password: the keyboard must not suggest it, correct it or learn it.
    val secret = visualTransformation is PasswordVisualTransformation
    val keyboard = if (secret) keyboardOptions.copy(keyboardType = KeyboardType.Password, autoCorrectEnabled = false) else keyboardOptions
    FieldFrame(value.isEmpty(), modifier, enabled, style, label, placeholder, leadingIcon, trailingIcon, singleLine, source) { field, decoration ->
        BasicTextField(
            value, onValueChange, field, enabled, textStyle = style, keyboardOptions = keyboard, keyboardActions = keyboardActions,
            singleLine = singleLine, maxLines = maxLines, minLines = minLines, visualTransformation = visualTransformation,
            interactionSource = source, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), decorationBox = decoration,
        )
    }
}

/** The same field for callers that control the selection. */
@Composable
fun IdeTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val style = fieldTextStyle(TextStyle.Default)
    FieldFrame(value.text.isEmpty(), modifier, true, style, label, placeholder, null, null, singleLine, source) { field, decoration ->
        BasicTextField(
            value, onValueChange, field, textStyle = style, keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
            singleLine = singleLine, interactionSource = source, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), decorationBox = decoration,
        )
    }
}

@Composable
private fun fieldTextStyle(custom: TextStyle) =
    MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface).merge(custom)

@Composable
private fun FieldFrame(
    empty: Boolean,
    modifier: Modifier,
    enabled: Boolean,
    style: TextStyle,
    label: (@Composable () -> Unit)?,
    placeholder: (@Composable () -> Unit)?,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    singleLine: Boolean,
    source: MutableInteractionSource,
    field: @Composable (Modifier, @Composable (@Composable () -> Unit) -> Unit) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(IdeUiMetrics.Radius.control)
    // The label sits inside the field's own node, so touching it focuses the field and
    // accessibility services read both together.
    field(modifier.alpha(if (enabled) 1f else 0.5f)) { inner ->
        Column {
            label?.let {
                Box(Modifier.padding(bottom = 4.dp)) {
                    CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) { ProvideTextStyle(MaterialTheme.typography.labelSmall, it) }
                }
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = IdeUiMetrics.Layout.fieldHeight)
                    .background(colors.surfaceContainerLowest, shape)
                    .border(if (focused) 1.5.dp else 1.dp, if (focused) colors.primary else colors.outlineVariant, shape)
                    .padding(horizontal = 12.dp, vertical = if (singleLine) 0.dp else 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) { leadingIcon?.invoke() }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (empty && placeholder != null) {
                        CompositionLocalProvider(LocalContentColor provides colors.outline) { ProvideTextStyle(style.copy(color = colors.outline), placeholder) }
                    }
                    inner()
                }
                CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) { trailingIcon?.invoke() }
            }
        }
    }
}

/** Escolha entre opções: contorno em repouso, destaque quando selecionada. */
@Composable
fun IdeChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(IdeUiMetrics.Radius.control)
    Box(
        modifier.clip(shape)
            .background(if (selected) colors.primaryContainer else Color.Transparent)
            .border(1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge, label)
        }
    }
}

@Composable
fun IdeSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val position by animateDpAsState(if (checked) 20.dp else 0.dp, label = "switch")
    val shape = RoundedCornerShape(IdeUiMetrics.Radius.control)
    Box(
        modifier.size(46.dp, 26.dp).clip(shape)
            .background(if (checked) colors.primary else colors.surfaceContainerHighest)
            .border(1.dp, if (checked) colors.primary else colors.outline, shape)
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.offset { IntOffset(position.roundToPx(), 0) }.size(18.dp).background(if (checked) colors.onPrimary else colors.outline, RoundedCornerShape(5.dp)))
    }
}
