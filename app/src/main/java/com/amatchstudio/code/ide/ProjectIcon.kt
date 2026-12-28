package com.amatchstudio.code.ide

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.PathParser
import com.amatchstudio.code.projectmodel.DefaultLauncherIcon
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Desenha o ícone de um projeto a partir do código dele, como o launcher faria: lê `android:icon`
 * no manifesto, procura o recurso em `res/` e desenha imagem, adaptativo ou vetor.
 */
internal class ProjectIcon private constructor(private val project: File) {
    private val resources = DefaultLauncherIcon.RES_DIRECTORIES.map { File(project, it) }.filter(File::isDirectory)

    companion object {
        private const val ANDROID = "http://schemas.android.com/apk/res/android"
        private const val MAX_DEPTH = 8
        private val DENSITIES = listOf("anydpi", "xxxhdpi", "xxhdpi", "xhdpi", "hdpi", "nodpi", "mdpi")
        private val MANIFESTS = listOf("app/src/main/AndroidManifest.xml", "src/main/AndroidManifest.xml", "AndroidManifest.xml")

        fun load(project: File, size: Int): Bitmap? = runCatching {
            val icon = ProjectIcon(project)
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val drawn = icon.draw(icon.manifestIcon(), Canvas(bitmap), size.toFloat(), 0) ||
                icon.draw("@mipmap/${DefaultLauncherIcon.NAME}", Canvas(bitmap), size.toFloat(), 0)
            bitmap.takeIf { drawn }
        }.getOrNull()

        private fun Element.android(name: String): String = getAttributeNS(ANDROID, name)
        private fun Element.number(name: String, fallback: Float = 0f): Float =
            android(name).trimEnd('d', 'p', 'i', 'x', 's').toFloatOrNull() ?: fallback
        private val Element.elements: List<Element>
            get() = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
    }

