package com.amatchstudio.code.ide

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

/**
 * Molduras e blocos desenhados à mão, para as linhas das interfaces de terminal ficarem contínuas
 * com qualquer tipo de letra ou altura de linha.
 */
internal class TerminalBoxDrawing {
    private val arc = RectF()

    /** Devolve false se o carácter não for tratado aqui. */
    fun draw(canvas: Canvas, paint: Paint, code: Int, x: Float, y: Float, width: Float, height: Float): Boolean {
        if (code in 0x2580..0x259F) return drawBlock(canvas, paint, code, x, y, width, height)
        if (code !in 0x2500..0x257F) return false
        val arms = ARMS[code - 0x2500].toInt()
        if (arms == 0) return drawSpecial(canvas, paint, code, x, y, width, height)
        val light = maxOf(1f, Math.round(width / 9f).toFloat())
        val middleX = x + Math.round((width - light) / 2f)
        val middleY = y + Math.round((height - light) / 2f)
        fun size(weight: Int) = if (weight == 2) light * 2f else light
        val up = arms shr 6 and 3
        val right = arms shr 4 and 3
        val down = arms shr 2 and 3
        val left = arms and 3
        val vertical = size(maxOf(up, down))
        val horizontal = size(maxOf(left, right))
        if (up > 0) canvas.drawRect(middleX, y, middleX + size(up), middleY + horizontal, paint)
        if (down > 0) canvas.drawRect(middleX, middleY, middleX + size(down), y + height, paint)
        if (left > 0) canvas.drawRect(x, middleY, middleX + vertical, middleY + size(left), paint)
        if (right > 0) canvas.drawRect(middleX, middleY, x + width, middleY + size(right), paint)
        return true
    }

    private fun drawSpecial(canvas: Canvas, paint: Paint, code: Int, x: Float, y: Float, width: Float, height: Float): Boolean {
        val light = maxOf(1f, Math.round(width / 9f).toFloat())
        val middleX = x + Math.round((width - light) / 2f)
        val middleY = y + Math.round((height - light) / 2f)
        when (code) {
            // Tracejados
            0x2504, 0x2505, 0x2508, 0x2509, 0x254C, 0x254D -> {
                val parts = if (code >= 0x254C) 2 else if (code >= 0x2508) 4 else 3
                val thickness = if (code and 1 == 1) light * 2 else light
                val step = width / parts
                repeat(parts) { canvas.drawRect(x + it * step + step * 0.15f, middleY, x + (it + 1) * step - step * 0.15f, middleY + thickness, paint) }
            }
            0x2506, 0x2507, 0x250A, 0x250B, 0x254E, 0x254F -> {
                val parts = if (code >= 0x254E) 2 else if (code >= 0x250A) 4 else 3
                val thickness = if (code and 1 == 1) light * 2 else light
                val step = height / parts
                repeat(parts) { canvas.drawRect(middleX, y + it * step + step * 0.15f, middleX + thickness, y + (it + 1) * step - step * 0.15f, paint) }
            }
            // Cantos arredondados
            in 0x256D..0x2570 -> {
                val style = paint.style
                val stroke = paint.strokeWidth
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = light
                val cx = middleX + light / 2
                val cy = middleY + light / 2
                val radius = minOf(width, height) / 2f
                val right = code == 0x256D || code == 0x2570
                val down = code == 0x256D || code == 0x256E
                val ax = if (right) cx + radius else cx - radius
                val ay = if (down) cy + radius else cy - radius
                arc.set(ax - radius, ay - radius, ax + radius, ay + radius)
                val start = when { right && down -> 180f; down -> 270f; right -> 90f; else -> 0f }
                canvas.drawArc(arc, start, 90f, false, paint)
                canvas.drawLine(cx, ay, cx, if (down) y + height else y, paint)
                canvas.drawLine(ax, cy, if (right) x + width else x, cy, paint)
                paint.style = style
                paint.strokeWidth = stroke
            }
            0x2550 -> { // ═
                canvas.drawRect(x, middleY - light, x + width, middleY, paint)
                canvas.drawRect(x, middleY + light, x + width, middleY + light * 2, paint)
            }
            0x2551 -> { // ║
                canvas.drawRect(middleX - light, y, middleX, y + height, paint)
                canvas.drawRect(middleX + light, y, middleX + light * 2, y + height, paint)
            }
            else -> return false // diagonais e cantos duplos: usa o tipo de letra
        }
        return true
    }

