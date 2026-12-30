package com.amatchstudio.code.ide

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.OverScroller
import androidx.compose.ui.graphics.vector.ImageVector
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** O que a vista pede à aplicação. */
internal interface EditorViewClient {
    fun onEdited()
    fun onCursorMoved()
    fun onSave()
    /** [text]: o que já fica escrito na pesquisa. */
    fun onFind(text: String = "")
    fun onFontSizeChanged(sp: Float) {}
}

/**
 * Editor de código: desenha as linhas visíveis do [EditorEngine] e traduz toques e teclado.
 * O texto, o realce, a edição e as sugestões estão no motor C++.
 */
internal class EditorView(context: Context) : View(context) {
    var client: EditorViewClient? = null

    var engine: EditorEngine? = null
        private set
    val state = EditorState()

    private val density = resources.displayMetrics.density
    private val regular: Typeface = runCatching { resources.getFont(com.amatchstudio.code.R.font.jetbrains_mono_regular) }.getOrDefault(Typeface.MONOSPACE)
    private val bold: Typeface = runCatching { resources.getFont(com.amatchstudio.code.R.font.jetbrains_mono_bold) }.getOrDefault(Typeface.MONOSPACE)
    private val italic: Typeface = runCatching { resources.getFont(com.amatchstudio.code.R.font.jetbrains_mono_italic) }.getOrDefault(Typeface.MONOSPACE)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrow = Path()

    private var theme = SyntaxThemePresets.first()
    private var fontSizeSp = 14f
    private var tabSize = 4
    private var wordWrap = false
    private var lineNumbers = true
    private var colors = true

    private var cellWidth = 1f
    private var lineHeight = 1
    private var baseline = 0f
    private var gutterWidth = 0f

    private var frame = IntArray(1)
    private var frameText = ""
    private var frameRow = 0
    private var frameValid = false

    private val scroller = OverScroller(context)
    private var dragging: Handle? = null
    internal val menu = SelectionMenu(this, ::menuContent)
    private val clipboard = TextClipboard(context, "Código")
    private val lens = TextLens(this)
    private val drop = Path()
    /** Palavra do toque longo: arrastar sem levantar o dedo junta palavras a esta. */
    private var anchor: Pair<EditorPosition, EditorPosition>? = null
    /** Distância do dedo ao texto que arrasta, para nada saltar. */
    private var dragDx = 0f
    private var dragDy = 0f
    private var dragX = 0f
    private var dragY = 0f
    private var showCursorHandle = false
    private var blinkFrom = 0L

    private var composingStart = -1
    private var composing = ""
    private var batchDepth = 0

    private var matches = IntArray(0)
    private var currentMatch = -1

    private var suggestions: List<EditorSuggestion> = emptyList()
    private var selectedSuggestion = 0
    private var suggestionScroll = 0
    private var popup = Rect()
    private var popupTouchY = -1f
    private var popupMoved = false
    private val updateSuggestions = Runnable { refreshSuggestions() }

