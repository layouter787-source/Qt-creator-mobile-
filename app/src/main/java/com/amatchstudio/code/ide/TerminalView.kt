package com.amatchstudio.code.ide

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.SystemClock
import android.text.InputType
import android.view.ActionMode
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** Ligação entre a vista e o processo do terminal. */
interface TerminalViewClient {
    /** Bytes a enviar ao programa. */
    fun onInput(bytes: ByteArray)
    fun onSizeChanged(rows: Int, cols: Int)
    fun onOpenUrl(url: String)
    fun onFocused() {}
    fun onFontSizeChanged(sp: Float) {}
    /** Modificadores presos na barra de teclas (ver [TerminalModifiers]). */
    val stickyModifiers: Int get() = 0
}

/**
 * Ecrã do terminal: desenha as células do [TerminalEngine] e traduz toques e teclado.
 * Só as linhas visíveis são lidas e desenhadas, no máximo uma vez por fotograma.
 */
class TerminalView(context: Context) : View(context) {
    var client: TerminalViewClient? = null

    private var engine: TerminalEngine? = null
    private val state = TerminalState()
    private var cells = IntArray(0)
    private var shownCols = 0
    private var shownRows = 0
    private var shownTop = 0L
    private var frozenSince = 0L

    private val density = resources.displayMetrics.density
    private val regular: Typeface = runCatching { resources.getFont(com.amatchstudio.code.R.font.jetbrains_mono_regular) }.getOrDefault(Typeface.MONOSPACE)
    private val bold: Typeface = runCatching { resources.getFont(com.amatchstudio.code.R.font.jetbrains_mono_bold) }.getOrDefault(Typeface.MONOSPACE)
    private val italic: Typeface = runCatching { resources.getFont(com.amatchstudio.code.R.font.jetbrains_mono_italic) }.getOrDefault(Typeface.MONOSPACE)
    private val boldItalic: Typeface = runCatching { resources.getFont(com.amatchstudio.code.R.font.jetbrains_mono_bold_italic) }.getOrDefault(Typeface.MONOSPACE)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val fillPaint = Paint()
    private val boxDrawing = TerminalBoxDrawing()
    private var run = CharArray(256)

    private var fontSizeSp = 12f
    private var cellWidth = 1
    private var cellHeight = 1
    private var baseline = 0
    private val padding = (6 * density).toInt()

    private var background = TerminalEngine.DEFAULT_PALETTE[1]
    private var cursorColor = TerminalEngine.DEFAULT_PALETTE[0]
    private var selectionColor = 0x664C8DFF

    /** Linhas de histórico acima do fundo; 0 = a seguir a saída. */
    private var scrollLines = 0
    private var scrollRemainder = 0f
    private var lastScreenTop = 0L
    private val scroller = OverScroller(context)
    private var flingY = 0

    private var selection: Selection? = null
    private var actionMode: ActionMode? = null
    private var dragging: Handle? = null

    private data class Position(val line: Long, val col: Int) : Comparable<Position> {
        override fun compareTo(other: Position) = compareValuesBy(this, other, { it.line }, { it.col })
    }
    private data class Selection(val start: Position, val end: Position) // fim exclusivo na coluna
    private enum class Handle { START, END }