    private fun drawBlock(canvas: Canvas, paint: Paint, code: Int, x: Float, y: Float, width: Float, height: Float): Boolean {
        val right = x + width
        val bottom = y + height
        val middleX = x + Math.round(width / 2)
        val middleY = y + Math.round(height / 2)
        when (code) {
            0x2580 -> canvas.drawRect(x, y, right, middleY, paint)
            in 0x2581..0x2588 -> canvas.drawRect(x, bottom - Math.round(height * (code - 0x2580) / 8), right, bottom, paint)
            in 0x2589..0x258F -> canvas.drawRect(x, y, x + maxOf(1, Math.round(width * (0x2590 - code) / 8)), bottom, paint)
            0x2590 -> canvas.drawRect(middleX, y, right, bottom, paint)
            in 0x2591..0x2593 -> {
                val alpha = paint.alpha
                paint.alpha = alpha * (code - 0x2590) / 4
                canvas.drawRect(x, y, right, bottom, paint)
                paint.alpha = alpha
            }
            0x2594 -> canvas.drawRect(x, y, right, y + maxOf(1, Math.round(height / 8)), paint)
            0x2595 -> canvas.drawRect(right - maxOf(1, Math.round(width / 8)), y, right, bottom, paint)
            else -> {
                val quadrants = QUADRANTS[code - 0x2596]
                if (quadrants and 1 != 0) canvas.drawRect(x, y, middleX, middleY, paint)
                if (quadrants and 2 != 0) canvas.drawRect(middleX, y, right, middleY, paint)
                if (quadrants and 4 != 0) canvas.drawRect(x, middleY, middleX, bottom, paint)
                if (quadrants and 8 != 0) canvas.drawRect(middleX, middleY, right, bottom, paint)
            }
        }
        return true
    }

    private companion object {
        // ▖ ▗ ▘ ▙ ▚ ▛ ▜ ▝ ▞ ▟ — bits: 1 cima-esq., 2 cima-dir., 4 baixo-esq., 8 baixo-dir.
        val QUADRANTS = intArrayOf(4, 8, 1, 13, 9, 7, 11, 2, 6, 14)

        /** Braços de U+2500–257F: dois bits por lado (cima, direita, baixo, esquerda); 1 fino, 2 grosso. */
        val ARMS = ShortArray(128).also { table ->
            fun set(code: Int, up: Int, right: Int, down: Int, left: Int) {
                table[code - 0x2500] = (up shl 6 or (right shl 4) or (down shl 2) or left).toShort()
            }
            set(0x2500, 0, 1, 0, 1); set(0x2501, 0, 2, 0, 2); set(0x2502, 1, 0, 1, 0); set(0x2503, 2, 0, 2, 0)
            // Cantos: cada grupo de quatro combina peso horizontal e vertical.
            for (i in 0..3) {
                val h = 1 + (i and 1)
                val v = 1 + (i shr 1)
                set(0x250C + i, 0, h, v, 0)
                set(0x2510 + i, 0, 0, v, h)
                set(0x2514 + i, v, h, 0, 0)
                set(0x2518 + i, v, 0, 0, h)
            }
            // ├ e ┤: pesos (cima, baixo) pela ordem do Unicode.
            val sides = arrayOf(1 to 1, 1 to 1, 2 to 1, 1 to 2, 2 to 2, 2 to 1, 1 to 2, 2 to 2)
            sides.forEachIndexed { i, (up, down) ->
                val h = if (i == 1 || i >= 5) 2 else 1
                set(0x251C + i, up, h, down, 0)
                set(0x2524 + i, up, 0, down, h)
            }
            for (i in 0..3) {
                val left = 1 + (i and 1)
                val right = 1 + (i shr 1)
                set(0x252C + i, 0, right, 1, left); set(0x2530 + i, 0, right, 2, left)
                set(0x2534 + i, 1, right, 0, left); set(0x2538 + i, 2, right, 0, left)
                set(0x253C + i, 1, right, 1, left)
            }
            set(0x2540, 2, 1, 1, 1); set(0x2541, 1, 1, 2, 1); set(0x2542, 2, 1, 2, 1)
            set(0x2543, 2, 1, 1, 2); set(0x2544, 2, 2, 1, 1); set(0x2545, 1, 1, 2, 2); set(0x2546, 1, 2, 2, 1)
            set(0x2547, 2, 2, 1, 2); set(0x2548, 1, 2, 2, 2); set(0x2549, 2, 1, 2, 2); set(0x254A, 2, 2, 2, 1)
            set(0x254B, 2, 2, 2, 2)
            set(0x2574, 0, 0, 0, 1); set(0x2575, 1, 0, 0, 0); set(0x2576, 0, 1, 0, 0); set(0x2577, 0, 0, 1, 0)
            set(0x2578, 0, 0, 0, 2); set(0x2579, 2, 0, 0, 0); set(0x257A, 0, 2, 0, 0); set(0x257B, 0, 0, 2, 0)
            set(0x257C, 0, 2, 0, 1); set(0x257D, 1, 0, 2, 0); set(0x257E, 0, 1, 0, 2); set(0x257F, 2, 0, 1, 0)
        }
    }
}
