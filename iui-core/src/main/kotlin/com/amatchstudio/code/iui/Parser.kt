package com.amatchstudio.code.iui

/**
 * Compilador do QDL (Qt Declarative Language), inspirado no DIL do Intelligent UI do ChatGPT:
 * Markdown para texto, tags JSX para componentes do catalogo e `{ ... }` para estado e logica.
 *
 * ```
 * ## Plano da equipe
 * Arraste para ver o **preco mensal**.
 * {@state seats = 8}
 * {@let price = seats * 29}
 * <box border padding=3 gap=2>
 *   <slider min=1 max=50 value={seats} onChange={seats = $value}/>
 *   <title size="xl">${price}/mes</title>
 * </box>
 * ```
 *
 * Feito para STREAMING: [parse] com `complete = false` corta o texto na ultima construcao completa
 * (tag, `{...}` ou bloco incompleto e descartado), fecha sozinho elementos abertos que ja tem
 * conteudo e mantem texto parcial. Chamar de novo com mais texto nunca falha.
 */
object Qdl {
    const val MAX_NODES = 800
    const val MAX_DEPTH = 24

    fun parse(source: String, complete: Boolean = true): ParseResult = QdlParser(source, complete).parse()
}

private sealed class Stop {
    object None : Stop()
    data class CloseTag(val name: String) : Stop()
    object IfBranch : Stop()
    object EachEnd : Stop()
}

private enum class RawKind { QUOTED, BRACED, BARE, FLAG }

private data class RawProp(val name: String, val kind: RawKind, val text: String)

private data class TagInfo(val name: String, val props: List<RawProp>, val selfClosing: Boolean, val end: Int)

private val HEADING = Regex("^(#{1,6})\\s+")
private val BULLET = Regex("^[-*]\\s+")
private val TASK = Regex("^\\[([ xX])]\\s+")
private val ORDERED = Regex("^(\\d{1,3})[.)]\\s+")
private val EACH_HEADER = Regex("^(.*?)\\s+as\\s+([A-Za-z_$][A-Za-z0-9_$]*)(?:\\s*,\\s*([A-Za-z_$][A-Za-z0-9_$]*))?$", RegexOption.DOT_MATCHES_ALL)
private val NAME = Regex("[A-Za-z_]\\w*")
private val VALUE = Regex("\\{([A-Za-z_][A-Za-z0-9_]*)\\}")
private val TABLE_LINE = Regex("^\\|?[\\s:|-]*-[\\s:|-]*$")
private val NAME_ASSIGN = Regex("^([A-Za-z_$][A-Za-z0-9_$]*)\\s*=\\s*(.+)$", RegexOption.DOT_MATCHES_ALL)

internal class QdlParser(private val src: String, private val complete: Boolean) {
    private var pos = 0
    private var nodeCount = 0
    private var depth = 0
    private val diagnostics = ArrayList<Diagnostic>()
    private val declared = HashSet<String>()

    fun parse(): ParseResult {
        val nodes = parseNodes(inline = false, stop = Stop.None)
        return ParseResult(nodes, diagnostics, complete)
    }

    private fun diag(code: String, message: String) {
        if (diagnostics.size < 50) diagnostics += Diagnostic(code, message)
    }

    private fun count(): Boolean {
        nodeCount++
        if (nodeCount > Qdl.MAX_NODES) {
            if (nodeCount == Qdl.MAX_NODES + 1) diag("too_many_nodes", "limite de ${Qdl.MAX_NODES} elementos atingido")
            pos = src.length
            return false
        }
        return true
    }

    // ---------------------------------------------------------------- varredura de nos

