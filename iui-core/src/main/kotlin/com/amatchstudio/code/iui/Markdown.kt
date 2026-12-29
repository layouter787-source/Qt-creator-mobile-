package com.amatchstudio.code.iui

/** Um pedaço de Markdown já compreendido. Quem desenha recebe isto e nunca o texto em bruto. */
sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Quote(val blocks: List<MdBlock>) : MdBlock
    data class Items(val ordered: Boolean, val start: Int, val items: List<MdItem>) : MdBlock
    data class Code(val language: String, val code: String, val closed: Boolean) : MdBlock
    data class Table(val columns: List<String>, val align: List<MdAlign>, val rows: List<List<String>>) : MdBlock
    data class Math(val tex: String) : MdBlock
    data object Rule : MdBlock
}

enum class MdAlign { NONE, START, CENTER, END }

data class MdItem(val blocks: List<MdBlock>, val checked: Boolean? = null)

/**
 * Lê Markdown enquanto ele chega. Com `complete = false`, o que ainda não se percebe (uma tabela sem a linha
 * de traços, uma fórmula por fechar) espera em vez de aparecer em bruto.
 */
object Markdown {
    internal class Placed(val start: Int, val block: MdBlock)

    private const val MAX_DEPTH = 8
    private val heading = Regex("^(#{1,6})\\s+(.+?)\\s*#*$")
    private val fence = Regex("^(`{3,}|~{3,})\\s*(.*)$")
    private val item = Regex("^(\\s*)([-*+•]|\\d{1,9}[.)])(\\s+)(.*)$")
    private val task = Regex("^\\[([ xX])]\\s+(.*)$", RegexOption.DOT_MATCHES_ALL)
    private val rule = Regex("^(?:-\\s*){3,}$|^(?:\\*\\s*){3,}$|^(?:_\\s*){3,}$")
    private val dashes = Regex("^:?-+:?$")
    private val unfinishedMarker = Regex("^(#{1,6}|[-*+]|\\d{1,9}[.)]?|>|\\*{2,3}|`{1,2}|~{1,2}|\\$)$")

    fun parse(text: String, complete: Boolean = true): List<MdBlock> = parseFrom(text, 0, complete).map { it.block }

    internal fun parseFrom(text: String, from: Int, complete: Boolean): List<Placed> {
        val lines = ArrayList<Line>()
        var at = from
        while (at <= text.length) {
            val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
            lines += Line(at, text.substring(at, end).trimEnd('\r'))
            if (end == text.length) break
            at = end + 1
        }
        return blocks(lines, complete, 0)
    }

    internal class Line(val start: Int, val text: String)

    private fun indent(line: String): Int {
        var width = 0
        for (c in line) when (c) { ' ' -> width++; '\t' -> width += 4; else -> return width }
        return width
    }

    private fun unindent(line: String, columns: Int): String {
        var width = 0
        var index = 0
        while (index < line.length && width < columns && (line[index] == ' ' || line[index] == '\t')) { width += if (line[index] == '\t') 4 else 1; index++ }
        return line.substring(index)
    }

    private fun startsBlock(line: String): Boolean {
        val value = line.trim()
        return heading.matches(value) || fence.matches(value) || value.startsWith(">") || value.startsWith("$$") || value.startsWith("\\[") ||
            rule.matches(value) || item.matches(line)
    }

    private fun cells(row: String): List<String> {
        val value = row.trim().removePrefix("|").let { if (it.endsWith("|") && !it.endsWith("\\|")) it.dropLast(1) else it }
        val out = ArrayList<String>()
        val cell = StringBuilder()
        var code = false
        var i = 0
        while (i < value.length) {
            val c = value[i]
            when {
                c == '\\' && value.getOrNull(i + 1) == '|' -> { cell.append('|'); i++ }
                c == '`' -> { code = !code; cell.append(c) }
                c == '|' && !code -> { out += cell.toString().trim(); cell.setLength(0) }
                else -> cell.append(c)
            }
            i++
        }
        out += cell.toString().trim()
        return out
    }

    private fun isDivider(line: String) = '-' in line && '|' in line && cells(line).all { dashes.matches(it) }

