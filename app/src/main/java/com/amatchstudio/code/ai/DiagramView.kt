package com.amatchstudio.code.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.amatchstudio.code.i18n.LeftToRight
import com.amatchstudio.code.iui.Diagram
import com.amatchstudio.code.iui.DiagramLayout
import com.amatchstudio.code.iui.DiagramNode
import com.amatchstudio.code.iui.DiagramShape
import com.amatchstudio.code.iui.DiagramSize
import com.amatchstudio.code.iui.FallbackMarkdown
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private class Drawing(val width: Float, val height: Float, val paint: DrawScope.() -> Unit)

/** Um diagrama desenhado à medida do ecrã: se não couber deitado põe-se de pé, e só depois desliza. */
@Composable
internal fun DiagramView(diagram: Diagram, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val dark = isDarkSurface()
    val ink = uiInk()
    val measurer = rememberTextMeasurer(80)
    val label = MaterialTheme.typography.labelMedium.copy(color = colors.onSurface, textAlign = TextAlign.Center)
    val small = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val available = LocalWindowInfo.current.containerSize.width - with(density) { 48.dp.toPx() }
    val drawing = remember(diagram, density, colors, ink, available, label) {
        val dp = density.density
        fun measure(text: String, style: TextStyle, width: Float) = measurer.measure(text, style, constraints = Constraints(maxWidth = (width * dp).toInt()))
        if (diagram.sequence) sequence(diagram, dp, ink, colors.outline, colors.surfaceContainerHigh, colors.outlineVariant, { measure(it, label.copy(fontWeight = FontWeight.SemiBold), 120f) }, { measure(it, small, 180f) })
        else {
            val texts = diagram.nodes.associateWith { measure(it.label, label, 150f) }
            fun sizeOf(node: DiagramNode): DiagramSize {
                if (node.label.isEmpty()) return DiagramSize(18 * dp, 18 * dp)
                val text = texts.getValue(node)
                return DiagramSize(text.size.width + (if (node.shape == DiagramShape.DECISION) 40 else 26) * dp, text.size.height + (if (node.shape == DiagramShape.STORE) 26 else 18) * dp)
            }
            val tags = diagram.edges.associateWith { if (it.label.isBlank()) null else measure(it.label, small, 110f) }
            fun plan(sideways: Boolean) = DiagramLayout.flow(
                diagram, sideways, 18 * dp,
                (if (sideways) maxOf(34 * dp, (tags.values.maxOfOrNull { it?.size?.width ?: 0 } ?: 0) + 26 * dp) else if (tags.values.any { it != null }) 48 * dp else 34 * dp), ::sizeOf,
            )
            val plan = if (diagram.sideways) plan(true).takeIf { it.width <= available } ?: plan(false) else plan(false)
            Drawing(plan.width + 2 * dp, plan.height + 2 * dp) {
                plan.links.forEach { link ->
                    link(link.points, colors.outline, dp, link.edge.dashed, link.edge.arrow)
                }
                diagram.nodes.forEach { node ->
                    val box = plan.boxes.getValue(node.id)
                    val own = UiInk.named(node.color.orEmpty(), dark)
                    val tint = own ?: if (node.shape == DiagramShape.DECISION) UiInk.named("yellow", dark)!! else if (node.shape == DiagramShape.STORE) UiInk.named("teal", dark)!! else ink
                    shape(node, Offset(box.x, box.y), Size(box.width, box.height), tint.copy(alpha = 0.13f).compositeOver(colors.surface), tint, dp)
                    if (node.label.isNotEmpty()) texts.getValue(node).let { text -> drawText(text, topLeft = Offset(box.centerX - text.size.width / 2f, box.centerY - text.size.height / 2f + if (node.shape == DiagramShape.STORE) 4 * dp else 0f)) }
                }
                plan.links.forEach { link ->
                    val tag = tags[link.edge] ?: return@forEach
                    val middle = link.points.size / 2
                    val a = link.points[middle - 1]; val b = link.points[middle]
                    tag(tag, Offset((a.first + b.first) / 2, (a.second + b.second) / 2), colors.surface, dp)
                }
            }
        }
    }
    val fit = (available / drawing.width).coerceIn(0.74f, 1f)
    val words = remember(diagram) { FallbackMarkdown.describe(diagram) }
    LeftToRight {
        Box(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), contentAlignment = Alignment.CenterStart) {
            Canvas(with(density) { Modifier.size((drawing.width * fit).toDp(), (drawing.height * fit).toDp()) }.semantics { contentDescription = words }) {
                scale(fit, Offset.Zero) { drawing.paint(this) }
            }
        }
    }
}