    private fun parseNodes(inline: Boolean, stop: Stop): List<Node> {
        val out = ArrayList<Node>()
        val buffer = Buffer(inline, out)
        if (++depth > Qdl.MAX_DEPTH) {
            diag("too_deep", "aninhamento acima de ${Qdl.MAX_DEPTH} niveis")
            pos = src.length
            depth--
            return out
        }
        try {
            while (pos < src.length) {
                if (atStop(stop)) break
                val c = src[pos]
                when {
                    c == '\\' && pos + 1 < src.length && src[pos + 1] in "{}<\\" -> {
                        buffer.addLiteral(src[pos + 1].toString())
                        pos += 2
                    }
                    !inline && lineStart() && src.startsWith("```", pos) -> {
                        buffer.flushAll()
                        parseFence(out)
                    }
                    c == '{' -> handleBrace(inline, buffer, out)
                    c == '<' -> handleAngle(inline, buffer, out)
                    else -> {
                        var end = pos
                        while (end < src.length && src[end] != '\\' && src[end] != '{' && src[end] != '<') {
                            end++
                            if (src[end - 1] == '\n') break
                        }
                        if (end == pos) end = pos + 1
                        buffer.addLiteral(src.substring(pos, end))
                        pos = end
                    }
                }
            }
            buffer.flushAll()
        } finally {
            depth--
        }
        return out
    }

    private fun lineStart() = pos == 0 || src[pos - 1] == '\n'

    private fun atStop(stop: Stop): Boolean = when (stop) {
        Stop.None -> false
        is Stop.CloseTag -> closeTagEnd(pos, stop.name) >= 0
        Stop.IfBranch -> src.startsWith("{:else", pos) || src.startsWith("{/if}", pos)
        Stop.EachEnd -> src.startsWith("{/each}", pos)
    }

    /** Se em [at] ha `</nome>` completo, devolve o indice logo depois do `>`; senao -1. */
    private fun closeTagEnd(at: Int, name: String): Int {
        if (!src.startsWith("</$name", at)) return -1
        var i = at + 2 + name.length
        while (i < src.length && src[i] == ' ') i++
        return if (i < src.length && src[i] == '>') i + 1 else -1
    }

    // ---------------------------------------------------------------- chaves { ... }

    private fun handleBrace(inline: Boolean, buffer: Buffer, out: MutableList<Node>) {
        val end = findMatchingBrace(pos)
        if (end < 0) {
            // Construcao ainda nao terminou de chegar (streaming) ou chave solta.
            diag("unterminated_braced_value", "chave sem fechar")
            if (complete) {
                buffer.addLiteral("{")
                pos++
            } else {
                pos = src.length
            }
            return
        }
        val inner = src.substring(pos + 1, end).trim()
        val start = pos
        pos = end + 1
        when {
            // Entre crases, {x} é código a não ser que x exista; e {} nunca é uma expressão.
            inner.isEmpty() || (NAME.findAll(inner).none { it.value in declared } && !inner.startsWith("@") && !inner.startsWith("#") && src.substring(src.lastIndexOf('\n', start) + 1, start).count { it == '`' } % 2 == 1) ->
                buffer.addLiteral(src.substring(start, end + 1))
            inner.startsWith("@state") -> declaration(inner.removePrefix("@state"), buffer, out, isState = true)
            inner.startsWith("@let") -> declaration(inner.removePrefix("@let"), buffer, out, isState = false)
            inner.startsWith("#if") -> {
                val cond = parseExprOrNull(inner.removePrefix("#if"), "if")
                buffer.flushAll()
                val node = parseIf(cond ?: Expr.Bool(false), inline)
                if (count()) out += node
            }
            inner.startsWith("#each") -> {
                val header = EACH_HEADER.matchEntire(inner.removePrefix("#each").trim())
                if (header == null) {
                    diag("invalid_each", "cabeçalho de #each inválido: $inner")
                    skipBlock(Stop.EachEnd)
                } else {
                    val list = parseExprOrNull(header.groupValues[1], "each")
                    val item = header.groupValues[2]
                    val index = header.groupValues[3].ifEmpty { null }
                    buffer.flushAll()
                    declared += item
                    index?.let { declared += it }
                    val body = parseNodes(inline, Stop.EachEnd)
                    consumeEachEnd()
                    if (list != null && count()) out += EachNode(list, item, index, body)
                }
            }
            inner.startsWith(":") || inner.startsWith("/") ->
                diag("stray_block_end", "fim de bloco sem abertura: {$inner}")
            else -> {
                val expr = parseExprOrNull(inner, "interpolacao")
                if (expr != null) buffer.addExpr(expr)
            }
        }
    }

