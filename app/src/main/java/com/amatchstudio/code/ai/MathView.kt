package com.amatchstudio.code.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amatchstudio.code.i18n.LeftToRight
import com.amatchstudio.code.iui.MathNode
import com.amatchstudio.code.iui.MathTex

/** Uma parte medida de uma fórmula: quanto ocupa acima e abaixo da linha, e como se pinta a partir dela. */
internal class MathBox(val width: Float, val up: Float, val down: Float, val draw: DrawScope.(x: Float, line: Float) -> Unit)

@Composable
internal fun rememberMathPainter(color: Color): MathPainter {
    val measurer = rememberTextMeasurer(64)
    val density = LocalDensity.current
    return remember(measurer, density, color) { MathPainter(measurer, density, color) }
}

/** Uma fórmula em destaque, numa linha só dela. As que não cabem deslizam. */
@Composable
internal fun MathFormula(tex: String, modifier: Modifier = Modifier) {
    val painter = rememberMathPainter(MaterialTheme.colorScheme.onSurface)
    val size = with(LocalDensity.current) { 18.sp.toPx() }
    val box = remember(painter, tex, size) { painter.box(tex, size, display = true) }
    LeftToRight {
        Box(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) { MathCanvas(box, tex) }
    }
}

@Composable
internal fun MathCanvas(box: MathBox, tex: String) = with(LocalDensity.current) {
    Canvas(Modifier.size(box.width.toDp(), (box.up + box.down).toDp()).semantics { contentDescription = tex }) { box.draw(this, 0f, box.up) }
}

internal class MathPainter(private val measurer: TextMeasurer, private val density: Density, private val color: Color) {
    fun box(tex: String, size: Float, display: Boolean): MathBox = build(MathTex.parse(tex), size, display, size)

    private fun text(value: String, size: Float, look: MathNode.Look): MathBox {
        val layout = measurer.measure(
            value, softWrap = false, maxLines = 1,
            style = TextStyle(
                color = color, fontFamily = FontFamily.Serif, fontSize = with(density) { size.toSp() },
                fontStyle = if (look == MathNode.Look.ITALIC) FontStyle.Italic else FontStyle.Normal, fontWeight = if (look == MathNode.Look.BOLD) FontWeight.Bold else FontWeight.Normal,
            ),
        )
        // A letra traz folga por cima e por baixo que separaria as frações.
        val low = value.any { it in "gjpqyβγζηµμξρφϕχψς(),;[]{}|∫" }
        val high = value.any { it.isUpperCase() || it.isDigit() || it in "bdfhklt()[]{}|∑∏∫βδζθλξ" }
        return MathBox(layout.size.width.toFloat(), minOf(layout.firstBaseline, size * if (high) 0.76f else 0.56f), if (low) size * 0.24f else size * 0.04f) { x, line -> drawText(layout, topLeft = Offset(x, line - layout.firstBaseline)) }
    }

    private fun gap(width: Float) = MathBox(width, 0f, 0f) { _, _ -> }

    private fun join(parts: List<MathBox>): MathBox = MathBox(parts.sumOf { it.width.toDouble() }.toFloat().coerceAtLeast(0f), parts.maxOfOrNull { it.up } ?: 0f, parts.maxOfOrNull { it.down } ?: 0f) { x, line ->
        var at = x
        parts.forEach { part -> part.draw(this, at, line); at += part.width }
    }

