package com.amatchstudio.code.preview

import android.graphics.BitmapFactory
import android.util.Xml
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.amatchstudio.code.i18n.RawText
import com.amatchstudio.code.i18n.Text
import com.amatchstudio.code.ide.DialogConfirmButton
import com.amatchstudio.code.ide.DialogDismissButton
import com.amatchstudio.code.ide.IdeAlertDialog
import java.io.File
import java.io.StringReader
import org.xmlpull.v1.XmlPullParser

data class FoundColor(val name: String, val argb: Int, val line: Int)

private val CODE_COLOR = Regex("""(?:\b(\w+)\s*(?::\s*\w+\s*)?=\s*)?Color\s*\(\s*0[xX]([0-9a-fA-F]{8})[uUL]*\s*\)""")
private val RESOURCE_COLOR = Regex("""<color\s+name="([^"]+)"\s*>\s*#([0-9a-fA-F]{3,8})\s*<""")
private val ANY_COLOR = Regex("""["'>]\s*#([0-9a-fA-F]{8}|[0-9a-fA-F]{6}|[0-9a-fA-F]{4}|[0-9a-fA-F]{3})\s*["'<]""")

/** As cores escritas num ficheiro de código ou de recursos, com o nome quando o têm. */
internal fun colorsIn(text: String): List<FoundColor> = text.lineSequence().flatMapIndexed { index, line ->
    val named = CODE_COLOR.findAll(line).map { FoundColor(it.groupValues[1], it.groupValues[2].toLong(16).toInt(), index + 1) } +
        RESOURCE_COLOR.findAll(line).mapNotNull { match -> hexColor(match.groupValues[2])?.let { FoundColor(match.groupValues[1], it, index + 1) } }
    named.toList().ifEmpty { ANY_COLOR.findAll(line).mapNotNull { match -> hexColor(match.groupValues[1])?.let { FoundColor("", it, index + 1) } }.toList() }
}.take(300).toList()

internal fun hexColor(hex: String): Int? {
    val full = when (hex.length) {
        3 -> "FF" + hex.map { "$it$it" }.joinToString("")
        4 -> hex.map { "$it$it" }.joinToString("")
        6 -> "FF$hex"
        8 -> hex
        else -> return null
    }
    return full.toLongOrNull(16)?.toInt()
}

private const val ANDROID = "http://schemas.android.com/apk/res/android"

/** Desenha um ícone vetorial do Android a partir do texto, sem compilar. null se não for um ou estiver incompleto. */
internal fun vectorIn(text: String, project: File): ImageVector? {
    if ("<vector" !in text) return null
    return runCatching {
        val parser = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true); setInput(StringReader(text)) }
        fun value(name: String): String? = parser.getAttributeValue(ANDROID, name)
        fun number(name: String, default: Float) = value(name)?.trim()?.trimEnd('d', 'p', 'i', 's', 'x')?.toFloatOrNull() ?: default
        fun color(name: String): SolidColor? = value(name)?.let { resolveColor(it, project) }?.let { SolidColor(Color(it)) }
        var builder: ImageVector.Builder? = null
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.END_TAG && parser.name == "group") builder?.clearGroup()
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "vector" -> builder = ImageVector.Builder("previa", number("width", 24f).dp, number("height", 24f).dp, number("viewportWidth", 24f), number("viewportHeight", 24f))
                "group" -> builder?.addGroup(
                    rotate = number("rotation", 0f), pivotX = number("pivotX", 0f), pivotY = number("pivotY", 0f),
                    scaleX = number("scaleX", 1f), scaleY = number("scaleY", 1f), translationX = number("translateX", 0f), translationY = number("translateY", 0f),
                )
                "path" -> builder?.addPath(
                    pathData = PathParser().parsePathString(value("pathData") ?: continue).toNodes(),
                    pathFillType = if (value("fillType") == "evenOdd") PathFillType.EvenOdd else PathFillType.NonZero,
                    fill = color("fillColor"), fillAlpha = number("fillAlpha", 1f),
                    stroke = color("strokeColor"), strokeAlpha = number("strokeAlpha", 1f), strokeLineWidth = number("strokeWidth", 0f),
                )
            }
        }
        builder?.build()
    }.getOrNull()
}