    private fun declaration(text: String, buffer: Buffer, out: MutableList<Node>, isState: Boolean) {
        val match = NAME_ASSIGN.matchEntire(text.trim())
        if (match == null) {
            diag("invalid_declaration", "declaração inválida: ${text.trim()}")
            return
        }
        val expr = parseExprOrNull(match.groupValues[2], "declaracao") ?: return
        buffer.flushAll()
        if (!count()) return
        val name = match.groupValues[1]
        declared += name
        out += if (isState) StateDecl(name, expr) else LetDecl(name, expr)
    }

    private fun parseExprOrNull(source: String, where: String): Expr? = try {
        ExprParser.parseExpression(source.trim())
    } catch (error: ExprException) {
        diag("invalid_expression", "$where: ${error.message}")
        null
    }

    private fun parseIf(first: Expr, inline: Boolean): Node {
        val branches = ArrayList<Branch>()
        var condition: Expr? = first
        while (true) {
            val body = parseNodes(inline, Stop.IfBranch)
            branches += Branch(condition, body)
            if (pos >= src.length) {
                if (complete) diag("unclosed_block", "{#if} sem {/if}")
                break
            }
            val end = findMatchingBrace(pos)
            if (end < 0) {
                pos = src.length
                break
            }
            val inner = src.substring(pos + 1, end).trim()
            pos = end + 1
            when {
                inner == "/if" -> break
                inner == ":else" -> condition = null
                inner.startsWith(":else if") ->
                    condition = parseExprOrNull(inner.removePrefix(":else if"), "else if") ?: Expr.Bool(false)
                else -> {
                    diag("invalid_block", "bloco inesperado dentro de {#if}: {$inner}")
                    break
                }
            }
        }
        return IfNode(branches)
    }

    private fun consumeEachEnd() {
        if (src.startsWith("{/each}", pos)) {
            pos += "{/each}".length
        } else if (pos >= src.length && complete) {
            diag("unclosed_block", "{#each} sem {/each}")
        }
    }

    private fun skipBlock(stop: Stop) {
        parseNodes(inline = false, stop = stop)
        if (stop == Stop.EachEnd) consumeEachEnd()
    }

    /** Indice da `}` que fecha a `{` em [start] (ignora chaves dentro de textos entre aspas), ou -1. */
    private fun findMatchingBrace(start: Int): Int {
        var level = 0
        var i = start
        while (i < src.length) {
            when (val c = src[i]) {
                '{' -> level++
                '}' -> {
                    level--
                    if (level == 0) return i
                }
                '"', '\'' -> {
                    var j = i + 1
                    while (j < src.length && src[j] != c) {
                        if (src[j] == '\\') j++
                        j++
                    }
                    if (j >= src.length) return -1
                    i = j
                }
            }
            i++
        }
        return -1
    }

    // ---------------------------------------------------------------- blocos de codigo

    private fun parseFence(out: MutableList<Node>) {
        val eol = src.indexOf('\n', pos)
        if (eol < 0) {
            // Ainda so ha a linha da cerca; nada a mostrar ate chegar o resto.
            if (!complete) pos = src.length else {
                out += TextNode(listOf(TextPart.Lit(src.substring(pos))))
                pos = src.length
            }
            return
        }
        val language = src.substring(pos + 3, eol).trim()
        val bodyStart = eol + 1
        var closeIndex = -1
        var search = bodyStart
        while (search <= src.length) {
            if (src.startsWith("```", search) && (search == bodyStart || src[search - 1] == '\n')) {
                closeIndex = search
                break
            }
            val nl = src.indexOf('\n', search)
            if (nl < 0) break
            search = nl + 1
        }
        val code = (if (closeIndex >= 0) src.substring(bodyStart, closeIndex) else src.substring(bodyStart)).trimEnd('\n')
        pos = if (closeIndex >= 0) {
            val e = src.indexOf('\n', closeIndex)
            if (e < 0) src.length else e + 1
        } else {
            if (complete) diag("unclosed_code", "bloco de código sem fechar")
            src.length
        }
        if (!count()) return
        val props = if (language.isNotEmpty()) listOf(Prop("language", PropValue.Literal(language))) else emptyList()
        out += Element("codeblock", props, listOf(TextNode(listOf(TextPart.Lit(code)))))
    }

    // ---------------------------------------------------------------- tags < ... >