    private fun blocks(lines: List<Line>, complete: Boolean, depth: Int): List<Placed> {
        val out = ArrayList<Placed>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val value = line.text.trim()
            val start = line.start
            val last = i == lines.lastIndex
            if (value.isEmpty()) { i++; continue }
            if (!complete && last && (unfinishedMarker.matches(value) || (value.startsWith("```") && depth == 0))) break

            val opening = fence.matchEntire(value)
            if (opening != null && '`' !in opening.groupValues[2]) {
                val mark = opening.groupValues[1]
                val margin = indent(line.text)
                val body = ArrayList<String>()
                var closed = false
                i++
                while (i < lines.size) {
                    val candidate = lines[i].text.trim()
                    if (candidate.length >= mark.length && candidate.all { it == mark[0] }) { closed = true; i++; break }
                    // A cerca que fecha ainda pode estar a chegar.
                    if (!complete && i == lines.lastIndex && candidate.isNotEmpty() && candidate.all { it == mark[0] }) { i++; break }
                    body += unindent(lines[i].text, margin)
                    i++
                }
                out += Placed(start, MdBlock.Code(opening.groupValues[2].trim(), body.joinToString("\n").trimEnd('\n'), closed || complete))
                continue
            }

            val mathEnd = if (value.startsWith("$$")) "$$" else if (value.startsWith("\\[")) "\\]" else null
            if (mathEnd != null) {
                val body = StringBuilder(value.substring(2))
                var next = i + 1
                while (mathEnd !in body && next < lines.size) body.append('\n').append(lines[next++].text)
                val close = body.indexOf(mathEnd)
                if (close >= 0) {
                    out += Placed(start, MdBlock.Math(body.substring(0, close).trim()))
                    val rest = body.substring(close + 2).trim()
                    if (rest.isNotEmpty()) out += Placed(start, MdBlock.Paragraph(rest))
                    i = next
                    continue
                }
                if (!complete) break
            }

            val title = heading.matchEntire(value)
            if (title != null) { out += Placed(start, MdBlock.Heading(title.groupValues[1].length, settled(title.groupValues[2], complete || !last))); i++; continue }
            if (rule.matches(value)) { out += Placed(start, MdBlock.Rule); i++; continue }

            if (value.startsWith(">") && depth < MAX_DEPTH) {
                val inner = ArrayList<Line>()
                while (i < lines.size && lines[i].text.trim().startsWith(">")) { inner += Line(lines[i].start, lines[i].text.trim().drop(1).removePrefix(" ")); i++ }
                out += Placed(start, MdBlock.Quote(blocks(inner, complete || i < lines.size, depth + 1).map { it.block }))
                continue
            }

            if ('|' in value) {
                if (i + 1 < lines.size && isDivider(lines[i + 1].text) && (complete || i + 1 < lines.lastIndex)) {
                    val columns = cells(value)
                    val align = cells(lines[i + 1].text).map {
                        when { it.startsWith(":") && it.endsWith(":") -> MdAlign.CENTER; it.endsWith(":") -> MdAlign.END; it.startsWith(":") -> MdAlign.START; else -> MdAlign.NONE }
                    }
                    val rows = ArrayList<List<String>>()
                    i += 2
                    while (i < lines.size && '|' in lines[i].text) {
                        // Uma linha a meio de chegar mudaria a largura das colunas a cada letra.
                        if (complete || i < lines.lastIndex) rows += cells(lines[i].text).let { row -> List(columns.size) { row.getOrElse(it) { "" } } }
                        i++
                    }
                    out += Placed(start, MdBlock.Table(columns, List(columns.size) { align.getOrElse(it) { MdAlign.NONE } }, rows))
                    continue
                }
                if (!complete && value.startsWith("|") && i + 1 >= lines.lastIndex) break
            }

            if (item.matches(line.text) && depth < MAX_DEPTH) {
                val first = item.matchEntire(line.text)!!
                val margin = indent(first.groupValues[1])
                val ordered = first.groupValues[2][0].isDigit()
                val items = ArrayList<MdItem>()
                while (i < lines.size) {
                    val match = item.matchEntire(lines[i].text) ?: break
                    if (indent(match.groupValues[1]) !in margin..margin + 1 || match.groupValues[2][0].isDigit() != ordered || rule.matches(lines[i].text.trim())) break
                    val content = indent(match.groupValues[1]) + match.groupValues[2].length + match.groupValues[3].length.coerceAtMost(4)
                    val inner = arrayListOf(Line(lines[i].start, match.groupValues[4]))
                    i++
                    while (i < lines.size) {
                        val text = lines[i].text
                        if (text.isBlank()) {
                            val following = (i + 1 until lines.size).firstOrNull { lines[it].text.isNotBlank() } ?: break
                            if (indent(lines[following].text) <= margin + 1) break
                            inner += Line(lines[i].start, "")
                        } else if (indent(text) > margin + 1) {
                            inner += Line(lines[i].start, unindent(text, content))
                        } else if (startsBlock(text) || inner.last().text.isBlank() || '|' in text) {
                            break
                        } else inner += Line(lines[i].start, text.trim())
                        i++
                    }
                    val done = complete || i < lines.size
                    val mark = task.matchEntire(inner[0].text)
                    if (mark != null) inner[0] = Line(inner[0].start, mark.groupValues[2])
                    items += MdItem(blocks(inner, done, depth + 1).map { it.block }, mark?.let { it.groupValues[1] != " " })
                    val following = (i until lines.size).firstOrNull { lines[it].text.isNotBlank() } ?: break
                    // Uma linha em branco entre pontos não parte a lista.
                    val again = item.matchEntire(lines[following].text) ?: break
                    if (indent(again.groupValues[1]) !in margin..margin + 1 || again.groupValues[2][0].isDigit() != ordered) break
                    i = following
                }
                out += Placed(start, MdBlock.Items(ordered, first.groupValues[2].dropLast(1).toIntOrNull() ?: 1, items))
                continue
            }

            val paragraph = StringBuilder(value)
            var hard = line.text.endsWith("  ") || value.endsWith("\\")
            i++
            while (i < lines.size) {
                val next = lines[i]
                if (next.text.isBlank() || startsBlock(next.text)) break
                if ('|' in next.text && i + 1 < lines.size && isDivider(lines[i + 1].text)) break
                if (!complete && i == lines.lastIndex && (next.text.trim().startsWith("|") || unfinishedMarker.matches(next.text.trim()))) break
                if (hard && paragraph.endsWith("\\")) paragraph.setLength(paragraph.length - 1)
                paragraph.append('\n').append(next.text.trim())
                hard = next.text.endsWith("  ") || next.text.endsWith("\\")
                i++
            }
            out += Placed(start, MdBlock.Paragraph(settled(paragraph.toString(), complete || i < lines.size)))
        }
        return out
    }

    /** Fecha a formatação que ainda não acabou de chegar, para não se verem os asteriscos. */
    fun settled(text: String, complete: Boolean): String {
        if (complete) return text
        var value = text
        val link = value.lastIndexOf('[')
        if (link >= 0 && Regex("^\\[[^\\]\\n]*(](\\([^)\\n]*)?)?$").matches(value.substring(link))) value = value.substring(0, link) + value.substring(link + 1).substringBefore(']')
        val formula = maxOf(value.lastIndexOf("\\("), 0).takeIf { value.startsWith("\\(", it) && value.indexOf("\\)", it) < 0 }
        if (formula != null) value = value.substring(0, formula)
        if (value.count { it == '`' } % 2 == 1) return if (value.endsWith("`")) value.dropLast(1) else "$value`"
        val plain = value.replace(Regex("`[^`]*`"), "")
        if (Regex("\\*\\*").findAll(plain).count() % 2 == 1) {
            value = value.trimEnd('*').let { if (it.length < value.length && Regex("\\*\\*").findAll(it).count() % 2 == 0) it else it.trimEnd() + "**" }
        } else if (value.endsWith("*") && !value.endsWith("**") && plain.count { it == '*' } % 2 == 1) value = value.dropLast(1)
        return value
    }
}

/**
 * A mesma leitura, sem repetir trabalho: quando o texto só cresceu, os blocos já fechados são os mesmos
 * objetos, e o ecrã não os volta a desenhar.
 */
class MarkdownStream {
    private var text = ""
    private var placed: List<Markdown.Placed> = emptyList()
    private var wasComplete = false

    fun update(next: String, complete: Boolean): List<MdBlock> {
        if (next == text && complete == wasComplete && placed.isNotEmpty()) return placed.map { it.block }
        // Os dois últimos blocos ainda podem mudar com o que chega.
        val keep = if (placed.size > 2 && next.startsWith(text)) placed.dropLast(2) else emptyList()
        val from = if (keep.isEmpty()) 0 else placed[keep.size].start
        val safe = keep.isEmpty() || keep.last().start < from
        val fresh = if (safe) keep + Markdown.parseFrom(next, from, complete) else Markdown.parseFrom(next, 0, complete)
        val old = placed.associateBy { it.start }
        placed = fresh.map { item -> old[item.start]?.takeIf { it.block == item.block } ?: item }
        text = next
        wasComplete = complete
        return placed.map { it.block }
    }
}
