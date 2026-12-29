package com.amatchstudio.code.ai

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.amatchstudio.code.i18n.RawText

/** Ficheiros do projeto citados numa resposta: quem os sabe encontrar e quem os abre. */
internal class FileLinks(val exists: (String) -> Boolean, val open: (String) -> Unit)

internal val LocalFileLinks = staticCompositionLocalOf { FileLinks({ false }, {}) }

/** Texto de uma resposta: formatação, ligações, ficheiros do projeto que se abrem ao toque e fórmulas na linha. */
@Composable
internal fun RichText(
    source: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = MaterialTheme.colorScheme.onSurface,
    textAlign: TextAlign? = null,
) {
    val files = LocalFileLinks.current
    val link = MaterialTheme.colorScheme.primary
    val chip = MaterialTheme.colorScheme.surfaceContainerHighest
    val formulas = remember(source) { ArrayList<String>() }
    val text = remember(source, files, link, chip) { formulas.clear(); InlineMarkdown(link, chip, files, formulas).read(source) }
    if (formulas.isEmpty()) return RawText(text, modifier, style = style, color = color, textAlign = textAlign)
    val density = LocalDensity.current
    val painter = rememberMathPainter(color)
    val size = with(density) { (if (style.fontSize.isSp) style.fontSize else 15.sp).toPx() }
    val inline = remember(text, painter, size) {
        formulas.mapIndexed { index, tex ->
            val box = painter.box(tex, size, display = false)
            // Uma fórmula baixa assenta na linha do texto; uma alta fica centrada nela.
            val low = box.down < size * 0.4f
            index.toString() to InlineTextContent(
                Placeholder(with(density) { (box.width + size * 0.08f).toSp() }, with(density) { (if (low) box.up else box.up + box.down).toSp() }, if (low) PlaceholderVerticalAlign.AboveBaseline else PlaceholderVerticalAlign.TextCenter),
            ) { MathCanvas(box, tex) }
        }.toMap()
    }
    RawText(text, modifier, style = style, color = color, textAlign = textAlign, inlineContent = inline)
}

/** Formatação dentro de uma linha. Não desenha nada, para poder ser testada. */
internal class InlineMarkdown(private val link: Color, private val chip: Color, private val files: FileLinks, private val formulas: MutableList<String>) {
    fun read(source: String): AnnotatedString = AnnotatedString.Builder().apply { append(source, 0) }.toAnnotatedString()

    private fun AnnotatedString.Builder.append(source: String, depth: Int) {
        var cursor = 0
        fun plain(text: String) = append(ESCAPED.replace(text) { it.groupValues[1] })
        for (match in TOKEN.findAll(source)) {
            plain(source.substring(cursor, match.range.first))
            cursor = match.range.last + 1
            val raw = match.value
            when {
                raw.startsWith("\\(") -> formula(raw.substring(2, raw.length - 2))
                raw.startsWith("$") -> formula(raw.trim('$'))
                raw.startsWith("`") -> {
                    val code = raw.trim('`').trim()
                    val opens = PATH.matches(code) && files.exists(code)
                    if (opens) pushLink(LinkAnnotation.Clickable(code, TextLinkStyles(SpanStyle(color = link))) { files.open(code) })
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.9.em, background = chip)); append(code); pop()
                    if (opens) pop()
                }
                raw.startsWith("[") || raw.startsWith("http") -> {
                    val target = if (raw.startsWith("[")) raw.substringAfterLast("](").dropLast(1).substringBefore(' ') else raw
                    val label = if (raw.startsWith("[")) raw.drop(1).substringBeforeLast("](") else raw
                    val styles = TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline))
                    when {
                        target.startsWith("https://") || target.startsWith("http://") -> { pushLink(LinkAnnotation.Url(target, styles)); label(label, raw, depth); pop() }
                        files.exists(target) -> { pushLink(LinkAnnotation.Clickable(target, styles) { files.open(target) }); label(label, raw, depth); pop() }
                        else -> label(label, raw, depth)
                    }
                }
                else -> {
                    val marks = if (raw.startsWith("***")) 3 else if (raw.startsWith("**") || raw.startsWith("__") || raw.startsWith("~~")) 2 else 1
                    pushStyle(
                        when {
                            raw.startsWith("~~") -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                            marks == 3 -> SpanStyle(fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Italic)
                            marks == 2 -> SpanStyle(fontWeight = FontWeight.SemiBold)
                            else -> SpanStyle(fontStyle = FontStyle.Italic)
                        },
                    )
                    // O interior volta a ser lido: **`ficheiro.kt`** é negrito e código ao mesmo tempo.
                    val inner = raw.substring(marks, raw.length - marks)
                    if (depth < 6) append(inner, depth + 1) else append(inner)
                    pop()
                }
            }
        }
        plain(source.substring(cursor))
    }

    /** Um endereço solto é a sua própria etiqueta: voltar a lê-lo não teria fim. */
    private fun AnnotatedString.Builder.label(text: String, raw: String, depth: Int) {
        if (text == raw || depth >= 6 || "://" in text) append(text) else append(text, depth + 1)
    }

    private fun AnnotatedString.Builder.formula(tex: String) {
        appendInlineContent(formulas.size.toString(), tex.ifEmpty { " " })
        formulas += tex
    }

    companion object {
        /** Um valor em dinheiro ($5) ou uma variável ($HOME) não abre uma fórmula. */
        private val TOKEN = Regex(
            "``[^\\n]+?``|`[^`\\n]+`|\\\\\\(.+?\\\\\\)|\\$(?![\\s$])[^$\\n]*?[^\\s$\\\\]\\$(?![\\w$])|" +
                "\\[(?:[^\\[\\]\\n]++|\\[[^\\]\\n]*])+]\\([^)\\n]+\\)|https?://[^\\s<>)\\]\"'`*]*[^\\s<>)\\]\"'`*.,;:!?]|" +
                "\\*\\*\\*(?=\\S).+?(?<=\\S)\\*\\*\\*|\\*\\*(?=\\S).+?(?<=\\S)\\*\\*|(?<!\\w)__(?=\\S).+?(?<=\\S)__(?!\\w)|~~(?=\\S).+?(?<=\\S)~~|" +
                "(?<![\\\\*\\w])\\*(?=[^\\s*])[^*\\n]*?(?<=\\S)\\*(?![\\w*])|(?<![\\w\\\\])_(?=\\S)[^_\\n]+(?<=\\S)_(?!\\w)",
        )
        private val ESCAPED = Regex("\\\\([\\\\`*_{}\\[\\]()#+\\-.!|>~$])")
        private val PATH = Regex("[\\w@.+-]+(?:/[\\w@.+-]+)*\\.[A-Za-z][\\w]{0,9}(?::\\d+(?:[-:]\\d+)?)?|CMakeLists\\.txt(?::\\d+)?")
    }
}