    private fun handleAngle(inline: Boolean, buffer: Buffer, out: MutableList<Node>) {
        // Fechamento: </nome>
        if (src.startsWith("</", pos)) {
            val gt = src.indexOf('>', pos)
            if (gt < 0) {
                // `</bo` no fim do stream: ainda esta chegando.
                if (!complete && src.length - pos < 24) pos = src.length else {
                    buffer.addLiteral("<")
                    pos++
                }
                return
            }
            val name = src.substring(pos + 2, gt).trim()
            if (Catalog.isComponent(name)) {
                diag("stray_close_tag", "</$name> sem abertura correspondente")
                pos = gt + 1
            } else {
                buffer.addLiteral("<")
                pos++
            }
            return
        }

        // Abertura: <nome ...>
        var nameEnd = pos + 1
        while (nameEnd < src.length && (src[nameEnd].isLetterOrDigit())) nameEnd++
        val name = src.substring(pos + 1, nameEnd)
        if (name.isEmpty() || !src[pos + 1].isLowerCase()) {
            if (name.isEmpty() && pos + 1 >= src.length && !complete) pos = src.length else {
                buffer.addLiteral("<")
                pos++
            }
            return
        }
        if (nameEnd >= src.length) {
            // `<sli` no fim do stream: se pode virar um componente, espera.
            if (!complete && Catalog.names.any { it.startsWith(name) }) pos = src.length else {
                buffer.addLiteral("<")
                pos++
            }
            return
        }
        val next = src[nameEnd]
        if (next == '.' || !Catalog.isComponent(name)) when (looseProperty(name, nameEnd, inline)) {
            Loose.TAKEN -> return
            Loose.WAIT -> { pos = src.length; return }
            Loose.NO -> Unit
        }
        if (!Catalog.isComponent(name) || !(next.isWhitespace() || next == '>' || next == '/')) {
            buffer.addLiteral("<") // texto comum, como List<String>
            pos++
            return
        }

        val tag = readTag(pos, name)
        if (tag == null) {
            diag("unterminated_tag", "<$name> sem fechar o '>'")
            if (complete) {
                buffer.addLiteral("<")
                pos++
            } else {
                pos = src.length
            }
            return
        }
        pos = tag.end
        val spec = Catalog.components.getValue(Catalog.canonical(name))

        if (name in Catalog.inlineFormatting) {
            flattenInline(name, tag, buffer)
            return
        }

        val implied = Catalog.implied(name).filterKeys { key -> tag.props.none { it.name == key } }.map { (key, value) -> RawProp(key, RawKind.QUOTED, value) }
        var props = buildProps(spec, tag.props + implied)
        if (spec.void || tag.selfClosing) {
            if (spec.void && !tag.selfClosing) {
                val given = Owner(spec)
                if (!looseProperties(given)) { pos = src.length; return }
                if (given.props.isNotEmpty()) props = merged(spec, props, given.props)
                val closeEnd = closeTagEnd(pos, name)
                if (closeEnd >= 0) pos = closeEnd
            }
            buffer.flushAll()
            if (count()) out += Element(spec.name, props, emptyList())
            return
        }
        if (spec.raw) {
            buffer.flushAll()
            rawElement(name, spec, props, out)
            return
        }

        buffer.flushAll()
        val given = Owner(spec)
        owners.addLast(given)
        val children = parseNodes(spec.textual, Stop.CloseTag(name))
        owners.removeLast()
        val closeEnd = closeTagEnd(pos, name)
        val closed = closeEnd >= 0
        if (closed) pos = closeEnd
        if (!closed) {
            if (complete) {
                diag("unclosed_tag", "<$name> sem </$name>")
            } else if (children.isEmpty() && given.props.isEmpty()) {
                return // aberto e ainda vazio: espera chegar conteudo
            }
        }
        if (count()) out += Element(spec.name, merged(spec, props, given.props), children)
    }

    private fun merged(spec: Catalog.ComponentSpec, props: List<Prop>, given: List<RawProp>): List<Prop> =
        buildProps(spec, given).let { late -> props.filter { prop -> late.none { it.name == prop.name } } + late }