    private val invalidator: () -> Unit = { postInvalidateOnAnimation() }
    private val applySize = Runnable { applySizeNow() }
    private var pendingRows = 0
    private var pendingCols = 0

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        textPaint.typeface = regular
        measureFont()
    }

    fun attach(value: TerminalEngine) {
        if (engine === value) return
        engine?.removeListener(invalidator)
        engine = value
        clearSelection()
        scrollLines = 0
        pendingRows = 0
        if (isAttachedToWindow) value.addListener(invalidator)
        updateSize(immediate = true)
        invalidate()
    }

    fun setColors(palette: IntArray, selection: Int) {
        background = palette[1]
        cursorColor = palette[0]
        selectionColor = selection
        engine?.setPalette(palette)
        invalidate()
    }

    fun setFontSize(sp: Float) {
        val value = sp.coerceIn(6f, 32f)
        if (value == fontSizeSp) return
        fontSizeSp = value
        measureFont()
        updateSize(immediate = false)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        engine?.addListener(invalidator)
    }

    override fun onDetachedFromWindow() {
        engine?.removeListener(invalidator)
        removeCallbacks(applySize)
        actionMode?.finish()
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------ medidas

    private fun measureFont() {
        textPaint.textSize = fontSizeSp * resources.displayMetrics.scaledDensity
        textPaint.letterSpacing = 0f
        textPaint.typeface = regular
        val advance = textPaint.measureText("MMMMMMMMMM") / 10f
        // Células em píxeis inteiros: fundos e molduras encostam sem falhas.
        cellWidth = maxOf(1, Math.round(advance))
        textPaint.letterSpacing = (cellWidth - advance) / textPaint.textSize
        val metrics = textPaint.fontMetrics
        cellHeight = maxOf(1, ceil((metrics.descent - metrics.ascent) * 0.98f).toInt())
        baseline = Math.round((cellHeight - (metrics.descent - metrics.ascent)) / 2f - metrics.ascent)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        updateSize(immediate = oldWidth == 0)
    }

    /** Durante a animação do teclado a altura muda a cada fotograma; o programa só é avisado no fim. */
    private fun updateSize(immediate: Boolean) {
        removeCallbacks(applySize)
        if (width <= 0 || height <= 0) return
        if (immediate) applySizeNow() else postDelayed(applySize, RESIZE_DELAY_MILLIS)
    }

    private fun applySizeNow() {
        val rows = ((height - 2 * padding) / cellHeight).coerceAtLeast(2)
        val cols = ((width - 2 * padding) / cellWidth).coerceAtLeast(4)
        if (rows == pendingRows && cols == pendingCols) return
        pendingRows = rows
        pendingCols = cols
        clearSelection()
        client?.onSizeChanged(rows, cols)
        invalidate()
    }

    // ------------------------------------------------------------ desenho

    private fun refresh(engine: TerminalEngine): Boolean {
        if (!engine.read(state)) return false
        // Saída sincronizada (DECSET 2026): mantém o fotograma anterior até a aplicação acabar de desenhar.
        val now = SystemClock.uptimeMillis()
        if (state.synchronizedOutput && shownCols > 0) {
            if (frozenSince == 0L) frozenSince = now
            if (now - frozenSince < SYNC_TIMEOUT_MILLIS) {
                postInvalidateDelayed(SYNC_TIMEOUT_MILLIS)
                return true
            }
        } else {
            frozenSince = 0L
        }
        // Quem está a ler o histórico não é empurrado pela saída nova.
        if (scrollLines > 0) scrollLines += (state.screenTop - lastScreenTop).toInt().coerceAtLeast(0)
        lastScreenTop = state.screenTop
        scrollLines = scrollLines.coerceIn(0, (state.screenTop - state.firstLine).toInt())
        val visible = state.rows
        val needed = visible * state.cols * 4
        if (cells.size < needed) cells = IntArray(needed)
        val top = state.screenTop - scrollLines
        val cols = engine.snapshot(top, visible, cells)
        if (cols == 0) { postInvalidateOnAnimation(); return shownCols > 0 }
        shownCols = cols
        shownRows = visible
        shownTop = top
        return true
    }

    /** Enquanto o tamanho novo não é aplicado, garante que a linha do cursor fica visível. */
    private fun contentTop(): Int {
        val overflow = padding + (state.cursorRow + 1) * cellHeight + padding - height
        return if (overflow > 0 && scrollLines == 0) padding - overflow else padding
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(background)
        val engine = engine ?: return
        if (!refresh(engine)) return
        val originY = contentTop()
        val selected = selection
        for (row in 0 until shownRows) {
            val y = originY + row * cellHeight
            if (y + cellHeight <= 0 || y >= height) continue
            drawRow(canvas, engine, row, y, selected)
        }
        drawCursor(canvas, engine, originY)
        drawScrollbar(canvas)
        if (selected != null) drawHandles(canvas, selected, originY)
    }

    private fun drawRow(canvas: Canvas, engine: TerminalEngine, row: Int, y: Int, selected: Selection?) {
        val cols = shownCols
        val base = row * cols * 4
        // Fundos, em faixas da mesma cor.
        var col = 0
        while (col < cols) {
            val color = cells[base + col * 4 + 2]
            var end = col + 1
            while (end < cols && cells[base + end * 4 + 2] == color) end++
            if (color != 0) fill(canvas, col, end, y, color)
            col = end
        }
        val line = shownTop + row
        if (selected != null && line >= selected.start.line && line <= selected.end.line) {
            val from = if (line == selected.start.line) selected.start.col else 0
            val to = if (line == selected.end.line) selected.end.col else cols
            if (to > from) fill(canvas, from, to, y, selectionColor)
        }
        // Texto: o ASCII do mesmo estilo sai numa só chamada; o resto fica preso à sua célula.
        col = 0
        while (col < cols) {
            val at = base + col * 4
            val text = cells[at]
            val style = cells[at + 3]
            if (text == 0 || text == ' '.code || style and TerminalAttributes.WIDE_TAIL != 0) {
                if (style and DECORATED != 0) decorate(canvas, col, col + 1, y, cells[at + 1], style)
                col++
                continue
            }
            val foreground = cells[at + 1]
            applyStyle(style, foreground)
            if (text in 0x21..0x7E) {
                var length = 0
                var end = col
                if (run.size < cols) run = CharArray(cols)
                while (end < cols) {
                    val next = base + end * 4
                    val value = cells[next]
                    if (cells[next + 1] != foreground || cells[next + 3] != style || !(value == 0 || value in 0x20..0x7E)) break
                    run[length++] = if (value == 0) ' ' else value.toChar()
                    end++
                }
                canvas.drawText(run, 0, length, left(col).toFloat(), (y + baseline).toFloat(), textPaint)
                if (style and DECORATED != 0) decorate(canvas, col, end, y, foreground, style)
                col = end
            } else {
                val span = if (style and TerminalAttributes.WIDE != 0) 2 else 1
                drawSymbol(canvas, engine, text, col, span, y, foreground)
                if (style and DECORATED != 0) decorate(canvas, col, col + span, y, foreground, style)
                col += span
            }
        }
    }

    private fun drawSymbol(canvas: Canvas, engine: TerminalEngine, text: Int, col: Int, span: Int, y: Int, color: Int) {
        val x = left(col).toFloat()
        val width = (span * cellWidth).toFloat()
        if (text in 0x2500..0x259F) {
            fillPaint.color = color
            fillPaint.isAntiAlias = text in 0x256D..0x2570
            val drawn = boxDrawing.draw(canvas, fillPaint, text, x, y.toFloat(), width, cellHeight.toFloat())
            fillPaint.isAntiAlias = false
            if (drawn) return
        }
        val value = if (text < 0) engine.grapheme(text) else String(Character.toChars(text))
        val spacing = textPaint.letterSpacing
        textPaint.letterSpacing = 0f
        val measured = textPaint.measureText(value)
        // Os tipos de letra de recurso têm larguras próprias: aperta o que não cabe e centra o que sobra.
        if (measured > width + 0.5f) textPaint.textScaleX = width / measured
        val offset = if (measured < width) (width - measured) / 2 else 0f
        canvas.drawText(value, x + offset, (y + baseline).toFloat(), textPaint)
        textPaint.textScaleX = 1f
        textPaint.letterSpacing = spacing
    }

    private fun applyStyle(style: Int, color: Int) {
        val isBold = style and TerminalAttributes.BOLD != 0
        val isItalic = style and TerminalAttributes.ITALIC != 0
        val face = if (isBold) { if (isItalic) boldItalic else bold } else if (isItalic) italic else regular
        if (textPaint.typeface !== face) textPaint.typeface = face
        textPaint.color = color
    }

    private fun decorate(canvas: Canvas, from: Int, to: Int, y: Int, color: Int, style: Int) {
        val thickness = maxOf(1, Math.round(density))
        fillPaint.color = color
        val x1 = left(from).toFloat()
        val x2 = left(to).toFloat()
        if (style and TerminalAttributes.UNDERLINE != 0 || style ushr 16 != 0) {
            val at = minOf(y + baseline + 2 * thickness, y + cellHeight - thickness).toFloat()
            canvas.drawRect(x1, at, x2, at + thickness, fillPaint)
        }
        if (style and TerminalAttributes.STRIKE != 0) {
            val at = y + cellHeight * 0.52f
            canvas.drawRect(x1, at, x2, at + thickness, fillPaint)
        }
    }

    private fun drawCursor(canvas: Canvas, engine: TerminalEngine, originY: Int) {
        if (!state.cursorVisible || scrollLines > 0 || state.cursorRow >= shownRows || state.cursorCol >= shownCols) return
        val at = (state.cursorRow * shownCols + state.cursorCol) * 4
        val span = if (cells[at + 3] and TerminalAttributes.WIDE != 0) 2 else 1
        val x = left(state.cursorCol)
        val y = originY + state.cursorRow * cellHeight
        val thin = maxOf(2, Math.round(1.6f * density))
        fillPaint.color = cursorColor
        when {
            !isFocused -> {
                fillPaint.style = Paint.Style.STROKE
                fillPaint.strokeWidth = density
                val inset = density / 2
                canvas.drawRect(x + inset, y + inset, x + span * cellWidth - inset, y + cellHeight - inset, fillPaint)
                fillPaint.style = Paint.Style.FILL
            }
            state.cursorShape in 3..4 -> canvas.drawRect(x.toFloat(), (y + cellHeight - thin).toFloat(), (x + span * cellWidth).toFloat(), (y + cellHeight).toFloat(), fillPaint)
            state.cursorShape in 5..6 -> canvas.drawRect(x.toFloat(), y.toFloat(), (x + thin).toFloat(), (y + cellHeight).toFloat(), fillPaint)
            else -> {
                canvas.drawRect(x.toFloat(), y.toFloat(), (x + span * cellWidth).toFloat(), (y + cellHeight).toFloat(), fillPaint)
                val text = cells[at]
                if (text != 0 && text != ' '.code) {
                    applyStyle(cells[at + 3], background)
                    drawSymbol(canvas, engine, text, state.cursorCol, span, y, background)
                }
            }
        }
    }

    private fun drawScrollbar(canvas: Canvas) {
        if (scrollLines == 0) return
        val total = (state.screenTop - state.firstLine).toInt() + shownRows
        val size = maxOf(24 * density, height.toFloat() * shownRows / total)
        val position = (height - size) * (1f - scrollLines.toFloat() / (total - shownRows))
        fillPaint.color = cursorColor and 0xFFFFFF or 0x59000000
        canvas.drawRect(width - 3 * density, position, width - density, position + size, fillPaint)
    }

    private fun handleCenter(selected: Selection, handle: Handle, originY: Int): Pair<Float, Float>? {
        val position = if (handle == Handle.START) selected.start else selected.end
        val row = position.line - shownTop
        if (row !in 0 until shownRows) return null
        val radius = HANDLE_RADIUS_DP * density
        val x = left(position.col) + if (handle == Handle.START) -radius / 2 else radius / 2
        return x.coerceIn(radius, width - radius) to originY + (row.toInt() + 1) * cellHeight + radius
    }

    private fun drawHandles(canvas: Canvas, selected: Selection, originY: Int) {
        fillPaint.color = selectionColor or (0xFF shl 24)
        fillPaint.isAntiAlias = true
        for (handle in Handle.entries) handleCenter(selected, handle, originY)?.let { (x, y) ->
            canvas.drawCircle(x, y, HANDLE_RADIUS_DP * density, fillPaint)
        }
        fillPaint.isAntiAlias = false
    }

    private fun left(col: Int) = padding + col * cellWidth
    private fun fill(canvas: Canvas, from: Int, to: Int, y: Int, color: Int) {
        fillPaint.color = color
        canvas.drawRect(left(from).toFloat(), y.toFloat(), left(to).toFloat(), (y + cellHeight).toFloat(), fillPaint)
    }

    // ------------------------------------------------------------ toque

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val next = fontSizeSp * detector.scaleFactor
            if (abs(next - fontSizeSp) < 0.25f) return false
            setFontSize(next)
            return true
        }
        override fun onScaleEnd(detector: ScaleGestureDetector) { client?.onFontSizeChanged(fontSizeSp) }
    }).apply { isQuickScaleEnabled = false }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean {
            scroller.forceFinished(true)
            scrollRemainder = 0f
            return true
        }

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            if (selection != null) { clearSelection(); return true }
            performClick()
            val position = positionAt(event.x, event.y)
            val url = urlAt(position)
            if (url != null) { client?.onOpenUrl(url); return true }
            if (state.mouseMode != 0 && scrollLines == 0) {
                val row = (position.line - shownTop).toInt()
                engine?.let {
                    send(it.encodeMouse(TerminalMouseAction.PRESS, row, position.col))
                    send(it.encodeMouse(TerminalMouseAction.RELEASE, row, position.col))
                }
            }
            showKeyboard()
            return true
        }

        override fun onScroll(first: MotionEvent?, event: MotionEvent, dx: Float, dy: Float): Boolean {
            if (dragging == null && !scaleDetector.isInProgress) scrollBy(dy, event)
            return true
        }

        override fun onFling(first: MotionEvent?, event: MotionEvent, vx: Float, vy: Float): Boolean {
            if (dragging != null) return false
            flingY = 0
            flingEvent?.recycle()
            flingEvent = MotionEvent.obtain(event)
            scroller.fling(0, 0, 0, -vy.toInt(), 0, 0, -1_000_000, 1_000_000)
            postInvalidateOnAnimation()
            return true
        }

        override fun onLongPress(event: MotionEvent) {
            if (scaleDetector.isInProgress) return
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            selectWord(positionAt(event.x, event.y))
            dragging = Handle.END
        }
    })
    private var flingEvent: MotionEvent? = null

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
            dragging = selection?.let { current ->
                Handle.entries.minByOrNull { distance(current, it, event) }?.takeIf { distance(current, it, event) < 28 * density }
            }
        }
        val handle = dragging
        if (handle != null && selection != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> moveHandle(handle, event)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { dragging = null; showSelectionMenu() }
            }
            if (event.actionMasked == MotionEvent.ACTION_UP) gestures.onTouchEvent(event)
            return true
        }
        scaleDetector.onTouchEvent(event)
        if (event.pointerCount == 1) gestures.onTouchEvent(event)
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL && event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
            scrollBy(-event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 3 * cellHeight, event)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        val delta = scroller.currY - flingY
        flingY = scroller.currY
        flingEvent?.let { scrollBy(delta.toFloat(), it) }
        postInvalidateOnAnimation()
    }

    /** [dy] positivo avança para baixo. O gesto vai para o histórico, para o rato ou para as setas. */
    private fun scrollBy(dy: Float, event: MotionEvent) {
        val engine = engine ?: return
        scrollRemainder += dy
        val lines = (scrollRemainder / cellHeight).toInt()
        if (lines == 0) return
        scrollRemainder -= lines * cellHeight
        when {
            state.mouseMode != 0 -> {
                val position = positionAt(event.x, event.y)
                val action = if (lines < 0) TerminalMouseAction.WHEEL_UP else TerminalMouseAction.WHEEL_DOWN
                val bytes = engine.encodeMouse(action, (position.line - shownTop).toInt(), position.col)
                repeat(abs(lines).coerceAtMost(MAX_WHEEL_STEPS)) { send(bytes) }
            }
            state.altScreen -> if (state.alternateScroll) {
                val bytes = engine.encodeKey(if (lines < 0) TerminalKey.UP else TerminalKey.DOWN)
                repeat(abs(lines).coerceAtMost(MAX_WHEEL_STEPS)) { send(bytes) }
            }
            else -> {
                val limit = (state.screenTop - state.firstLine).toInt()
                val next = (scrollLines - lines).coerceIn(0, limit)
                if (next == scrollLines) scroller.forceFinished(true)
                scrollLines = next
                invalidate()
            }
        }
    }

    fun scrollToBottom() {
        scrollLines = 0
        scroller.forceFinished(true)
        invalidate()
    }

    private fun positionAt(x: Float, y: Float): Position {
        val row = floor((y - contentTop()) / cellHeight).toInt().coerceIn(0, maxOf(0, shownRows - 1))
        val col = floor((x - padding) / cellWidth).toInt().coerceIn(0, maxOf(0, shownCols - 1))
        return Position(shownTop + row, col)
    }

    private fun urlAt(position: Position): String? {
        val engine = engine ?: return null
        val at = ((position.line - shownTop).toInt() * shownCols + position.col) * 4
        if (at !in cells.indices) return null
        val link = cells[at + 3] ushr 16
        if (link != 0) return engine.link(link)?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        if (cells[at] == 0) return null
        // Uma ligação comprida pode ocupar várias linhas do ecrã.
        val from = maxOf(state.firstLine, position.line - 8)
        val text = engine.text(from, 0, position.line + 8, shownCols)
        val before = engine.text(from, 0, position.line, position.col).length
        return URL.findAll(text).firstOrNull { before in it.range }?.value?.trimEnd('.', ',', ';', ':', ')', ']', '\'', '"')
    }

    // ------------------------------------------------------------ seleção

    private fun wordCharacter(line: Long, col: Int): Boolean {
        val at = ((line - shownTop).toInt() * shownCols + col) * 4
        if (at !in cells.indices) return false
        val text = cells[at]
        return text < 0 || cells[at + 3] and TerminalAttributes.WIDE_TAIL != 0 ||
            (text != 0 && (Character.isLetterOrDigit(text) || text.toChar() in "_-./~:@%+=#?&"))
    }

    private fun selectWord(position: Position) {
        var from = position.col
        var to = position.col + 1
        if (wordCharacter(position.line, position.col)) {
            while (from > 0 && wordCharacter(position.line, from - 1)) from--
            while (to < shownCols && wordCharacter(position.line, to)) to++
        }
        selection = Selection(Position(position.line, from), Position(position.line, to))
        invalidate()
    }

    private fun distance(selected: Selection, handle: Handle, event: MotionEvent): Float {
        val (x, y) = handleCenter(selected, handle, contentTop()) ?: return Float.MAX_VALUE
        return abs(x - event.x) + abs(y - event.y)
    }

    private fun moveHandle(handle: Handle, event: MotionEvent) {
        actionMode?.hide(ActionMode.DEFAULT_HIDE_DURATION.toLong())
        if (event.y < cellHeight && scrollLines < state.screenTop - state.firstLine) scrollLines++
        else if (event.y > height - cellHeight && scrollLines > 0) scrollLines--
        val current = selection ?: return
        // O dedo tapa o texto: a posição é a da linha acima da pega.
        val position = positionAt(event.x, event.y - cellHeight)
        selection = if (handle == Handle.START) {
            if (position < current.end) current.copy(start = position)
            else { dragging = Handle.END; Selection(current.end, position.copy(col = position.col + 1)) }
        } else {
            val end = position.copy(col = position.col + 1)
            if (end > current.start) current.copy(end = end)
            else { dragging = Handle.START; Selection(position, current.start) }
        }
        invalidate()
    }

    fun clearSelection() {
        selection = null
        dragging = null
        actionMode?.finish()
        actionMode = null
        invalidate()
    }

    fun selectedText(): String? = selection?.let { engine?.text(it.start.line, it.start.col, it.end.line, it.end.col) }

    fun selectAll() {
        val end = state.screenTop + state.rows - 1
        selection = Selection(Position(state.firstLine, 0), Position(end, shownCols))
        showSelectionMenu()
        invalidate()
    }

    private fun showSelectionMenu() {
        val existing = actionMode
        if (existing != null) { existing.invalidateContentRect(); return }
        actionMode = startActionMode(object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(0, MENU_COPY, 0, "Copiar")
                menu.add(0, MENU_PASTE, 1, "Colar")
                menu.add(0, MENU_ALL, 2, "Selecionar tudo")
                return true
            }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                when (item.itemId) {
                    MENU_COPY -> { copySelection(); clearSelection() }
                    MENU_PASTE -> { clearSelection(); paste() }
                    MENU_ALL -> selectAll()
                }
                return true
            }
            override fun onDestroyActionMode(mode: ActionMode) { actionMode = null }
            override fun onGetContentRect(mode: ActionMode, view: View, out: Rect) {
                val current = selection ?: return
                val top = ((current.start.line - shownTop).coerceIn(0, shownRows.toLong()) * cellHeight).toInt() + contentTop()
                val bottom = ((current.end.line - shownTop + 1).coerceIn(0, shownRows.toLong()) * cellHeight).toInt() + contentTop()
                val sameLine = current.start.line == current.end.line
                out.set(if (sameLine) left(current.start.col) else 0, top, if (sameLine) left(current.end.col) else width, bottom + (2 * HANDLE_RADIUS_DP * density).toInt())
            }
        }, ActionMode.TYPE_FLOATING)
    }

    private val clipboard get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    fun copySelection() {
        val text = selectedText()?.takeIf { it.isNotEmpty() } ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Terminal", text))
    }

    fun paste() {
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        if (!text.isNullOrEmpty()) engine?.let { send(it.encodePaste(text)) }
    }

    // ------------------------------------------------------------ teclado

    private fun send(bytes: ByteArray) { if (bytes.isNotEmpty()) client?.onInput(bytes) }

    /** Envia uma tecla especial, respeitando o modo do programa e os modificadores presos. */
    fun sendKey(key: TerminalKey, modifiers: Int = 0) {
        scrollToBottom()
        engine?.let { send(it.encodeKey(key, modifiers or (client?.stickyModifiers ?: 0))) }
    }

    fun sendText(text: CharSequence, modifiers: Int = 0) {
        val engine = engine ?: return
        if (text.isEmpty()) return
        scrollToBottom()
        val active = modifiers or (client?.stickyModifiers ?: 0)
        if (active and TerminalModifiers.SHIFT.inv() == 0) {
            val value = if (active != 0 && text.length == 1) text.toString().uppercase() else text.toString()
            send(value.replace("\r\n", "\r").replace('\n', '\r').toByteArray())
            return
        }
        var index = 0
        while (index < text.length) {
            val codePoint = Character.codePointAt(text, index)
            index += Character.charCount(codePoint)
            if (codePoint == '\n'.code) send(engine.encodeKey(TerminalKey.ENTER, active)) else send(engine.encodeChar(codePoint, active))
        }
    }

    fun showKeyboard() {
        requestFocus()
        inputMethods.showSoftInput(this, 0)
    }
    fun hideKeyboard() { inputMethods.hideSoftInputFromWindow(windowToken, 0) }
    private val inputMethods get() = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    override fun onFocusChanged(gained: Boolean, direction: Int, previous: Rect?) {
        super.onFocusChanged(gained, direction, previous)
        engine?.let { send(it.encodeFocus(gained)) }
        if (gained) client?.onFocused()
        invalidate()
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(info: EditorInfo): InputConnection {
        // Teclado normal do telemóvel, sem correção nem sugestões que alterem comandos.
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        info.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return Input()
    }

    /** O texto em composição já foi escrito no programa; cada alteração envia só a diferença. */
    private inner class Input : BaseInputConnection(this@TerminalView, true) {
        private var composing = ""

        private fun replaceComposing(text: String) {
            var common = composing.commonPrefixWith(text).length
            if (common > 0 && Character.isHighSurrogate(text[common - 1])) common--
            repeat(composing.codePointCount(common, composing.length)) { sendBackspace() }
            sendText(text.substring(common))
        }

        override fun setComposingText(text: CharSequence, position: Int): Boolean {
            replaceComposing(text.toString())
            composing = text.toString()
            return true
        }

        override fun commitText(text: CharSequence, position: Int): Boolean {
            replaceComposing(text.toString())
            composing = ""
            return true
        }

        override fun finishComposingText(): Boolean { composing = ""; return true }

        override fun setComposingRegion(start: Int, end: Int) = false

        override fun deleteSurroundingText(before: Int, after: Int): Boolean {
            repeat(before.coerceAtMost(MAX_DELETE)) { sendBackspace() }
            composing = composing.dropLast(before)
            repeat(after.coerceAtMost(MAX_DELETE)) { sendKey(TerminalKey.DELETE) }
            return true
        }

        override fun deleteSurroundingTextInCodePoints(before: Int, after: Int) = deleteSurroundingText(before, after)

        override fun performEditorAction(action: Int): Boolean { composing = ""; sendKey(TerminalKey.ENTER); return true }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) composing = ""
            return super.sendKeyEvent(event)
        }

        private fun sendBackspace() { engine?.let { send(it.encodeKey(TerminalKey.BACKSPACE)) } }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val modifiers = (if (event.isShiftPressed) TerminalModifiers.SHIFT else 0) or
            (if (event.isAltPressed) TerminalModifiers.ALT else 0) or
            (if (event.isCtrlPressed) TerminalModifiers.CTRL else 0)
        if (event.isCtrlPressed && event.isShiftPressed) when (keyCode) {
            KeyEvent.KEYCODE_C -> { copySelection(); return true }
            KeyEvent.KEYCODE_V -> { paste(); return true }
        }
        if (event.isShiftPressed && !state.altScreen && (keyCode == KeyEvent.KEYCODE_PAGE_UP || keyCode == KeyEvent.KEYCODE_PAGE_DOWN)) {
            val step = maxOf(1, shownRows - 2)
            scrollLines = (scrollLines + if (keyCode == KeyEvent.KEYCODE_PAGE_UP) step else -step).coerceIn(0, (state.screenTop - state.firstLine).toInt())
            invalidate()
            return true
        }
        val key = KEYS[keyCode] ?: if (keyCode in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12) {
            TerminalKey.entries.first { it.code == TerminalKey.F1.code + keyCode - KeyEvent.KEYCODE_F1 }
        } else null
        if (key != null) { sendKey(key, modifiers); return true }
        // AltGr produz caracteres; Ctrl e Alt simples são enviados como modificadores.
        val altGr = event.metaState and KeyEvent.META_ALT_RIGHT_ON != 0
        val meta = if (altGr) event.metaState and KeyEvent.META_CTRL_MASK.inv()
        else event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv()
        val codePoint = event.getUnicodeChar(meta)
        if (codePoint == 0 || codePoint and android.view.KeyCharacterMap.COMBINING_ACCENT != 0) return super.onKeyDown(keyCode, event)
        val active = if (altGr) modifiers and TerminalModifiers.CTRL else modifiers and TerminalModifiers.SHIFT.inv()
        sendText(String(Character.toChars(codePoint)), active)
        return true
    }

    private companion object {
        const val RESIZE_DELAY_MILLIS = 90L
        const val SYNC_TIMEOUT_MILLIS = 150L
        const val HANDLE_RADIUS_DP = 9f
        const val MAX_WHEEL_STEPS = 12
        const val MAX_DELETE = 256
        const val MENU_COPY = 1
        const val MENU_PASTE = 2
        const val MENU_ALL = 3
        const val DECORATED = TerminalAttributes.UNDERLINE or TerminalAttributes.STRIKE or (0xFFFF shl 16)
        val URL = Regex("https?://[^\\s<>\"'`│]+")
        val KEYS = mapOf(
            KeyEvent.KEYCODE_DPAD_UP to TerminalKey.UP, KeyEvent.KEYCODE_DPAD_DOWN to TerminalKey.DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT to TerminalKey.LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to TerminalKey.RIGHT,
            KeyEvent.KEYCODE_MOVE_HOME to TerminalKey.HOME, KeyEvent.KEYCODE_MOVE_END to TerminalKey.END,
            KeyEvent.KEYCODE_PAGE_UP to TerminalKey.PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN to TerminalKey.PAGE_DOWN,
            KeyEvent.KEYCODE_INSERT to TerminalKey.INSERT, KeyEvent.KEYCODE_FORWARD_DEL to TerminalKey.DELETE,
            KeyEvent.KEYCODE_ENTER to TerminalKey.ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER to TerminalKey.ENTER,
            KeyEvent.KEYCODE_TAB to TerminalKey.TAB, KeyEvent.KEYCODE_DEL to TerminalKey.BACKSPACE,
            KeyEvent.KEYCODE_ESCAPE to TerminalKey.ESCAPE,
        )
    }
}