private fun resolveColor(value: String, project: File): Int? = when {
    value.startsWith("#") -> hexColor(value.drop(1))
    value.startsWith("@color/") -> {
        val name = value.removePrefix("@color/")
        project.walkTopDown().onEnter { it.name != "build" && !it.name.startsWith(".") }
            .filter { it.extension == "xml" && it.parentFile?.name == "values" }
            .firstNotNullOfOrNull { file -> RESOURCE_COLOR.findAll(file.readText()).firstOrNull { it.groupValues[1] == name }?.let { hexColor(it.groupValues[2]) } }
            ?: 0xFF808080.toInt()
    }
    value == "@android:color/white" -> 0xFFFFFFFF.toInt()
    value == "@android:color/black" -> 0xFF000000.toInt()
    // Uma cor do tema só se conhece com a app a correr.
    value.startsWith("?") -> 0xFF808080.toInt()
    else -> null
}

/** Mostra as cores e o ícone do ficheiro aberto; tocar numa cor leva à linha dela. */
@Composable
fun ResourcePreviewDialog(name: String, icon: ImageVector?, colors: List<FoundColor>, onLine: (Int) -> Unit, onOpenApp: () -> Unit, onDismiss: () -> Unit) {
    PreviewDialog(name, onDismiss, confirm = { DialogConfirmButton(onClick = { onDismiss(); onOpenApp() }) { Text("Abrir a app") } }) {
        icon?.let {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                // Os tamanhos em que um ícone costuma aparecer, para ver se ainda se percebe em pequeno.
                listOf(120, 48, 24).forEach { size -> Checkered(Modifier.size((size + 16).dp)) { Image(it, null, Modifier.size(size.dp)) } }
            }
        }
        colors.forEach { color ->
            Row(
                Modifier.fillMaxWidth().clickable { onDismiss(); onLine(color.line) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Checkered(Modifier.size(36.dp)) { Box(Modifier.fillMaxSize().background(Color(color.argb))) }
                Column(Modifier.weight(1f)) {
                    if (color.name.isNotEmpty()) RawText(color.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    RawText("#%08X".format(color.argb), style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                }
                RawText(color.line.toString(), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
fun ImagePreviewDialog(file: File, onDismiss: () -> Unit) {
    val bitmap = remember(file) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
        runCatching { BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) }.getOrNull()?.let { it to (bounds.outWidth to bounds.outHeight) }
    }
    PreviewDialog(file.name, onDismiss, confirm = null) {
        if (bitmap == null) Text("Não foi possível mostrar esta imagem.")
        else {
            Checkered(Modifier.fillMaxWidth()) { Image(bitmap.first.asImageBitmap(), file.name, Modifier.fillMaxWidth().heightIn(max = 360.dp)) }
            RawText("${bitmap.second.first} × ${bitmap.second.second} px  ·  ${(file.length() + 1023) / 1024} KB", style = MaterialTheme.typography.labelMedium)
        }
    }
}

internal val PREVIEW_IMAGES = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

@Composable
private fun PreviewDialog(name: String, onDismiss: () -> Unit, confirm: (@Composable () -> Unit)?, content: @Composable ColumnScope.() -> Unit) = IdeAlertDialog(
    onDismissRequest = onDismiss,
    title = { RawText(name) },
    text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) },
    confirmButton = confirm ?: { DialogConfirmButton(onClick = onDismiss) { Text("Fechar") } },
    dismissButton = if (confirm == null) null else ({ DialogDismissButton(onClick = onDismiss) { Text("Fechar") } }),
)

/** O xadrez que mostra o que é transparente. */
@Composable
private fun Checkered(modifier: Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier.clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape).background(Color(0xFFE6E8EC), shape).drawBehind {
            val step = 8.dp.toPx()
            var y = 0
            while (y * step < size.height) {
                var x = y % 2
                while (x * step < size.width) {
                    val at = Offset(x * step, y * step)
                    drawRect(Color(0xFFC9CED6), at, Size(minOf(step, size.width - at.x), minOf(step, size.height - at.y)))
                    x += 2
                }
                y++
            }
        },
        contentAlignment = Alignment.Center,
    ) { content() }
}