    private fun build(node: MathNode, size: Float, display: Boolean, base: Float): MathBox {
        val stroke = (size * 0.055f).coerceAtLeast(1f)
        val axis = size * 0.27f
        fun smaller(factor: Float) = (size * factor).coerceAtLeast(base * 0.5f)
        return when (node) {
            is MathNode.Row -> {
                val parts = ArrayList<MathBox>()
                node.items.forEachIndexed { index, item ->
                    val before = node.items.getOrNull(index - 1)
                    val spaced = item is MathNode.Symbol && item.spaced && index > 0 && index < node.items.lastIndex && !(before is MathNode.Symbol && (before.spaced || before.text in "([{,")) && size > base * 0.8f
                    if (spaced) parts += gap(size * 0.24f)
                    parts += build(item, size, display, base)
                    if (spaced) parts += gap(size * 0.24f)
                    // sen x, log n: o nome da função não se cola à letra seguinte.
                    val named = item is MathNode.Row && (item.items.singleOrNull() as? MathNode.Symbol)?.let { it.look == MathNode.Look.ROMAN && it.text.length > 1 } == true || item is MathNode.Scripts && (item.stacked || item.base is MathNode.Row)
                    if (named && node.items.getOrNull(index + 1).let { it != null && it !is MathNode.Fence && !(it is MathNode.Symbol && it.text == "(") }) parts += gap(size * 0.16f)
                }
                join(parts)
            }
            is MathNode.Symbol -> if (node.look == MathNode.Look.BIG) {
                val large = size * if (display) 1.55f else 1.2f
                val glyph = text(node.text, large, MathNode.Look.BIG)
                val half = large * 0.52f
                MathBox(glyph.width, axis + half, half - axis) { x, line -> glyph.draw(this, x, line + large * 0.30f - axis) }
            } else text(node.text, size, node.look)
            is MathNode.Space -> gap(size * node.em.toFloat())
            is MathNode.Fraction -> {
                val inner = if (display && size >= base * 0.9f) size * 0.94f else smaller(0.72f)
                val top = build(node.top, inner, false, base)
                val bottom = build(node.bottom, inner, false, base)
                val width = maxOf(top.width, bottom.width) + size * 0.24f
                val space = size * 0.17f
                MathBox(width, axis + space + top.up + top.down, bottom.up + bottom.down + space - axis) { x, line ->
                    if (node.line) drawLine(color, Offset(x + size * 0.04f, line - axis), Offset(x + width - size * 0.04f, line - axis), stroke)
                    top.draw(this, x + (width - top.width) / 2, line - axis - space - top.down)
                    bottom.draw(this, x + (width - bottom.width) / 2, line - axis + space + bottom.up)
                }
            }
            is MathNode.Root -> {
                val body = build(node.body, size, false, base)
                val index = node.index?.let { build(it, smaller(0.55f), false, base) }
                val lead = maxOf(size * 0.55f, (index?.width ?: 0f) + size * 0.3f)
                val up = maxOf(body.up, size * 0.7f) + size * 0.16f
                val down = body.down + size * 0.06f
                MathBox(lead + body.width + size * 0.12f, up + stroke, down) { x, line ->
                    val hook = x + lead - size * 0.5f
                    val path = Path().apply {
                        moveTo(hook, line - (up - down) * 0.36f)
                        lineTo(hook + size * 0.12f, line - (up - down) * 0.42f)
                        lineTo(hook + size * 0.27f, line + down)
                        lineTo(hook + size * 0.46f, line - up)
                        lineTo(x + lead + body.width + size * 0.1f, line - up)
                    }
                    drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    index?.draw(this, x, line - (up - down) * 0.36f - size * 0.12f - index.down)
                    body.draw(this, x + lead, line)
                }
            }
            is MathNode.Scripts -> {
                val body = build(node.base, size, display, base)
                val above = node.above?.let { build(it, smaller(0.7f), false, base) }
                val below = node.below?.let { build(it, smaller(0.7f), false, base) }
                if (node.stacked && display) {
                    val width = maxOf(body.width, above?.width ?: 0f, below?.width ?: 0f)
                    val space = size * 0.12f
                    MathBox(width, body.up + (above?.let { it.up + it.down + space } ?: 0f), body.down + (below?.let { it.up + it.down + space } ?: 0f)) { x, line ->
                        body.draw(this, x + (width - body.width) / 2, line)
                        above?.draw(this, x + (width - above.width) / 2, line - body.up - space - above.down)
                        below?.draw(this, x + (width - below.width) / 2, line + body.down + space + below.up)
                    }
                } else {
                    val raise = above?.let { maxOf(size * 0.36f, body.up - it.up * 0.55f) } ?: 0f
                    var drop = below?.let { maxOf(size * 0.18f, body.down + it.up * 0.3f) } ?: 0f
                    if (above != null && below != null) drop = maxOf(drop, below.up + above.down - raise + size * 0.1f)
                    val space = size * 0.05f
                    MathBox(body.width + space + maxOf(above?.width ?: 0f, below?.width ?: 0f), maxOf(body.up, (above?.up ?: 0f) + raise), maxOf(body.down, (below?.down ?: 0f) + drop)) { x, line ->
                        body.draw(this, x, line)
                        above?.draw(this, x + body.width + space, line - raise)
                        below?.draw(this, x + body.width + space, line + drop)
                    }
                }
            }
            is MathNode.Grid -> {
                val cells = node.rows.map { row -> row.map { build(it, size * 0.96f, false, base) } }
                val columns = cells.maxOfOrNull { it.size } ?: 0
                val widths = List(columns) { c -> cells.maxOf { it.getOrNull(c)?.width ?: 0f } }
                val across = size * if (node.alternating) 0.3f else 0.8f
                val between = size * 0.42f
                val ups = cells.map { row -> maxOf(size * 0.6f, row.maxOfOrNull { it.up } ?: 0f) }
                val downs = cells.map { row -> maxOf(size * 0.15f, row.maxOfOrNull { it.down } ?: 0f) }
                val height = ups.sum() + downs.sum() + between * (cells.size - 1).coerceAtLeast(0)
                MathBox(widths.sum() + across * (columns - 1).coerceAtLeast(0), height / 2 + axis, height / 2 - axis) { x, line ->
                    var y = line - height / 2 - axis
                    cells.forEachIndexed { r, row ->
                        var left = x
                        row.forEachIndexed { c, cell ->
                            val shift = if (!node.alternating) (widths[c] - cell.width) / 2 else if (c % 2 == 0 && columns > 1 && node.rows.any { it.size > 1 && it[1].startsOperator() }) widths[c] - cell.width else 0f
                            cell.draw(this, left + shift, y + ups[r])
                            left += widths[c] + across
                        }
                        y += ups[r] + downs[r] + between
                    }
                }
            }
            is MathNode.Fence -> {
                val body = build(node.body, size, display, base)
                val half = maxOf(body.up - axis, body.down + axis, size * 0.48f) + size * 0.06f
                val left = fence(node.left, half, size, axis, stroke, false)
                val right = fence(node.right, half, size, axis, stroke, true)
                join(listOfNotNull(left, body, right))
            }
            is MathNode.Accent -> {
                val body = build(node.body, size, display, base)
                if (node.mark == "_") return MathBox(body.width, body.up, body.down + size * 0.14f) { x, line ->
                    body.draw(this, x, line)
                    drawLine(color, Offset(x, line + body.down + size * 0.09f), Offset(x + body.width, line + body.down + size * 0.09f), stroke)
                }
                MathBox(body.width, body.up + size * 0.26f, body.down) { x, line ->
                    body.draw(this, x, line)
                    val y = line - body.up - size * 0.12f
                    val middle = x + body.width / 2 + size * 0.05f
                    val reach = (body.width / 2).coerceIn(size * 0.16f, size * 0.6f)
                    fun line(points: List<Offset>) = points.zipWithNext { a, b -> drawLine(color, a, b, stroke, StrokeCap.Round) }
                    when (node.mark) {
                        "^" -> line(listOf(Offset(middle - reach * 0.8f, y + size * 0.05f), Offset(middle, y - size * 0.07f), Offset(middle + reach * 0.8f, y + size * 0.05f)))
                        "→" -> { line(listOf(Offset(x, y), Offset(x + body.width, y))); line(listOf(Offset(x + body.width - size * 0.1f, y - size * 0.07f), Offset(x + body.width, y), Offset(x + body.width - size * 0.1f, y + size * 0.07f))) }
                        "˙" -> drawCircle(color, stroke, Offset(middle, y))
                        "¨" -> { drawCircle(color, stroke, Offset(middle - size * 0.12f, y)); drawCircle(color, stroke, Offset(middle + size * 0.12f, y)) }
                        "~" -> drawPath(Path().apply { moveTo(middle - reach * 0.8f, y + size * 0.03f); cubicTo(middle - reach * 0.3f, y - size * 0.12f, middle + reach * 0.3f, y + size * 0.12f, middle + reach * 0.8f, y - size * 0.03f) }, color, style = Stroke(stroke, cap = StrokeCap.Round))
                        else -> line(listOf(Offset(x + size * 0.03f, y), Offset(x + body.width, y)))
                    }
                }
            }
        }
    }