private fun DrawScope.tag(text: TextLayoutResult, center: Offset, background: Color, dp: Float) {
    val size = Size(text.size.width + 8 * dp, text.size.height + 2 * dp)
    val corner = Offset(center.x - size.width / 2, center.y - size.height / 2)
    drawRoundRect(background, corner, size, CornerRadius(4 * dp))
    drawText(text, topLeft = Offset(corner.x + 4 * dp, corner.y + dp))
}

private fun DrawScope.shape(node: DiagramNode, at: Offset, size: Size, fill: Color, line: Color, dp: Float) {
    val stroke = Stroke(1.3f * dp, join = StrokeJoin.Round)
    when (node.shape) {
        DiagramShape.DECISION -> {
            val cut = 14 * dp
            val path = Path().apply {
                moveTo(at.x + cut, at.y); lineTo(at.x + size.width - cut, at.y); lineTo(at.x + size.width, at.y + size.height / 2)
                lineTo(at.x + size.width - cut, at.y + size.height); lineTo(at.x + cut, at.y + size.height); lineTo(at.x, at.y + size.height / 2); close()
            }
            drawPath(path, fill); drawPath(path, line, style = stroke)
        }
        DiagramShape.STORE -> {
            val lid = 10 * dp
            val path = Path().apply {
                moveTo(at.x, at.y + lid / 2)
                cubicTo(at.x, at.y - lid / 6, at.x + size.width, at.y - lid / 6, at.x + size.width, at.y + lid / 2)
                lineTo(at.x + size.width, at.y + size.height - lid / 2)
                cubicTo(at.x + size.width, at.y + size.height + lid / 6, at.x, at.y + size.height + lid / 6, at.x, at.y + size.height - lid / 2)
                close()
            }
            drawPath(path, fill); drawPath(path, line, style = stroke)
            drawPath(Path().apply { moveTo(at.x, at.y + lid / 2); cubicTo(at.x, at.y + lid * 7 / 6, at.x + size.width, at.y + lid * 7 / 6, at.x + size.width, at.y + lid / 2) }, line, style = stroke)
        }
        else -> {
            val radius = CornerRadius(when (node.shape) { DiagramShape.START -> size.height / 2; DiagramShape.ROUND -> 14 * dp; else -> 7 * dp })
            drawRoundRect(if (node.label.isEmpty()) line else fill, at, size, radius); drawRoundRect(line, at, size, radius, style = stroke)
        }
    }
}

private fun DrawScope.link(points: List<Pair<Float, Float>>, color: Color, dp: Float, dashed: Boolean, arrow: Boolean) {
    val spots = points.map { Offset(it.first, it.second) }
    val path = Path().apply {
        moveTo(spots[0].x, spots[0].y)
        // Cantos suaves: cada troço curva a meio caminho entre dois pontos.
        spots.zipWithNext().forEach { (a, b) ->
            if (kotlin.math.abs(a.x - b.x) < 1 || kotlin.math.abs(a.y - b.y) < 1) lineTo(b.x, b.y)
            else if (kotlin.math.abs(b.y - a.y) >= kotlin.math.abs(b.x - a.x) * 0.35f) cubicTo(a.x, (a.y + b.y) / 2, b.x, (a.y + b.y) / 2, b.x, b.y)
            else cubicTo((a.x + b.x) / 2, a.y, (a.x + b.x) / 2, b.y, b.x, b.y)
        }
    }
    drawPath(path, color, style = Stroke(1.4f * dp, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(5 * dp, 4 * dp)) else null))
    if (!arrow) return
    val end = spots.last(); val before = spots[spots.lastIndex - 1]
    val steep = kotlin.math.abs(end.y - before.y) >= kotlin.math.abs(end.x - before.x) * 0.35f
    val angle = if (spots.size > 2 && !steep || kotlin.math.abs(end.y - before.y) < 1) atan2(0f, end.x - before.x) else if (steep) atan2(end.y - before.y, 0f) else atan2(0f, end.x - before.x)
    head(end, angle, color, dp)
}