    private fun parse(file: File): Element = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).documentElement

    private fun manifestIcon(): String {
        val manifest = MANIFESTS.map { File(project, it) }.firstOrNull(File::isFile)
        val application = manifest?.let { runCatching { parse(it) }.getOrNull() }?.elements?.firstOrNull { it.tagName == "application" }
        return application?.android("icon")?.ifBlank { null } ?: "@mipmap/${DefaultLauncherIcon.NAME}"
    }

    private fun find(type: String, name: String): File? = resources.flatMap { root ->
        root.listFiles { file -> file.isDirectory && file.name.substringBefore('-') == type }.orEmpty().flatMap { folder ->
            folder.listFiles { file -> file.isFile && file.name.substringBefore('.') == name }.orEmpty().toList()
        }
    }.minByOrNull { file ->
        DENSITIES.indexOfFirst { file.parentFile!!.name.contains("-$it") }.let { if (it < 0) DENSITIES.size else it }
    }

    /** Desenha a referência no quadrado [0, size]. Falso se ela não existir ou não for suportada. */
    private fun draw(reference: String, canvas: Canvas, size: Float, depth: Int): Boolean {
        if (depth > MAX_DEPTH) return false
        if (reference.startsWith("#") || reference.startsWith("@color/") || reference.startsWith("@android:color/")) {
            val color = color(reference, depth) ?: return false
            canvas.drawRect(0f, 0f, size, size, Paint().apply { this.color = color })
            return true
        }
        val (type, name) = reference.removePrefix("@").substringAfter(':').split('/').takeIf { it.size == 2 } ?: return false
        val file = find(type, name) ?: return false
        if (file.extension != "xml") {
            val image = decode(file, size.toInt()) ?: return false
            canvas.drawBitmap(image, null, RectF(0f, 0f, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
            image.recycle()
            return true
        }
        return drawXml(parse(file), canvas, size, depth)
    }

    private fun decode(file: File, size: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val sample = Integer.highestOneBit((minOf(bounds.outWidth, bounds.outHeight) / size).coerceAtLeast(1))
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun drawXml(root: Element, canvas: Canvas, size: Float, depth: Int): Boolean = when (root.tagName) {
        "adaptive-icon" -> {
            // As camadas têm 108 dp e o launcher mostra os 72 do centro, recortados.
            val layer = size * 108f / 72f
            val saved = canvas.save()
            val mask = Path().apply { addRoundRect(RectF(0f, 0f, size, size), size * 0.28f, size * 0.28f, Path.Direction.CW) }
            canvas.clipPath(mask)
            canvas.translate((size - layer) / 2, (size - layer) / 2)
            val drawn = listOf("background", "foreground").mapNotNull { name -> root.elements.firstOrNull { it.tagName == name } }
                .map { drawLayer(it, canvas, layer, depth + 1) }.any { it }
            canvas.restoreToCount(saved)
            drawn
        }
        "vector" -> {
            val width = root.number("viewportWidth", 24f)
            val height = root.number("viewportHeight", 24f)
            val saved = canvas.save()
            canvas.scale(size / width, size / height)
            drawVector(root, canvas, root.number("alpha", 1f), depth)
            canvas.restoreToCount(saved)
            true
        }
        "layer-list" -> root.elements.filter { it.tagName == "item" }.map { drawLayer(it, canvas, size, depth + 1) }.any { it }
        "bitmap", "inset" -> drawLayer(root, canvas, size, depth + 1)
        "shape" -> {
            val solid = root.elements.firstOrNull { it.tagName == "solid" }?.let { color(it.android("color"), depth) }
            val gradient = root.elements.firstOrNull { it.tagName == "gradient" }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            if (gradient != null) {
                val start = color(gradient.android("startColor"), depth) ?: Color.TRANSPARENT
                val end = color(gradient.android("endColor"), depth) ?: Color.TRANSPARENT
                val angle = Math.toRadians(gradient.number("angle").toDouble())
                val dx = (Math.cos(angle) * size / 2).toFloat()
                val dy = (-Math.sin(angle) * size / 2).toFloat()
                paint.shader = LinearGradient(size / 2 - dx, size / 2 - dy, size / 2 + dx, size / 2 + dy, start, end, Shader.TileMode.CLAMP)
            } else paint.color = solid ?: Color.TRANSPARENT
            if (root.android("shape") == "oval") canvas.drawOval(RectF(0f, 0f, size, size), paint)
            else canvas.drawRect(0f, 0f, size, size, paint)
            true
        }
        else -> false
    }

    /** Uma camada aponta para um recurso ou traz o desenho dentro dela. */
    private fun drawLayer(layer: Element, canvas: Canvas, size: Float, depth: Int): Boolean {
        val saved = canvas.save()
        val inset = layer.android("inset")
        if (inset.isNotBlank()) {
            val fraction = if (inset.endsWith("%")) (inset.dropLast(1).toFloatOrNull() ?: 0f) / 100f else layer.number("inset") / 108f
            canvas.translate(size * fraction, size * fraction)
            canvas.scale(1 - 2 * fraction, 1 - 2 * fraction)
        }
        val reference = layer.android("drawable").ifBlank { layer.android("src") }
        val drawn = if (reference.isNotBlank()) draw(reference, canvas, size, depth)
        else layer.elements.firstOrNull()?.let { drawXml(it, canvas, size, depth + 1) } == true
        canvas.restoreToCount(saved)
        return drawn
    }

    private fun drawVector(parent: Element, canvas: Canvas, alpha: Float, depth: Int) {
        val saved = canvas.save()
        for (element in parent.elements) when (element.tagName) {
            "clip-path" -> PathParser.createPathFromPathData(element.android("pathData"))?.let(canvas::clipPath)
            "group" -> {
                val inner = canvas.save()
                val pivotX = element.number("pivotX")
                val pivotY = element.number("pivotY")
                canvas.concat(Matrix().apply {
                    postTranslate(-pivotX, -pivotY)
                    postScale(element.number("scaleX", 1f), element.number("scaleY", 1f))
                    postRotate(element.number("rotation"))
                    postTranslate(element.number("translateX") + pivotX, element.number("translateY") + pivotY)
                })
                drawVector(element, canvas, alpha, depth)
                canvas.restoreToCount(inner)
            }
            "path" -> {
                val path = PathParser.createPathFromPathData(element.android("pathData")) ?: continue
                if (element.android("fillType") == "evenOdd") path.fillType = Path.FillType.EVEN_ODD
                paint(element, "fillColor", alpha * element.number("fillAlpha", 1f), depth)?.let { canvas.drawPath(path, it) }
                val width = element.number("strokeWidth")
                if (width > 0) paint(element, "strokeColor", alpha * element.number("strokeAlpha", 1f), depth)?.let {
                    it.style = Paint.Style.STROKE
                    it.strokeWidth = width
                    if (element.android("strokeLineCap") == "round") it.strokeCap = Paint.Cap.ROUND
                    if (element.android("strokeLineJoin") == "round") it.strokeJoin = Paint.Join.ROUND
                    canvas.drawPath(path, it)
                }
            }
        }
        canvas.restoreToCount(saved)
    }

    private fun paint(path: Element, attribute: String, alpha: Float, depth: Int): Paint? {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val gradient = path.elements.firstOrNull { it.localName == "attr" && it.getAttribute("name") == "android:$attribute" }
            ?.elements?.firstOrNull { it.tagName == "gradient" }
        if (gradient != null) {
            val items = gradient.elements.filter { it.tagName == "item" }
            val colors = items.map { color(it.android("color"), depth) ?: Color.TRANSPARENT }
                .ifEmpty { listOf("startColor", "centerColor", "endColor").mapNotNull { color(gradient.android(it), depth) } }
            if (colors.size < 2) return null
            val stops = items.map { it.number("offset") }.toFloatArray().takeIf { it.size == colors.size }
            paint.shader = if (gradient.android("type") == "radial") {
                RadialGradient(gradient.number("centerX"), gradient.number("centerY"), gradient.number("gradientRadius", 1f).coerceAtLeast(0.01f), colors.toIntArray(), stops, Shader.TileMode.CLAMP)
            } else {
                LinearGradient(gradient.number("startX"), gradient.number("startY"), gradient.number("endX"), gradient.number("endY"), colors.toIntArray(), stops, Shader.TileMode.CLAMP)
            }
            paint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
            return paint
        }
        val color = color(path.android(attribute), depth) ?: return null
        paint.color = color
        paint.alpha = (Color.alpha(color) * alpha).toInt().coerceIn(0, 255)
        return paint
    }

    private fun color(value: String, depth: Int): Int? {
        val text = value.trim()
        if (depth > MAX_DEPTH || text.isEmpty()) return null
        if (text.startsWith("#")) {
            val digits = text.drop(1).let { if (it.length <= 4) it.map { c -> "$c$c" }.joinToString("") else it }
            return runCatching { Color.parseColor("#$digits") }.getOrNull()
        }
        when (text) {
            "@android:color/white" -> return Color.WHITE
            "@android:color/black" -> return Color.BLACK
            "@android:color/transparent" -> return Color.TRANSPARENT
        }
        if (!text.startsWith("@color/")) return null
        val name = text.removePrefix("@color/")
        for (root in resources) for (file in File(root, "values").listFiles { f -> f.extension == "xml" }.orEmpty()) {
            val entry = runCatching { parse(file) }.getOrNull()?.elements
                ?.firstOrNull { (it.tagName == "color" || it.getAttribute("type") == "color") && it.getAttribute("name") == name } ?: continue
            return color(entry.textContent, depth + 1)
        }
        return null
    }
}
