package com.amatchstudio.code.i18n

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.Text as MaterialText

/**
 * Se [text] se lê da direita para a esquerda. Uma frase árabe pode ter nomes em latim pelo meio, mas uma
 * palavra árabe solta não vira uma frase portuguesa ao contrário.
 */
internal fun readsRightToLeft(text: CharSequence): Boolean {
    var rtl = 0
    var ltr = 0
    text.forEach {
        when (Character.getDirectionality(it)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> rtl++
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> ltr++
        }
    }
    return rtl > 0 && rtl * 3 >= ltr
}

/**
 * A direção da interface pode ser diferente da do texto (português da direita para a esquerda, uma resposta em árabe numa
 * interface em inglês). As frases leem-se como a sua língua manda e só o alinhamento segue a interface. O código fica como é.
 */
@Composable
private fun TextStyle.readingDirection(text: CharSequence, fontFamily: FontFamily?): TextStyle {
    if (fontFamily == FontFamily.Monospace) return copy(textDirection = TextDirection.Ltr)
    val interfaceIsRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val textIsRtl = remember(text) { readsRightToLeft(text) }
    if (interfaceIsRtl == textIsRtl) return this
    val free = textAlign == TextAlign.Unspecified || textAlign == TextAlign.Start
    return copy(
        textDirection = if (textIsRtl) TextDirection.Rtl else TextDirection.Ltr,
        textAlign = if (!free) textAlign else if (interfaceIsRtl) TextAlign.Right else TextAlign.Left,
    )
}

/** Um texto da app, no idioma da interface. Para nomes, código e registos usa [RawText]. */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    style: TextStyle = LocalTextStyle.current,
) = RawText(
    tr(text), modifier, color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing, textDecoration, textAlign, lineHeight,
    overflow, softWrap, maxLines, minLines, style,
)

/** Texto que não é da app (nomes de projetos e ficheiros, código, mensagens): nunca se traduz. */
@Composable
fun RawText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    style: TextStyle = LocalTextStyle.current,
) = MaterialText(
    text = text, modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight, fontFamily = fontFamily,
    letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign, lineHeight = lineHeight, overflow = overflow,
    softWrap = softWrap, maxLines = maxLines, minLines = minLines, style = style.readingDirection(text, fontFamily),
)

@Composable
fun Text(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    style: TextStyle = LocalTextStyle.current,
) = MaterialText(
    text = text, modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight, fontFamily = fontFamily, textAlign = textAlign, lineHeight = lineHeight,
    overflow = overflow, softWrap = softWrap, maxLines = maxLines, style = style.readingDirection(text, fontFamily),
)

@Composable
fun Icon(imageVector: ImageVector, contentDescription: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    MaterialIcon(imageVector, contentDescription?.let(::tr), modifier, tint)

/** Para barras de teclas de código e de terminal, que têm a mesma ordem em todas as línguas. */
@Composable
fun LeftToRight(content: @Composable () -> Unit) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

@Composable
fun RawText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    style: TextStyle = LocalTextStyle.current,
    inlineContent: Map<String, androidx.compose.foundation.text.InlineTextContent> = emptyMap(),
) = MaterialText(
    text = text, modifier = modifier, color = color, fontSize = fontSize, fontWeight = fontWeight, fontFamily = fontFamily, textAlign = textAlign,
    overflow = overflow, softWrap = softWrap, maxLines = maxLines, style = style.readingDirection(text.text, fontFamily), inlineContent = inlineContent,
)