private fun DrawScope.head(tip: Offset, angle: Float, color: Color, dp: Float) {
    val length = 8 * dp
    drawPath(
        Path().apply {
            moveTo(tip.x, tip.y)
            lineTo(tip.x - length * cos(angle - 0.42f), tip.y - length * sin(angle - 0.42f))
            lineTo(tip.x - length * cos(angle + 0.42f), tip.y - length * sin(angle + 0.42f))
            close()
        },
        color,
    )
}

private fun sequence(
    diagram: Diagram, dp: Float, ink: Color, line: Color, fill: Color, faint: Color,
    name: (String) -> TextLayoutResult, message: (String) -> TextLayoutResult,
): Drawing {
    val heads = diagram.nodes.map { name(it.label) }
    val index = diagram.nodes.withIndex().associate { it.value.id to it.index }
    val texts = diagram.edges.map { message(it.label) }
    // Entre dois participantes cabe sempre a mensagem mais larga que troca com o vizinho.
    val centers = ArrayList<Float>()
    heads.forEachIndexed { i, head ->
        val half = head.size.width / 2f + 12 * dp
        centers += if (i == 0) half else {
            val widest = diagram.edges.indices.filter { e -> setOf(index[diagram.edges[e].from], index[diagram.edges[e].to]) == setOf<Int?>(i - 1, i) }.maxOfOrNull { texts[it].size.width + 22 * dp } ?: 0f
            centers.last() + maxOf(heads[i - 1].size.width / 2f + half + 24 * dp, widest)
        }
    }
    val headHeight = heads.maxOf { it.size.height } + 16 * dp
    val rows = ArrayList<Float>()
    var y = headHeight + 8 * dp
    texts.forEachIndexed { i, text -> y += text.size.height + 16 * dp; rows += y; if (diagram.edges[i].from == diagram.edges[i].to) y += 14 * dp }
    val height = y + 18 * dp
    val own = diagram.edges.indices.filter { diagram.edges[it].from == diagram.edges[it].to }.maxOfOrNull { centers[index.getValue(diagram.edges[it].from)] + texts[it].size.width + 16 * dp } ?: 0f
    val spread = diagram.edges.indices.maxOfOrNull { (centers[index.getValue(diagram.edges[it].from)] + centers[index.getValue(diagram.edges[it].to)]) / 2 + texts[it].size.width / 2f + 4 * dp } ?: 0f
    return Drawing(maxOf(centers.last() + heads.last().size.width / 2f + 14 * dp, own, spread), height) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(4 * dp, 4 * dp))
        heads.forEachIndexed { i, head ->
            val corner = Offset(centers[i] - head.size.width / 2f - 12 * dp, dp)
            val size = Size(head.size.width + 24 * dp, headHeight - 2 * dp)
            drawLine(faint, Offset(centers[i], headHeight), Offset(centers[i], height), 1.4f * dp, pathEffect = dash)
            drawRoundRect(fill, corner, size, CornerRadius(8 * dp)); drawRoundRect(ink, corner, size, CornerRadius(8 * dp), style = Stroke(1.3f * dp))
            drawText(head, topLeft = Offset(centers[i] - head.size.width / 2f, corner.y + (size.height - head.size.height) / 2))
        }
        diagram.edges.forEachIndexed { i, edge ->
            val from = centers[index.getValue(edge.from)]; val to = centers[index.getValue(edge.to)]; val row = rows[i]
            val effect = if (edge.dashed) dash else null
            if (from == to) {
                drawPath(Path().apply { moveTo(from, row); lineTo(from + 24 * dp, row); lineTo(from + 24 * dp, row + 12 * dp); lineTo(from + 2 * dp, row + 12 * dp) }, line, style = Stroke(1.4f * dp, pathEffect = effect))
                head(Offset(from + dp, row + 12 * dp), Math.PI.toFloat(), line, dp)
                drawText(texts[i], topLeft = Offset(from + 6 * dp, row - texts[i].size.height - 2 * dp))
            } else {
                drawLine(line, Offset(from, row), Offset(to, row), 1.4f * dp, pathEffect = effect)
                head(Offset(if (to > from) to - dp else to + dp, row), if (to > from) 0f else Math.PI.toFloat(), line, dp)
                drawText(texts[i], topLeft = Offset(((from + to) / 2 - texts[i].size.width / 2f).coerceAtLeast(0f), row - texts[i].size.height - 3 * dp))
            }
        }
    }
}