    private fun MathNode.startsOperator(): Boolean = ((this as? MathNode.Row)?.items?.firstOrNull() ?: this).let { it is MathNode.Symbol && it.spaced }

    /** Parênteses e chavetas desenham-se à altura do que têm dentro. */
    private fun fence(mark: String, half: Float, size: Float, axis: Float, stroke: Float, right: Boolean): MathBox? {
        if (mark.isEmpty()) return null
        if (mark !in setOf("(", ")", "[", "]", "{", "}", "|", "‖", "⌊", "⌋", "⌈", "⌉", "⟨", "⟩")) return text(mark, size, MathNode.Look.ROMAN)
        val width = size * if (mark == "|") 0.26f else 0.38f
        return MathBox(width, half + axis, half - axis) { x, line ->
            val top = line - axis - half; val bottom = line - axis + half; val middle = line - axis
            val far = if (right) x + width * 0.75f else x + width * 0.25f
            val near = if (right) x + width * 0.2f else x + width * 0.8f
            val path = Path()
            when (mark) {
                "(", ")" -> { path.moveTo(near, top); path.quadraticTo(far - (near - far) * 0.5f, middle, near, bottom) }
                "{", "}" -> {
                    val center = (near + far) / 2
                    path.moveTo(near, top); path.quadraticTo(center, top, center, top + size * 0.25f); path.lineTo(center, middle - size * 0.2f)
                    path.quadraticTo(center, middle, far, middle); path.quadraticTo(center, middle, center, middle + size * 0.2f)
                    path.lineTo(center, bottom - size * 0.25f); path.quadraticTo(center, bottom, near, bottom)
                }
                "⟨", "⟩" -> { path.moveTo(near, top); path.lineTo(far, middle); path.lineTo(near, bottom) }
                "|" -> { path.moveTo(x + width / 2, top); path.lineTo(x + width / 2, bottom) }
                "‖" -> { path.moveTo(x + width * 0.35f, top); path.lineTo(x + width * 0.35f, bottom); path.moveTo(x + width * 0.65f, top); path.lineTo(x + width * 0.65f, bottom) }
                else -> {
                    if (mark in "[]⌈⌉") { path.moveTo(near, top); path.lineTo(far, top) } else path.moveTo(far, top)
                    path.lineTo(far, bottom)
                    if (mark in "[]⌊⌋") path.lineTo(near, bottom)
                }
            }
            drawPath(path, color, style = Stroke(stroke * 1.1f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