    /** As propriedades escritas dentro de um elemento que nao leva conteudo, como `<table>`. Falso se uma ainda esta a chegar. */
    private fun looseProperties(owner: Owner): Boolean {
        owners.addLast(owner)
        try {
            while (true) {
                var at = pos
                while (at < src.length && src[at].isWhitespace()) at++
                if (!src.startsWith("<", at) || src.startsWith("</", at)) return true
                var end = at + 1
                while (end < src.length && src[end].isLetterOrDigit()) end++
                if (end >= src.length) return complete
                val before = pos
                pos = at
                val name = src.substring(at + 1, end)
                if (src[end] != '.' && name !in owner.spec.props) { pos = before; return true }
                when (looseProperty(name, end, inline = true)) {
                    Loose.TAKEN -> Unit
                    Loose.WAIT -> return false
                    Loose.NO -> { pos = before; return true }
                }
            }
        } finally { owners.removeLast() }
    }

    private class Owner(val spec: Catalog.ComponentSpec, val props: MutableList<RawProp> = ArrayList())
    private enum class Loose { TAKEN, WAIT, NO }
    private val owners = ArrayDeque<Owner>()

    /**
     * Alguns modelos escrevem uma propriedade como se fosse um elemento, `<table.rows value={...}/>` ou `<rows>{...}</rows>`:
     * passa para o elemento que a contem. Outro elemento que nao existe sai do ecra com um diagnostico, em vez de aparecer como texto.
     */
    private fun looseProperty(name: String, nameEnd: Int, inline: Boolean): Loose {
        var end = nameEnd
        while (end < src.length && (src[end].isLetterOrDigit() || src[end] == '.')) end++
        val full = src.substring(pos + 1, end)
        val property = full.substringAfterLast('.')
        val owner = owners.lastOrNull()?.takeIf { property in it.spec.props && (full == property || Catalog.canonical(name) == it.spec.name) }
        val tag = readTag(pos, full)
        if (tag == null) return if (!complete && owner != null) Loose.WAIT else Loose.NO
        if (owner == null) {
            if (inline || tag.props.none { it.kind == RawKind.BRACED }) return Loose.NO
            diag("unknown_element", "<$full> nao existe")
            pos = tag.end
            return Loose.TAKEN
        }
        if (tag.selfClosing) {
            tag.props.firstOrNull { it.name == "value" || it.name == property }?.let { owner.props += RawProp(property, it.kind, it.text) }
            pos = tag.end
            return Loose.TAKEN
        }
        val close = src.indexOf("</$full>", tag.end)
        if (close < 0) return if (complete) Loose.NO else Loose.WAIT
        val body = src.substring(tag.end, close).trim()
        owner.props += if (body.startsWith("{") && body.endsWith("}")) RawProp(property, RawKind.BRACED, body.substring(1, body.length - 1).trim()) else RawProp(property, RawKind.QUOTED, body)
        pos = close + full.length + 3
        return Loose.TAKEN
    }

    /**
     * Codigo tem chavetas e sinais de menor que nao sao nossos: fica tal e qual. So `{nome}` de um valor
     * declarado neste bloco e trocado, para um exemplo poder acompanhar os controlos.
     */
    private fun rawElement(name: String, spec: Catalog.ComponentSpec, props: List<Prop>, out: MutableList<Node>) {
        var close = src.indexOf("</$name", pos)
        while (close >= 0 && closeTagEnd(close, name) < 0) close = src.indexOf("</$name", close + 1)
        val body = if (close >= 0) src.substring(pos, close) else src.substring(pos)
        if (close < 0 && complete) diag("unclosed_tag", "<$name> sem </$name>")
        pos = if (close >= 0) closeTagEnd(close, name) else src.length
        // Uma formula ou um diagrama a meio nao se le; codigo le-se.
        if (close < 0 && !complete && spec.name in setOf("math", "diagram")) return
        val text = fenced(body.trimIndent().trim('\n', '\r'))
        if (close < 0 && !complete && text.isBlank()) return
        val parts = ArrayList<TextPart>()
        var from = 0
        VALUE.findAll(text).filter { it.groupValues[1] in declared }.forEach { match ->
            parts += TextPart.Lit(text.substring(from, match.range.first))
            parts += TextPart.Interp(Expr.Ident(match.groupValues[1]))
            from = match.range.last + 1
        }
        parts += TextPart.Lit(text.substring(from))
        if (count()) out += Element(spec.name, props, listOf(TextNode(parts)))
    }