    private enum class Handle { START, END, CURSOR }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true
        contentDescription = "Editor de código"
        measureFont()
    }

    // ------------------------------------------------------------ ligação e definições

    fun show(value: EditorEngine) {
        engine = value
        hideSuggestions()
        finishComposing()
        menu.finish()
        matches = IntArray(0)
        showCursorHandle = false
        scroller.forceFinished(true)
        configureEngine()
        syncState()
        scrollTo(0, 0)
        scrollToCursor(center = true)
        restartInput()
        invalidate()
    }

    fun release() {
        engine = null
        removeCallbacks(updateSuggestions)
        menu.finish()
        hideSuggestions()
        invalidate()
    }

    fun applySettings(settings: EditorSettings) {
        theme = syntaxTheme(settings.syntaxThemeId)
        tabSize = settings.tabSize
        wordWrap = settings.wordWrap
        lineNumbers = settings.lineNumbers
        colors = settings.syntaxHighlight
        fontSizeSp = settings.fontSizeSp
        setBackgroundColor(theme.background)
        measureFont()
        configureEngine()
        syncState()
        invalidate()
    }

    private fun measureFont() {
        textPaint.typeface = regular
        textPaint.textSize = fontSizeSp * resources.displayMetrics.scaledDensity
        cellWidth = textPaint.measureText("MMMMMMMMMM") / 10f
        val metrics = textPaint.fontMetrics
        lineHeight = ceil((metrics.descent - metrics.ascent) * 1.16f).toInt().coerceAtLeast(1)
        baseline = (lineHeight - (metrics.descent - metrics.ascent)) / 2 - metrics.ascent
        frameValid = false
    }

    private fun configureEngine() {
        updateGutter()
        engine?.configure(tabSize, if (wordWrap && width > 0) ((width - gutterWidth - 12 * density) / cellWidth).toInt() else 0)
        frameValid = false
    }

    private fun updateGutter() {
        val digits = max(2, state.lines.toString().length)
        gutterWidth = if (lineNumbers) digits * cellWidth * 0.86f + 26 * density else 10 * density
    }

    /** Relê o motor depois de qualquer alteração. */
    private fun syncState() {
        val engine = engine ?: return
        engine.read(state)
        val before = gutterWidth
        updateGutter()
        if (before != gutterWidth && wordWrap) { configureEngine(); engine.read(state) }
        frameValid = false
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width != oldWidth && wordWrap) { configureEngine(); syncState() }
        frameValid = false
        // Quando o teclado abre, a linha do cursor continua à vista.
        if (height < oldHeight && isFocused) scrollToCursor() else clampScroll()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(updateSuggestions)
        stopDrag()
        menu.finish()
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------ alterações

    /** Aplica uma operação ao motor e atualiza tudo o que depende dela. */
    fun edit(suggest: Boolean = false, action: (EditorEngine) -> Unit) {
        val engine = engine ?: return
        val revision = state.revision
        action(engine)
        syncState()
        blinkFrom = SystemClock.uptimeMillis()
        showCursorHandle = false
        scrollToCursor()
        if (state.hasSelection) menu.refresh() else menu.finish()
        notifyInput()
        if (state.revision != revision) {
            matches = IntArray(0)
            client?.onEdited()
            removeCallbacks(updateSuggestions)
            if (suggest) postDelayed(updateSuggestions, SUGGESTION_DELAY_MILLIS) else hideSuggestions()
        } else {
            hideSuggestions()
        }
        client?.onCursorMoved()
        invalidate()
    }

    fun run(command: EditorCommand, argument: Int = 0, extend: Boolean = false) {
        finishComposing()
        edit(suggest = command == EditorCommand.BACKSPACE && suggestions.isNotEmpty()) { it.run(command, argument, extend) }
    }

    fun typeText(text: String) {
        val word = text.length == 1 && (text[0].isLetterOrDigit() || text[0] == '_' || text[0] == '.')
        edit(suggest = word) { it.type(text) }
    }

    fun moveCursor(position: EditorPosition, center: Boolean = false) {
        finishComposing()
        edit { it.select(position) }
        if (center) scrollToCursor(center = true)
    }

    // ------------------------------------------------------------ deslocamento

    private fun contentHeight() = state.rows * lineHeight + height / 2
    private fun contentWidth() = if (wordWrap) width else (gutterWidth + (state.maxColumns + 4) * cellWidth).toInt()
    private fun maxScrollX() = max(0, contentWidth() - width)
    private fun maxScrollY() = max(0, contentHeight() - height)
    private fun clampScroll() = scrollTo(scrollX.coerceIn(0, maxScrollX()), scrollY.coerceIn(0, maxScrollY()))

    override fun computeVerticalScrollRange() = contentHeight()
    override fun computeHorizontalScrollRange() = max(width, contentWidth())

    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        frameValid = false
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        menu.hideBriefly()
        scrollTo(scroller.currX.coerceIn(0, maxScrollX()), scroller.currY.coerceIn(0, maxScrollY()))
        postInvalidateOnAnimation()
    }

    fun scrollToCursor(center: Boolean = false) {
        val engine = engine ?: return
        if (width == 0 || height == 0) return
        val at = engine.locate(state.cursor)
        val top = at.line * lineHeight
        var y = scrollY
        if (center) y = top - height / 3
        else if (top < y + lineHeight / 2) y = top - lineHeight / 2
        else if (top + 2 * lineHeight > y + height) y = top + 2 * lineHeight - height
        val left = at.col * cellWidth
        val visible = width - gutterWidth
        var x = scrollX.toFloat()
        if (left < x + cellWidth) x = left - 4 * cellWidth
        else if (left > x + visible - 3 * cellWidth) x = left - visible + 6 * cellWidth
        scroller.forceFinished(true)
        scrollTo(x.toInt().coerceIn(0, maxScrollX()), y.coerceIn(0, maxScrollY()))
    }

    // ------------------------------------------------------------ desenho

    private fun refreshFrame(engine: EditorEngine) {
        if (frameValid) return
        frameRow = scrollY / lineHeight
        val columns = ((width - gutterWidth) / cellWidth).toInt() + 3
        frame = engine.frame(frameRow, height / lineHeight + 2, (scrollX / cellWidth).toInt(), columns, colors)
        frameText = engine.frameText()
        frameValid = true
    }

    private fun rowInt(row: Int, field: Int) = frame[1 + row * ROW_INTS + field]

    override fun onDraw(canvas: Canvas) {
        val engine = engine ?: return
        refreshFrame(engine)
        val rows = frame[0]
        // O canvas já vem deslocado; aqui trabalha-se em coordenadas do documento.
        val textLeft = gutterWidth
        canvas.save()
        canvas.clipRect(scrollX + gutterWidth, scrollY.toFloat(), (scrollX + width).toFloat(), (scrollY + height).toFloat())
        if (!state.hasSelection) for (row in 0 until rows) if (rowInt(row, LINE) == state.cursor.line) {
            fill.color = theme.currentLine
            val y = ((frameRow + row) * lineHeight).toFloat()
            canvas.drawRect(scrollX.toFloat(), y, (scrollX + width).toFloat(), y + lineHeight, fill)
        }
        drawIndentGuides(canvas, rows, textLeft)
        drawMatches(canvas, engine, rows)
        if (state.hasSelection) drawSelection(canvas, engine, rows)
        drawBrackets(canvas, engine)
        val segments = 1 + rows * ROW_INTS
        for (row in 0 until rows) {
            val y = (frameRow + row) * lineHeight + baseline
            val first = rowInt(row, SEGMENT)
            for (segment in first until first + rowInt(row, SEGMENTS)) drawSegment(canvas, segments + segment * SEGMENT_INTS, textLeft, y)
            if (rowInt(row, FLAGS) and FOLDED != 0) drawFoldMark(canvas, engine, row)
        }
        drawComposing(canvas, engine)
        drawCursor(canvas, engine)
        canvas.restore()
        drawGutter(canvas, rows)
        drawHandles(canvas, engine)
        drawSuggestions(canvas, engine)
    }

    private fun drawSegment(canvas: Canvas, at: Int, left: Float, y: Float) {
        val start = frame[at]
        val length = frame[at + 1]
        val columns = frame[at + 3]
        val kind = frame[at + 4]
        val face = when (kind) { KEYWORD -> bold; COMMENT, DOC_COMMENT -> italic; else -> regular }
        if (textPaint.typeface !== face) textPaint.typeface = face
        textPaint.color = (if (kind >= 0) syntaxTokenColor(theme, kind) else null) ?: theme.foreground
        val x = left + frame[at + 2] * cellWidth
        if (columns >= length && frameText[start].code < 0x80) {
            canvas.drawText(frameText, start, start + length, x, y, textPaint)
            return
        }
        // Símbolos de outros tipos de letra: apertados ou centrados dentro das suas células.
        val width = columns * cellWidth
        val measured = textPaint.measureText(frameText, start, start + length)
        if (measured > width + 0.5f) textPaint.textScaleX = width / measured
        canvas.drawText(frameText, start, start + length, x + max(0f, (width - measured) / 2), y, textPaint)
        textPaint.textScaleX = 1f
    }

    private fun drawIndentGuides(canvas: Canvas, rows: Int, left: Float) {
        fill.color = withAlpha(theme.muted, 0x30)
        var previous = 0
        for (row in 0 until rows) {
            val own = rowInt(row, INDENT)
            val indentation = if (own >= 0) own else previous
            previous = indentation
            val y = ((frameRow + row) * lineHeight).toFloat()
            var column = tabSize
            while (column < indentation) {
                val x = left + column * cellWidth
                canvas.drawRect(x, y, x + max(1f, density * 0.6f), y + lineHeight, fill)
                column += tabSize
            }
        }
    }

    /** Pinta um intervalo do documento, linha visual a linha visual. */
    private fun paintRange(canvas: Canvas, engine: EditorEngine, rows: Int, from: EditorPosition, to: EditorPosition, newlines: Boolean) {
        for (row in 0 until rows) {
            val line = rowInt(row, LINE)
            if (line < from.line || line > to.line) continue
            val rowFrom = rowInt(row, FROM)
            val rowTo = rowInt(row, TO)
            val start = if (line == from.line) max(from.col, rowFrom) else rowFrom
            val end = if (line == to.line) minOf(to.col, rowTo) else rowTo
            if (start > end || (start == end && !(newlines && line < to.line))) continue
            val base = engine.locate(EditorPosition(line, start))
            val y = (frameRow + row) * lineHeight
            if (base.line != frameRow + row) continue
            val stop = engine.locate(EditorPosition(line, end))
            val right = if (stop.line == base.line) stop.col.toFloat() else base.col + (end - start).toFloat()
            val extra = if (newlines && line < to.line && end == rowTo) 0.6f else 0f
            canvas.drawRect(gutterWidth + base.col * cellWidth, y.toFloat(), gutterWidth + (right + extra) * cellWidth, (y + lineHeight).toFloat(), fill)
        }
    }

    private fun drawSelection(canvas: Canvas, engine: EditorEngine, rows: Int) {
        fill.color = withAlpha(theme.bracket, 0x80)
        paintRange(canvas, engine, rows, state.start, state.end, newlines = true)
    }

    private fun drawMatches(canvas: Canvas, engine: EditorEngine, rows: Int) {
        if (matches.isEmpty() || rows == 0) return
        val firstLine = rowInt(0, LINE)
        val lastLine = rowInt(rows - 1, LINE)
        // Procura binária da primeira ocorrência visível.
        var low = 0
        var high = matches.size / 4
        while (low < high) {
            val middle = (low + high) / 2
            if (matches[middle * 4 + 2] < firstLine) low = middle + 1 else high = middle
        }
        var index = low
        while (index < matches.size / 4 && matches[index * 4] <= lastLine) {
            fill.color = withAlpha(theme.todo, if (index == currentMatch) 0x90 else 0x40)
            paintRange(canvas, engine, rows, EditorPosition(matches[index * 4], matches[index * 4 + 1]), EditorPosition(matches[index * 4 + 2], matches[index * 4 + 3]), newlines = false)
            index++
        }
    }

    private fun drawBrackets(canvas: Canvas, engine: EditorEngine) {
        if (state.bracketOpen.line < 0) return
        for (position in listOf(state.bracketOpen, state.bracketClose)) {
            val at = engine.locate(position)
            if (at.line < frameRow || at.line > frameRow + frame[0]) continue
            val left = gutterWidth + at.col * cellWidth
            val top = (at.line * lineHeight).toFloat()
            fill.color = theme.bracket
            canvas.drawRoundRect(left, top, left + cellWidth, top + lineHeight, 2 * density, 2 * density, fill)
        }
    }

    private fun drawFoldMark(canvas: Canvas, engine: EditorEngine, row: Int) {
        val at = engine.locate(EditorPosition(rowInt(row, LINE), rowInt(row, TO)))
        val left = gutterWidth + (at.col + 1) * cellWidth
        val top = (frameRow + row) * lineHeight + lineHeight * 0.2f
        fill.color = withAlpha(theme.muted, 0x50)
        canvas.drawRoundRect(left, top, left + 3 * cellWidth, top + lineHeight * 0.6f, 4 * density, 4 * density, fill)
        textPaint.color = theme.foreground
        textPaint.typeface = regular
        canvas.drawText("…", left + cellWidth, (frameRow + row) * lineHeight + baseline, textPaint)
    }

    private fun drawComposing(canvas: Canvas, engine: EditorEngine) {
        if (composingStart < 0 || composing.isEmpty()) return
        val from = engine.locate(engine.positionOf(composingStart))
        val to = engine.locate(state.cursor)
        if (from.line != to.line) return
        fill.color = theme.foreground
        val y = (from.line + 1) * lineHeight - 2 * density
        canvas.drawRect(gutterWidth + from.col * cellWidth, y, gutterWidth + to.col * cellWidth, y + density, fill)
    }

    private fun drawCursor(canvas: Canvas, engine: EditorEngine) {
        if (!isFocused) return
        val elapsed = SystemClock.uptimeMillis() - blinkFrom
        val phase = elapsed % (2 * BLINK_MILLIS)
        if (isWindowVisible()) postInvalidateDelayed(BLINK_MILLIS - phase % BLINK_MILLIS)
        if (phase >= BLINK_MILLIS) return
        val at = engine.locate(state.cursor)
        fill.color = theme.foreground
        val left = gutterWidth + at.col * cellWidth
        canvas.drawRect(left - density * 0.4f, (at.line * lineHeight).toFloat(), left + density * 1.4f, ((at.line + 1) * lineHeight).toFloat(), fill)
    }

    private fun isWindowVisible() = windowVisibility == VISIBLE && isShown

    private fun drawGutter(canvas: Canvas, rows: Int) {
        val left = scrollX.toFloat()
        fill.color = theme.background
        canvas.drawRect(left, scrollY.toFloat(), left + gutterWidth - 4 * density, (scrollY + height).toFloat(), fill)
        if (!lineNumbers) return
        textPaint.typeface = regular
        val size = textPaint.textSize
        for (row in 0 until rows) {
            val flags = rowInt(row, FLAGS)
            if (flags and FIRST_PART == 0) continue
            val line = rowInt(row, LINE)
            textPaint.color = if (line == state.cursor.line) theme.foreground else theme.muted
            textPaint.textSize = size * 0.86f
            val number = (line + 1).toString()
            val right = left + gutterWidth - 20 * density
            canvas.drawText(number, right - textPaint.measureText(number), (frameRow + row) * lineHeight + baseline, textPaint)
            if (flags and FOLDABLE != 0) drawFoldArrow(canvas, right + 8 * density, (frameRow + row + 0.5f) * lineHeight, flags and FOLDED != 0)
        }
        textPaint.textSize = size
    }

    private fun drawFoldArrow(canvas: Canvas, x: Float, y: Float, closed: Boolean) {
        val size = 3.2f * density
        arrow.reset()
        if (closed) { arrow.moveTo(x - size / 2, y - size); arrow.lineTo(x + size / 2, y); arrow.lineTo(x - size / 2, y + size) }
        else { arrow.moveTo(x - size, y - size / 2); arrow.lineTo(x, y + size / 2); arrow.lineTo(x + size, y - size / 2) }
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 1.3f * density
        fill.color = theme.muted
        canvas.drawPath(arrow, fill)
        fill.style = Paint.Style.FILL
    }

    private fun handlePoint(engine: EditorEngine, handle: Handle): Pair<Float, Float> {
        val position = when (handle) { Handle.START -> state.start; Handle.END -> state.end; Handle.CURSOR -> state.cursor }
        val at = engine.locate(position)
        val shift = when (handle) { Handle.START -> -1f; Handle.END -> 1f; Handle.CURSOR -> 0f } * HANDLE_DP * density
        return gutterWidth + at.col * cellWidth + shift to (at.line + 1) * lineHeight + HANDLE_DP * density * if (handle == Handle.CURSOR) 1.42f else 1f
    }

    private fun visibleHandles(): List<Handle> = when {
        state.hasSelection -> listOf(Handle.START, Handle.END)
        showCursorHandle && isFocused -> listOf(Handle.CURSOR)
        else -> emptyList()
    }

    private fun drawHandles(canvas: Canvas, engine: EditorEngine) {
        fill.color = theme.keyword
        for (handle in visibleHandles()) {
            val (x, y) = handlePoint(engine, handle)
            if (x >= scrollX + gutterWidth - HANDLE_DP * density) drawDrop(canvas, handle, x, y)
        }
    }

    /** Gota com o bico na ponta do texto. */
    private fun drawDrop(canvas: Canvas, handle: Handle, x: Float, y: Float) {
        val radius = HANDLE_DP * density
        canvas.drawCircle(x, y, radius, fill)
        when (handle) {
            Handle.START -> canvas.drawRect(x, y - radius, x + radius, y, fill)
            Handle.END -> canvas.drawRect(x - radius, y - radius, x, y, fill)
            Handle.CURSOR -> {
                drop.rewind()
                drop.moveTo(x, y - radius * 1.42f)
                drop.lineTo(x + radius * 0.71f, y - radius * 0.71f)
                drop.lineTo(x - radius * 0.71f, y - radius * 0.71f)
                drop.close()
                canvas.drawPath(drop, fill)
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Int) = (color and 0xFFFFFF) or (alpha shl 24)

    // ------------------------------------------------------------ sugestões

    fun showSuggestions() {
        suggestions = engine?.complete(MAX_SUGGESTIONS).orEmpty()
        selectedSuggestion = 0
        suggestionScroll = 0
        invalidate()
    }

    private fun refreshSuggestions() {
        if (engine == null || !isFocused || state.hasSelection) hideSuggestions() else showSuggestions()
    }

    fun hideSuggestions() {
        removeCallbacks(updateSuggestions)
        if (suggestions.isEmpty()) return
        suggestions = emptyList()
        popup.setEmpty()
        invalidate()
    }

    private fun accept(index: Int) {
        val suggestion = suggestions.getOrNull(index) ?: return
        finishComposing()
        hideSuggestions()
        edit { it.accept(suggestion) }
        // O teclado tem a palavra antiga em memória: recomeça com o texto novo.
        restartInput()
    }

    private val rowHeight get() = (34 * density).toInt()

    private fun drawSuggestions(canvas: Canvas, engine: EditorEngine) {
        if (suggestions.isEmpty()) return
        val at = engine.locate(state.cursor)
        val prefix = engine.completionPrefix.length
        val below = (at.line + 1) * lineHeight - scrollY
        val above = at.line * lineHeight - scrollY
        val spaceBelow = height - below
        val up = spaceBelow < 3 * rowHeight && above > spaceBelow
        val shown = minOf(suggestions.size, VISIBLE_SUGGESTIONS, max(1, (if (up) above else spaceBelow) / rowHeight))
        suggestionScroll = suggestionScroll.coerceIn(0, suggestions.size - shown)
        val popupWidth = minOf(width - (16 * density).toInt(), (320 * density).toInt())
        val left = (gutterWidth + (at.col - prefix) * cellWidth - scrollX - 30 * density).toInt().coerceIn((8 * density).toInt(), max((8 * density).toInt(), width - popupWidth - (8 * density).toInt()))
        val top = if (up) above - shown * rowHeight else below
        popup.set(left, top, left + popupWidth, top + shown * rowHeight)

        canvas.save()
        canvas.translate(scrollX.toFloat(), scrollY.toFloat())
        val radius = 8 * density
        fill.color = theme.gutterBackground
        fill.setShadowLayer(8 * density, 0f, 2 * density, 0x66000000)
        canvas.drawRoundRect(popup.left.toFloat(), popup.top.toFloat(), popup.right.toFloat(), popup.bottom.toFloat(), radius, radius, fill)
        fill.clearShadowLayer()
        canvas.clipRect(popup)
        val size = textPaint.textSize
        for (row in 0 until shown) {
            val index = suggestionScroll + row
            val item = suggestions[index]
            val y = popup.top + row * rowHeight
            if (index == selectedSuggestion) {
                fill.color = withAlpha(theme.bracket, 0x70)
                canvas.drawRoundRect(popup.left + 3 * density, y + 2 * density, popup.right - 3 * density, y + rowHeight - 2 * density, 6 * density, 6 * density, fill)
            }
            val (letter, color) = when (item.kind) {
                0 -> "k" to theme.keyword
                1 -> "ƒ" to theme.function
                2 -> "C" to theme.type
                3 -> "x" to theme.variable
                else -> "▭" to theme.string
            }
            val textY = y + rowHeight / 2f + 5 * density
            textPaint.typeface = bold
            textPaint.textSize = 12.5f * density
            textPaint.color = color
            canvas.drawText(letter, popup.left + 14 * density, textY, textPaint)
            textPaint.typeface = regular
            textPaint.textSize = 14 * density
            textPaint.color = theme.foreground
            val detailWidth = if (item.detail.isEmpty()) 0f else { textPaint.textSize = 11 * density; minOf(textPaint.measureText(item.detail), popupWidth * 0.4f) }
            textPaint.textSize = 14 * density
            val room = popupWidth - 48 * density - detailWidth
            canvas.drawText(item.label, 0, textPaint.breakText(item.label, true, room, null), popup.left + 34 * density, textY, textPaint)
            if (detailWidth > 0) {
                textPaint.textSize = 11 * density
                textPaint.color = theme.muted
                canvas.drawText(item.detail, 0, textPaint.breakText(item.detail, true, detailWidth + 1, null), popup.right - 10 * density - detailWidth, textY, textPaint)
            }
        }
        textPaint.textSize = size
        canvas.restore()
    }

    private fun popupTouch(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (suggestions.isEmpty() || !popup.contains(event.x.toInt(), event.y.toInt())) return false
            popupTouchY = event.y
            popupMoved = false
            return true
        }
        if (popupTouchY < 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val rows = ((popupTouchY - event.y) / rowHeight).toInt()
                if (rows != 0) { suggestionScroll += rows; popupTouchY -= rows * rowHeight; popupMoved = true; invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                popupTouchY = -1f
                if (!popupMoved) accept(suggestionScroll + (event.y.toInt() - popup.top) / rowHeight)
            }
            MotionEvent.ACTION_CANCEL -> popupTouchY = -1f
        }
        return true
    }

    private fun popupKey(keyCode: Int): Boolean {
        if (suggestions.isEmpty()) return false
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> selectedSuggestion = (selectedSuggestion + 1) % suggestions.size
            KeyEvent.KEYCODE_DPAD_UP -> selectedSuggestion = (selectedSuggestion + suggestions.size - 1) % suggestions.size
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_TAB -> { accept(selectedSuggestion); return true }
            KeyEvent.KEYCODE_ESCAPE -> { hideSuggestions(); return true }
            else -> return false
        }
        if (selectedSuggestion < suggestionScroll) suggestionScroll = selectedSuggestion
        val shown = max(1, popup.height() / rowHeight)
        if (selectedSuggestion >= suggestionScroll + shown) suggestionScroll = selectedSuggestion - shown + 1
        invalidate()
        return true
    }

    // ------------------------------------------------------------ toque

    private fun positionAt(x: Float, y: Float): EditorPosition {
        val row = floor((y + scrollY) / lineHeight).toInt().coerceAtLeast(0)
        val column = floor((x + scrollX - gutterWidth) / cellWidth + 0.5f).toInt().coerceAtLeast(0)
        return engine?.positionAt(row, column) ?: EditorPosition(0, 0)
    }

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val next = (fontSizeSp * detector.scaleFactor).coerceIn(8f, 32f)
            if (abs(next - fontSizeSp) < 0.2f) return false
            // A linha sob os dedos fica no mesmo sítio.
            val row = (scrollY + detector.focusY) / lineHeight
            fontSizeSp = next
            measureFont()
            configureEngine()
            syncState()
            scrollTo(scrollX.coerceIn(0, maxScrollX()), (row * lineHeight - detector.focusY).toInt().coerceIn(0, maxScrollY()))
            invalidate()
            return true
        }
        override fun onScaleEnd(detector: ScaleGestureDetector) { client?.onFontSizeChanged(fontSizeSp) }
    }).apply { isQuickScaleEnabled = false }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean { scroller.forceFinished(true); return true }

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            performClick()
            if (event.x < gutterWidth) {
                val line = positionAt(event.x, event.y).line
                edit { it.run(EditorCommand.TOGGLE_FOLD, line) }
                clampScroll()
                return true
            }
            menu.finish()
            moveCursor(positionAt(event.x, event.y))
            showCursorHandle = true
            showKeyboard()
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            if (event.x < gutterWidth) return true
            selectWordAt(event)
            menu.show()
            return true
        }

        override fun onLongPress(event: MotionEvent) {
            if (scale.isInProgress || event.x < gutterWidth) return
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            selectWordAt(event)
            requestFocus()
            if (!state.hasSelection) { showCursorHandle = true; menu.show(); return }
            anchor = state.start to state.end
            dragging = Handle.END
            dragDx = 0f
            dragDy = 0f
            dragX = event.x
            dragY = event.y
            menu.hide()
        }

        override fun onScroll(first: MotionEvent?, event: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scale.isInProgress) return true
            menu.hideBriefly()
            // Um gesto quase vertical não desvia o texto para o lado.
            val total = first?.let { abs(event.x - it.x) to abs(event.y - it.y) }
            val horizontal = if (total != null && total.second > total.first * 1.7f) 0f else dx
            scrollTo((scrollX + horizontal).toInt().coerceIn(0, maxScrollX()), (scrollY + dy).toInt().coerceIn(0, maxScrollY()))
            return true
        }

        override fun onFling(first: MotionEvent?, event: MotionEvent, vx: Float, vy: Float): Boolean {
            val horizontal = if (abs(vy) > abs(vx) * 1.7f) 0f else vx
            scroller.fling(scrollX, scrollY, -horizontal.toInt(), -vy.toInt(), 0, maxScrollX(), 0, maxScrollY())
            postInvalidateOnAnimation()
            return true
        }
    })

    private fun selectWordAt(event: MotionEvent) {
        finishComposing()
        val position = positionAt(event.x, event.y)
        edit { it.selectWordAt(position) }
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val engine = engine ?: return false
        if (popupTouch(event)) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
            dragging = visibleHandles().minByOrNull { handleDistance(engine, it, event) }?.takeIf { handleDistance(engine, it, event) < 26 * density }
            dragging?.let { handle ->
                val at = engine.locate(when (handle) { Handle.START -> state.start; Handle.END -> state.end; Handle.CURSOR -> state.cursor })
                dragDx = event.x - (gutterWidth + at.col * cellWidth - scrollX)
                dragDy = event.y - ((at.line + 0.5f) * lineHeight - scrollY)
                dragX = event.x
                dragY = event.y
            }
        }
        val handle = dragging
        if (handle != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val slop = 6 * density
                    if (anchor == null || abs(event.x - dragX) > slop || abs(event.y - dragY) > slop) {
                        dragX = event.x
                        dragY = event.y
                        moveDrag()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    stopDrag()
                    gestures.onTouchEvent(MotionEvent.obtain(event).also { it.action = MotionEvent.ACTION_CANCEL })
                    if (state.hasSelection || handle == Handle.CURSOR) menu.show()
                }
            }
            return true
        }
        scale.onTouchEvent(event)
        if (event.pointerCount == 1) gestures.onTouchEvent(event)
        return true
    }

    private fun handleDistance(engine: EditorEngine, handle: Handle, event: MotionEvent): Float {
        val (x, y) = handlePoint(engine, handle)
        return abs(x - scrollX - event.x) + abs(y - scrollY - event.y)
    }

    private fun stopDrag() {
        dragging = null
        anchor = null
        removeCallbacks(edgeScroll)
        lens.hide()
    }

    private fun moveDrag() {
        val engine = engine ?: return
        val handle = dragging ?: return
        menu.hide()
        val x = dragX - dragDx
        val y = dragY - dragDy
        val target = positionAt(x, y)
        val start = state.start
        val end = state.end
        val cursor = state.cursor
        val first = anchor
        finishComposing()
        when {
            first != null -> {
                engine.selectWordAt(target)
                engine.read(state)
                val from = minOf(first.first, state.start)
                val to = maxOf(first.second, state.end)
                // O cursor fica do lado do dedo, para o texto deslizar atrás dele.
                if (target < first.first) engine.select(to, from) else engine.select(from, to)
            }
            handle == Handle.CURSOR -> engine.select(target)
            handle == Handle.START -> if (target < end) engine.select(end, target) else if (target > end) { engine.select(end, target); dragging = Handle.END }
            else -> if (target > start) engine.select(start, target) else if (target < start) { engine.select(start, target); dragging = Handle.START }
        }
        syncState()
        if (state.cursor != cursor && Build.VERSION.SDK_INT >= 27) performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE)
        lens.show(x, y)
        blinkFrom = SystemClock.uptimeMillis()
        removeCallbacks(edgeScroll)
        if (edgeStep() != 0) postDelayed(edgeScroll, EDGE_SCROLL_MILLIS)
        notifyInput()
        client?.onCursorMoved()
        invalidate()
    }

    /** Pixels a andar com o dedo parado junto à borda: mais depressa quanto mais perto. */
    private fun edgeStep(): Int {
        val zone = 1.5f * lineHeight
        val step = when {
            dragY < zone -> -(lineHeight * (0.5f + (zone - dragY) / zone)).toInt()
            dragY > height - zone -> (lineHeight * (0.5f + (dragY - height + zone) / zone)).toInt()
            else -> 0
        }.coerceIn(-3 * lineHeight, 3 * lineHeight)
        return (scrollY + step).coerceIn(0, maxScrollY()) - scrollY
    }

    private val edgeScroll: Runnable = object : Runnable {
        override fun run() {
            if (dragging == null) return
            val step = edgeStep()
            if (step == 0) return
            scrollTo(scrollX, scrollY + step)
            moveDrag()
        }
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_SCROLL || !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) return super.onGenericMotionEvent(event)
        val dy = event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 3 * lineHeight
        val dx = event.getAxisValue(MotionEvent.AXIS_HSCROLL) * 6 * cellWidth
        scrollTo((scrollX + dx).toInt().coerceIn(0, maxScrollX()), (scrollY - dy).toInt().coerceIn(0, maxScrollY()))
        return true
    }

    // ------------------------------------------------------------ seleção e área de transferência

    /** Nome mostrado à IA junto do código selecionado. */
    var fileName = ""

    private fun menuContent(): SelectionContent? {
        val engine = engine ?: return null
        val selected = state.hasSelection
        val from = state.start
        val to = state.end
        val lines = to.line - from.line + if (to.col > 0 || to.line == from.line) 1 else 0
        val actions = buildList {
            fun item(icon: ImageVector, label: String, run: () -> Unit) { add(SelectionAction(icon, label, run)) }
            if (selected) {
                item(IdeIcons.copy, "Copiar") { clipboardAction(android.R.id.copy) }
                item(IdeIcons.cut, "Cortar") { clipboardAction(android.R.id.cut) }
            }
            item(IdeIcons.paste, "Colar") { clipboardAction(android.R.id.paste) }
            item(IdeIcons.expand, if (selected) "Expandir" else "Selecionar") { expand() }
            menu.askAi?.takeIf { selected }?.let { ask ->
                item(IdeIcons.sparkle, "IA") {
                    val code = engine.selectedText.take(MAX_ASK).trimEnd()
                    menu.finish()
                    ask("`$fileName` (${from.line + 1}-${from.line + lines})\n```\n$code\n```")
                }
            }
            item(IdeIcons.selectAll, "Tudo") { clipboardAction(android.R.id.selectAll) }
            if (selected) {
                item(IdeIcons.search, "Localizar") {
                    val text = engine.selectedText.substringBefore('\n')
                    menu.finish()
                    client?.onFind(text)
                }
                item(IdeIcons.share, "Partilhar") { clipboard.share(engine.selectedText); menu.finish() }
            }
            item(IdeIcons.comment, "Comentar") { run(EditorCommand.LINE_COMMENT) }
            item(IdeIcons.duplicate, "Duplicar") { run(EditorCommand.DUPLICATE_LINES) }
            item(IdeIcons.indent, "Avançar") { run(EditorCommand.INDENT) }
            item(IdeIcons.outdent, "Recuar") { run(EditorCommand.INDENT, 1) }
            item(IdeIcons.arrowUp, "Subir linha") { run(EditorCommand.MOVE_LINES, -1) }
            item(IdeIcons.arrowDown, "Descer linha") { run(EditorCommand.MOVE_LINES, 1) }
            if (selected) {
                item(IdeIcons.upper, "MAIÚSCULAS") { transform { it.uppercase() } }
                item(IdeIcons.lower, "minúsculas") { transform { it.lowercase() } }
            }
            if (selected && lines > 1) item(IdeIcons.sort, "Ordenar linhas") {
                engine.select(EditorPosition(from.line, 0), if (to.col == 0) to else EditorPosition(to.line, Int.MAX_VALUE))
                transform { text ->
                    val ending = if (text.endsWith('\n')) "\n" else ""
                    text.removeSuffix("\n").split('\n').sorted().joinToString("\n") + ending
                }
            }
            item(IdeIcons.delete, if (lines > 1) "Apagar linhas" else "Apagar linha") { run(EditorCommand.DELETE_LINES) }
        }
        val handle = (2 * HANDLE_DP * density).toInt()
        return SelectionContent(
            (engine.locate(from).line * lineHeight - scrollY).coerceIn(0, height),
            ((engine.locate(to).line + 1) * lineHeight - scrollY + handle).coerceIn(0, height),
            if (selected) selectionSummary(lines, state.endOffset - state.startOffset) else null,
            actions, ::pasteText, if (selected) ::nudge else null,
        )
    }

    /** Troca o texto selecionado e deixa-o selecionado, num só passo de anular. */
    private fun transform(change: (String) -> String) = edit { engine ->
        finishComposing()
        engine.read(state)
        val from = state.startOffset
        val text = change(engine.selectedText)
        engine.insert(text)
        engine.select(engine.positionOf(from), engine.positionOf(from + text.length))
    }

    private fun expand() {
        edit { engine ->
            finishComposing()
            val range = expandSelection(engine.text, state.startOffset, state.endOffset)
            engine.select(engine.positionOf(range.first), engine.positionOf(range.last + 1))
        }
        menu.show()
    }

    /** Acerto fino de uma ponta, sem a deixar passar a outra. */
    private fun nudge(startHandle: Boolean, step: Int) = edit { engine ->
        finishComposing()
        val start = state.start
        val end = state.end
        if (startHandle) engine.select(end, start) else engine.select(start, end)
        engine.run(EditorCommand.MOVE_CHAR, step, extend = true)
        engine.read(state)
        if (!state.hasSelection) if (startHandle) engine.select(end, start) else engine.select(start, end)
    }

    private fun pasteText(text: String) {
        menu.finish()
        finishComposing()
        edit { it.insert(text.replace("\r\n", "\n")) }
    }

    fun clipboardAction(id: Int): Boolean {
        val engine = engine ?: return false
        when (id) {
            android.R.id.cut, android.R.id.copy -> {
                if (!state.hasSelection) return true
                // Só se corta o que ficou mesmo copiado.
                if (clipboard.copy(engine.selectedText) && id == android.R.id.cut) { finishComposing(); edit { it.insert("") } }
                menu.finish()
            }
            android.R.id.paste, android.R.id.pasteAsPlainText -> clipboard.text()?.let(::pasteText) ?: menu.finish()
            android.R.id.selectAll -> { run(EditorCommand.SELECT_ALL); menu.show() }
            else -> return false
        }
        return true
    }

    // ------------------------------------------------------------ pesquisa

    /** [positions]: quatro inteiros por ocorrência (linha e coluna do início e do fim). */
    fun setMatches(positions: IntArray, current: Int) {
        matches = positions
        currentMatch = current
        invalidate()
    }

    // ------------------------------------------------------------ teclado

    private val inputMethods get() = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    fun showKeyboard() { requestFocus(); inputMethods.showSoftInput(this, 0) }
    private fun restartInput() { if (isFocused) inputMethods.restartInput(this) }

    override fun onFocusChanged(gained: Boolean, direction: Int, previous: Rect?) {
        super.onFocusChanged(gained, direction, previous)
        blinkFrom = SystemClock.uptimeMillis()
        if (!gained) { finishComposing(); hideSuggestions() }
        invalidate()
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(info: EditorInfo): InputConnection {
        // VISIBLE_PASSWORD desliga a correção automática, que estragaria código.
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        info.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        info.initialSelStart = state.startOffset
        info.initialSelEnd = state.endOffset
        batchDepth = 0
        return Input()
    }

    private fun finishComposing() { composingStart = -1; composing = "" }

    private fun notifyInput() {
        if (batchDepth > 0 || !isFocused) return
        val end = if (composingStart >= 0) composingStart + composing.length else -1
        inputMethods.updateSelection(this, state.startOffset, state.endOffset, composingStart, end)
    }

    /** O texto está no motor, por isso a ligação responde a partir dele e não de um Editable. */
    private inner class Input : BaseInputConnection(this@EditorView, true) {
        override fun getTextBeforeCursor(length: Int, flags: Int): CharSequence =
            engine?.textRange((state.startOffset - length.coerceIn(0, MAX_CONTEXT)).coerceAtLeast(0), state.startOffset).orEmpty()

        override fun getTextAfterCursor(length: Int, flags: Int): CharSequence =
            engine?.textRange(state.endOffset, state.endOffset + length.coerceIn(0, MAX_CONTEXT)).orEmpty()

        override fun getSelectedText(flags: Int): CharSequence? = if (state.hasSelection) engine?.selectedText else null

        override fun getExtractedText(request: ExtractedTextRequest, flags: Int): ExtractedText? {
            val engine = engine ?: return null
            val from = (state.startOffset - MAX_CONTEXT).coerceAtLeast(0)
            return ExtractedText().apply {
                text = engine.textRange(from, state.endOffset + MAX_CONTEXT)
                startOffset = from
                partialStartOffset = -1
                partialEndOffset = -1
                selectionStart = state.startOffset - from
                selectionEnd = state.endOffset - from
            }
        }

        override fun getCursorCapsMode(modes: Int) = 0

        /** Troca o texto em composição escrevendo só o que mudou. */
        private fun replaceComposing(text: String) {
            val engine = engine ?: return
            if (composingStart < 0) {
                if (text.isNotEmpty()) typeText(text)
                return
            }
            var common = composing.commonPrefixWith(text).length
            if (common > 0 && Character.isHighSurrogate(text[common - 1])) common--
            val from = composingStart + common
            val to = composingStart + composing.length
            val rest = text.substring(common)
            if (from == to && rest.isEmpty()) return
            if (from == to && state.startOffset == to && !state.hasSelection) typeText(rest)
            else edit(suggest = rest.lastOrNull()?.isLetterOrDigit() == true) { engine.replace(from, to, rest, typing = true) }
        }

        override fun setComposingText(text: CharSequence, position: Int): Boolean {
            val value = text.toString()
            val start = if (composingStart >= 0) composingStart else state.startOffset
            beginBatchEdit()
            replaceComposing(value)
            // Parênteses e indentação automáticos mudam o texto: aí a composição termina.
            val matches = value.isNotEmpty() && engine?.textRange(start, start + value.length) == value && state.endOffset == start + value.length
            composingStart = if (matches) start else -1
            composing = if (matches) value else ""
            endBatchEdit()
            return true
        }

        override fun commitText(text: CharSequence, position: Int): Boolean {
            beginBatchEdit()
            replaceComposing(text.toString())
            finishComposing()
            endBatchEdit()
            return true
        }

        override fun finishComposingText(): Boolean { finishComposing(); invalidate(); return true }

        override fun setComposingRegion(start: Int, end: Int): Boolean {
            val from = minOf(start, end)
            val to = maxOf(start, end)
            // Só a palavra que acaba no cursor pode voltar a ser composta.
            if (to != state.endOffset || state.hasSelection || from == to || to - from > 100) { finishComposing(); return true }
            composingStart = from
            composing = engine?.textRange(from, to).orEmpty()
            invalidate()
            return true
        }

        override fun deleteSurroundingText(before: Int, after: Int): Boolean {
            val engine = engine ?: return false
            finishComposing()
            if (before == 1 && after == 0 && !state.hasSelection) { this@EditorView.run(EditorCommand.BACKSPACE); return true }
            edit {
                if (after > 0) engine.replace(state.endOffset, state.endOffset + after, "", typing = true)
                if (before > 0) engine.replace((state.startOffset - before).coerceAtLeast(0), state.startOffset, "", typing = true)
            }
            return true
        }

        override fun deleteSurroundingTextInCodePoints(before: Int, after: Int): Boolean {
            val left = getTextBeforeCursor(before * 2, 0)
            val right = getTextAfterCursor(after * 2, 0)
            val from = if (before >= Character.codePointCount(left, 0, left.length)) left.length else left.length - Character.offsetByCodePoints(left, left.length, -before)
            val to = if (after >= Character.codePointCount(right, 0, right.length)) right.length else Character.offsetByCodePoints(right, 0, after)
            return deleteSurroundingText(from, to)
        }

        override fun setSelection(start: Int, end: Int): Boolean {
            finishComposing()
            edit { it.select(it.positionOf(start), it.positionOf(end)) }
            return true
        }

        override fun beginBatchEdit(): Boolean { batchDepth++; return true }
        override fun endBatchEdit(): Boolean {
            if (batchDepth > 0 && --batchDepth == 0) notifyInput()
            return batchDepth > 0
        }

        override fun performContextMenuAction(id: Int) = clipboardAction(id)
        override fun performEditorAction(action: Int): Boolean { finishComposing(); typeText("\n"); return true }
        override fun performPrivateCommand(action: String?, data: Bundle?) = false

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) finishComposing()
            return super.sendKeyEvent(event)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val command = event.isCtrlPressed || event.isMetaPressed
        val shift = event.isShiftPressed
        val alt = event.isAltPressed
        if (!command && !alt && popupKey(keyCode)) return true
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> run(if (command) EditorCommand.MOVE_WORD else EditorCommand.MOVE_CHAR, -1, shift)
            KeyEvent.KEYCODE_DPAD_RIGHT -> run(if (command) EditorCommand.MOVE_WORD else EditorCommand.MOVE_CHAR, 1, shift)
            KeyEvent.KEYCODE_DPAD_UP -> when {
                alt && shift -> run(EditorCommand.DUPLICATE_LINES)
                alt -> run(EditorCommand.MOVE_LINES, -1)
                else -> run(EditorCommand.MOVE_ROW, -1, shift)
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> when {
                alt && shift -> run(EditorCommand.DUPLICATE_LINES)
                alt -> run(EditorCommand.MOVE_LINES, 1)
                else -> run(EditorCommand.MOVE_ROW, 1, shift)
            }
            KeyEvent.KEYCODE_PAGE_UP -> run(EditorCommand.MOVE_ROW, -max(1, height / lineHeight - 2), shift)
            KeyEvent.KEYCODE_PAGE_DOWN -> run(EditorCommand.MOVE_ROW, max(1, height / lineHeight - 2), shift)
            KeyEvent.KEYCODE_MOVE_HOME -> if (command) run(EditorCommand.MOVE_ROW, -state.rows, shift) else run(EditorCommand.MOVE_EDGE, 0, shift)
            KeyEvent.KEYCODE_MOVE_END -> if (command) run(EditorCommand.MOVE_ROW, state.rows, shift) else run(EditorCommand.MOVE_EDGE, 1, shift)
            KeyEvent.KEYCODE_DEL -> run(EditorCommand.BACKSPACE, if (command) 1 else 0)
            KeyEvent.KEYCODE_FORWARD_DEL -> run(EditorCommand.DELETE, if (command) 1 else 0)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> { finishComposing(); typeText("\n") }
            KeyEvent.KEYCODE_TAB -> run(EditorCommand.INDENT, if (shift) 1 else 0)
            KeyEvent.KEYCODE_ESCAPE -> { if (!state.hasSelection) return super.onKeyDown(keyCode, event); moveCursor(state.cursor) }
            else -> {
                if (command) return shortcut(keyCode, shift) || super.onKeyDown(keyCode, event)
                val codePoint = event.unicodeChar
                if (codePoint == 0 || codePoint and android.view.KeyCharacterMap.COMBINING_ACCENT != 0) return super.onKeyDown(keyCode, event)
                finishComposing()
                typeText(String(Character.toChars(codePoint)))
            }
        }
        return true
    }

    private fun shortcut(keyCode: Int, shift: Boolean): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_Z -> run(if (shift) EditorCommand.REDO else EditorCommand.UNDO)
            KeyEvent.KEYCODE_Y -> run(EditorCommand.REDO)
            KeyEvent.KEYCODE_A -> clipboardAction(android.R.id.selectAll)
            KeyEvent.KEYCODE_C -> clipboardAction(android.R.id.copy)
            KeyEvent.KEYCODE_X -> clipboardAction(android.R.id.cut)
            KeyEvent.KEYCODE_V -> clipboardAction(android.R.id.paste)
            KeyEvent.KEYCODE_D -> run(EditorCommand.DUPLICATE_LINES)
            KeyEvent.KEYCODE_K -> if (shift) run(EditorCommand.DELETE_LINES) else return false
            KeyEvent.KEYCODE_J -> run(EditorCommand.JOIN_LINES)
            KeyEvent.KEYCODE_L -> run(EditorCommand.SELECT_LINE)
            KeyEvent.KEYCODE_SLASH -> run(if (shift) EditorCommand.BLOCK_COMMENT else EditorCommand.LINE_COMMENT)
            KeyEvent.KEYCODE_SPACE -> showSuggestions()
            KeyEvent.KEYCODE_S -> client?.onSave()
            KeyEvent.KEYCODE_F -> client?.onFind(engine?.selectedText?.takeIf { '\n' !in it }.orEmpty())
            else -> return false
        }
        return true
    }

    private companion object {
        const val ROW_INTS = 7
        const val SEGMENT_INTS = 5
        const val LINE = 0
        const val FLAGS = 1
        const val SEGMENT = 2
        const val SEGMENTS = 3
        const val FROM = 4
        const val TO = 5
        const val INDENT = 6
        const val FOLDABLE = 1
        const val FOLDED = 2
        const val FIRST_PART = 4
        const val KEYWORD = 0
        const val COMMENT = 8
        const val DOC_COMMENT = 9
        const val BLINK_MILLIS = 530L
        const val SUGGESTION_DELAY_MILLIS = 60L
        const val MAX_SUGGESTIONS = 40
        const val VISIBLE_SUGGESTIONS = 6
        const val MAX_CONTEXT = 4000
        const val HANDLE_DP = 10f
        const val EDGE_SCROLL_MILLIS = 50L
        const val MAX_ASK = 20_000
    }
}