    private fun fenced(body: String): String =
        if (body.startsWith("```") && body.endsWith("```") && '\n' in body) body.substringAfter('\n').removeSuffix("```").trimEnd() else body

    /** `<bold>x</bold>` etc. viram marcadores Markdown no texto que os contem. */
    private fun flattenInline(name: String, tag: TagInfo, buffer: Buffer) {
        val children = if (tag.selfClosing) emptyList() else parseNodes(inline = true, stop = Stop.CloseTag(name))
        val closeEnd = closeTagEnd(pos, name)
        if (closeEnd >= 0) pos = closeEnd else if (complete && !tag.selfClosing) diag("unclosed_tag", "<$name> sem </$name>")

        val href = tag.props.firstOrNull { it.name == "href" && it.kind == RawKind.QUOTED }?.text
        val open = when (name) {
            "bold" -> "**"
            "italic" -> "*"
            "code" -> "`"
            else -> if (href != null) "[" else ""
        }
        val close = when (name) {
            "bold" -> "**"
            "italic" -> "*"
            "code" -> "`"
            else -> if (href != null) "]($href)" else ""
        }
        buffer.addLiteral(open)
        children.filterIsInstance<TextNode>().forEach { node ->
            node.parts.forEach { part ->
                when (part) {
                    is TextPart.Lit -> buffer.addLiteral(part.text.replace('\n', ' '))
                    is TextPart.Interp -> buffer.addExpr(part.expr)
                }
            }
        }
        buffer.addLiteral(close)
    }

    private fun readTag(start: Int, name: String): TagInfo? {
        var i = start + 1 + name.length
        val props = ArrayList<RawProp>()
        while (true) {
            while (i < src.length && src[i].isWhitespace()) i++
            if (i >= src.length) return null
            val c = src[i]
            if (c == '>') return TagInfo(name, props, false, i + 1)
            if (c == '/') {
                if (i + 1 >= src.length) return null
                if (src[i + 1] == '>') return TagInfo(name, props, true, i + 2)
                i++
                continue
            }
            if (!(c.isLetter() || c == '_')) {
                i++
                continue
            }
            var j = i
            while (j < src.length && (src[j].isLetterOrDigit() || src[j] == '_' || src[j] == '-')) j++
            val attribute = src.substring(i, j)
            i = j
            var k = i
            while (k < src.length && src[k] == ' ') k++
            if (k < src.length && src[k] == '=') {
                k++
                while (k < src.length && src[k] == ' ') k++
                if (k >= src.length) return null
                val v = src[k]
                when {
                    v == '"' || v == '\'' -> {
                        var close = k + 1
                        while (close < src.length && src[close] != v) {
                            if (src[close] == '\\') close++
                            close++
                        }
                        if (close >= src.length) return null
                        props += RawProp(attribute, RawKind.QUOTED, unescape(src.substring(k + 1, close)))
                        i = close + 1
                    }
                    v == '{' -> {
                        val close = findMatchingBrace(k)
                        if (close < 0) return null
                        props += RawProp(attribute, RawKind.BRACED, src.substring(k + 1, close).trim())
                        i = close + 1
                    }
                    else -> {
                        var m = k
                        while (m < src.length && !src[m].isWhitespace() && src[m] != '>' &&
                            !(src[m] == '/' && m + 1 < src.length && src[m + 1] == '>')
                        ) m++
                        if (m >= src.length) return null
                        props += RawProp(attribute, RawKind.BARE, src.substring(k, m))
                        i = m
                    }
                }
            } else {
                props += RawProp(attribute, RawKind.FLAG, "")
            }
        }
    }

    private fun unescape(text: String): String =
        text.replace("\\\"", "\"").replace("\\'", "'").replace("\\\\", "\\")

    /** Valida cada propriedade contra o catalogo; o que nao serve e removido e registrado. */
    private fun buildProps(spec: Catalog.ComponentSpec, raws: List<RawProp>): List<Prop> {
        val result = ArrayList<Prop>()
        for (raw in raws) {
            val propSpec = spec.props[raw.name]
            if (propSpec == null) {
                diag("unknown_prop", "${spec.name}.${raw.name}")
                continue
            }
            if (propSpec.kind == Catalog.Kind.HANDLER) {
                if (raw.kind != RawKind.BRACED) {
                    diag("invalid_literal", "${spec.name}.${raw.name} precisa de {instruções}")
                    continue
                }
                try {
                    result += Prop(raw.name, PropValue.Handler(ExprParser.parseStatements(raw.text)))
                } catch (error: ExprException) {
                    diag("invalid_expression", "${spec.name}.${raw.name}: ${error.message}")
                }
                continue
            }
            when (raw.kind) {
                RawKind.BRACED -> try {
                    result += Prop(raw.name, PropValue.Expression(ExprParser.parseExpression(raw.text)))
                } catch (error: ExprException) {
                    diag("invalid_expression", "${spec.name}.${raw.name}: ${error.message}")
                }
                RawKind.FLAG -> if (propSpec.kind == Catalog.Kind.BOOL) {
                    result += Prop(raw.name, PropValue.Literal(true))
                } else {
                    diag("invalid_literal", "${spec.name}.${raw.name} precisa de um valor")
                }
                RawKind.QUOTED, RawKind.BARE -> {
                    val literal = literal(propSpec, raw.text)
                    if (literal == null) {
                        diag("invalid_literal", "${spec.name}.${raw.name}=${raw.text}")
                    } else {
                        result += Prop(raw.name, PropValue.Literal(literal.value))
                    }
                }
            }
        }
        return result
    }

    private class Literal(val value: Any?)

    private fun literal(spec: Catalog.PropSpec, text: String): Literal? = when (spec.kind) {
        Catalog.Kind.STRING -> Literal(text)
        Catalog.Kind.NUMBER -> text.toDoubleOrNull()?.let { Literal(it) }
        Catalog.Kind.BOOL -> when (text) {
            "true" -> Literal(true)
            "false" -> Literal(false)
            else -> null
        }
        Catalog.Kind.ENUM -> if (text in spec.values) Literal(text) else null
        Catalog.Kind.ANY -> Literal(text.toDoubleOrNull() ?: text)
        Catalog.Kind.HANDLER -> null
    }

    // ---------------------------------------------------------------- Markdown em linhas

    private inner class Buffer(private val inline: Boolean, private val out: MutableList<Node>) {
        private val inlineParts = ArrayList<TextPart>()
        private val line = ArrayList<TextPart>()
        private val paragraph = ArrayList<TextPart>()
        private val table = ArrayList<List<TextPart>>()

        fun addLiteral(text: String) {
            if (text.isEmpty()) return
            if (inline) {
                inlineParts += TextPart.Lit(text)
                return
            }
            var start = 0
            while (true) {
                val newline = text.indexOf('\n', start)
                if (newline < 0) {
                    if (start < text.length) line += TextPart.Lit(text.substring(start))
                    return
                }
                if (newline > start) line += TextPart.Lit(text.substring(start, newline))
                endLine()
                start = newline + 1
            }
        }

        fun addExpr(expr: Expr) {
            if (inline) inlineParts += TextPart.Interp(expr) else line += TextPart.Interp(expr)
        }

        fun flushAll() {
            if (inline) {
                if (inlineParts.isNotEmpty()) {
                    if (count()) out += TextNode(ArrayList(inlineParts))
                    inlineParts.clear()
                }
                return
            }
            if (line.isNotEmpty()) endLine()
            flushParagraph()
            flushTable()
        }

        /** Uma tabela em Markdown vira o componente de tabela; as celulas podem ter `{valores}`. */
        private fun flushTable() {
            if (table.isEmpty()) return
            val lines = ArrayList(table)
            table.clear()
            fun plain(parts: List<TextPart>) = parts.joinToString("") { (it as? TextPart.Lit)?.text ?: "x" }.trim()
            val divider = lines.indexOfFirst { TABLE_LINE.matches(plain(it)) && '|' in plain(it) }
            if (divider != 1) {
                if (complete || lines.size > 2) lines.forEach { emit(Element("text", emptyList(), listOf(TextNode(it)))) }
                return
            }
            fun row(parts: List<TextPart>): List<Expr> {
                val cells = arrayListOf(ArrayList<Expr>())
                parts.forEach { part ->
                    when (part) {
                        is TextPart.Interp -> cells.last() += part.expr
                        is TextPart.Lit -> part.text.split('|').forEachIndexed { i, piece -> if (i > 0) cells += ArrayList<Expr>(); if (piece.isNotBlank()) cells.last() += Expr.Str(piece.trim()) }
                    }
                }
                if (cells.first().isEmpty()) cells.removeAt(0)
                if (cells.isNotEmpty() && cells.last().isEmpty()) cells.removeAt(cells.lastIndex)
                return cells.map { cell -> cell.singleOrNull() ?: Expr.Call("join", listOf(Expr.ArrayLit(cell), Expr.Str(" "))) }
            }
            emit(
                Element(
                    "table",
                    listOf(
                        Prop("columns", PropValue.Expression(Expr.ArrayLit(row(lines[0])))),
                        Prop("rows", PropValue.Expression(Expr.ArrayLit(lines.drop(2).map { Expr.ArrayLit(row(it)) }))),
                    ),
                    emptyList(),
                ),
            )
        }

        private fun emit(element: Element) {
            if (count()) out += element
        }

        private fun withoutPrefix(parts: List<TextPart>, prefixLength: Int): List<TextPart> {
            val first = parts.first() as TextPart.Lit
            val trimmed = first.text.trimStart()
            val rest = trimmed.substring(prefixLength)
            return if (rest.isEmpty()) parts.drop(1) else listOf<TextPart>(TextPart.Lit(rest)) + parts.drop(1)
        }

        private fun endLine() {
            val parts = ArrayList(line)
            line.clear()
            if (parts.all { it is TextPart.Lit && it.text.isBlank() }) {
                flushParagraph()
                flushTable()
                return
            }
            val first = parts.first() as? TextPart.Lit
            val lead = first?.text?.trimStart() ?: ""
            if (lead.startsWith("|")) {
                flushParagraph()
                table += parts
                return
            }
            flushTable()
            if (lead.startsWith("> ")) {
                flushParagraph()
                emit(Element("quote", emptyList(), listOf(TextNode(withoutPrefix(parts, 2)))))
                return
            }
            val level = Prop("level", PropValue.Literal(((first?.text?.let { it.length - it.trimStart().length } ?: 0) / 2).coerceAtMost(4).toDouble()))

            val heading = HEADING.find(lead)
            if (heading != null) {
                flushParagraph()
                val size = when (heading.groupValues[1].length) {
                    1 -> "xl"
                    2 -> "lg"
                    3 -> "md"
                    else -> "sm"
                }
                emit(Element("title", listOf(Prop("size", PropValue.Literal(size))), listOf(TextNode(withoutPrefix(parts, heading.value.length)))))
                return
            }
            if (lead.trim() in setOf("---", "***", "___") && parts.size == 1) {
                flushParagraph()
                emit(Element("divider", emptyList(), emptyList()))
                return
            }
            val bullet = BULLET.find(lead)
            if (bullet != null) {
                flushParagraph()
                val done = TASK.find(lead.substring(bullet.value.length))
                val props = listOfNotNull(level, done?.let { Prop("checked", PropValue.Literal(it.groupValues[1] != " ")) })
                emit(Element("bullet", props, listOf(TextNode(withoutPrefix(parts, bullet.value.length + (done?.value?.length ?: 0))))))
                return
            }
            val ordered = ORDERED.find(lead)
            if (ordered != null) {
                flushParagraph()
                val props = listOf(
                    Prop("ordered", PropValue.Literal(true)),
                    Prop("index", PropValue.Literal(ordered.groupValues[1].toDouble())),
                    level,
                )
                emit(Element("bullet", props, listOf(TextNode(withoutPrefix(parts, ordered.value.length)))))
                return
            }
            if (paragraph.isNotEmpty()) paragraph += TextPart.Lit(" ")
            paragraph.addAll(parts)
        }

        private fun flushParagraph() {
            if (paragraph.isEmpty()) return
            emit(Element("text", emptyList(), listOf(TextNode(ArrayList(paragraph)))))
            paragraph.clear()
        }
    }
}
