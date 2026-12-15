package com.amatchstudio.code.iui

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * Expressoes do QDL. NAO e JavaScript: e um interpretador pequeno, sem acesso a rede, arquivos,
 * reflexao ou relogio, com limite de tamanho, de profundidade e de operacoes. Uma expressao que
 * falha lanca [ExprException]; quem chama isola o erro (um elemento some, o resto continua).
 */
sealed class Expr {
    data class Num(val value: Double) : Expr()
    data class Str(val value: String) : Expr()
    data class Bool(val value: Boolean) : Expr()
    object Null : Expr()
    data class Ident(val name: String) : Expr()
    data class ArrayLit(val items: List<Expr>) : Expr()
    data class ObjectLit(val entries: List<Pair<String, Expr>>) : Expr()
    data class Unary(val op: String, val operand: Expr) : Expr()
    data class Binary(val op: String, val left: Expr, val right: Expr) : Expr()
    data class Ternary(val condition: Expr, val whenTrue: Expr, val whenFalse: Expr) : Expr()
    data class Member(val target: Expr, val name: String) : Expr()
    data class Index(val target: Expr, val index: Expr) : Expr()
    data class Call(val name: String, val args: List<Expr>) : Expr()
}

/** Instrucao de um handler de evento: `nome = expr`, `nome += expr` ou uma chamada/expressao. */
sealed class Stmt {
    data class Assign(val name: String, val op: String, val value: Expr) : Stmt()
    data class Eval(val expr: Expr) : Stmt()
}

class ExprException(message: String) : RuntimeException(message)

const val MAX_EXPR_LENGTH = 2_000
private const val MAX_PARSE_DEPTH = 40

private enum class TokenType { NUMBER, STRING, IDENT, OP, EOF }

private data class Token(val type: TokenType, val text: String, val number: Double = 0.0)

private val THREE_CHAR_OPS = setOf("===", "!==")
private val TWO_CHAR_OPS = setOf("==", "!=", "<=", ">=", "&&", "||", "??", "+=", "-=")
private const val SINGLE_CHAR_OPS = "+-*/%<>!?:()[]{},.=;"

private fun tokenize(source: String): List<Token> {
    if (source.length > MAX_EXPR_LENGTH) throw ExprException("expressao longa demais")
    val tokens = ArrayList<Token>()
    var i = 0
    while (i < source.length) {
        val c = source[i]
        when {
            c.isWhitespace() -> i++
            c.isDigit() || (c == '.' && i + 1 < source.length && source[i + 1].isDigit()) -> {
                val start = i
                while (i < source.length && (source[i].isDigit() || source[i] == '.')) i++
                if (i < source.length && (source[i] == 'e' || source[i] == 'E')) {
                    val save = i
                    i++
                    if (i < source.length && (source[i] == '+' || source[i] == '-')) i++
                    if (i < source.length && source[i].isDigit()) {
                        while (i < source.length && source[i].isDigit()) i++
                    } else {
                        i = save
                    }
                }
                val text = source.substring(start, i)
                val number = text.toDoubleOrNull() ?: throw ExprException("numero invalido: $text")
                tokens += Token(TokenType.NUMBER, text, number)
            }
            c == '"' || c == '\'' -> {
                val quote = c
                i++
                val sb = StringBuilder()
                var closed = false
                while (i < source.length) {
                    val d = source[i]
                    if (d == '\\' && i + 1 < source.length) {
                        when (val e = source[i + 1]) {
                            'n' -> sb.append('\n')
                            't' -> sb.append('\t')
                            else -> sb.append(e)
                        }
                        i += 2
                    } else if (d == quote) {
                        closed = true
                        i++
                        break
                    } else {
                        sb.append(d)
                        i++
                    }
                }
                if (!closed) throw ExprException("texto sem fechar aspas")
                tokens += Token(TokenType.STRING, sb.toString())
            }
            c.isLetter() || c == '_' || c == '$' -> {
                val start = i
                while (i < source.length && (source[i].isLetterOrDigit() || source[i] == '_' || source[i] == '$')) i++
                tokens += Token(TokenType.IDENT, source.substring(start, i))
            }
            else -> {
                val three = if (i + 3 <= source.length) source.substring(i, i + 3) else ""
                val two = if (i + 2 <= source.length) source.substring(i, i + 2) else ""
                when {
                    three in THREE_CHAR_OPS -> { tokens += Token(TokenType.OP, three); i += 3 }
                    two in TWO_CHAR_OPS -> { tokens += Token(TokenType.OP, two); i += 2 }
                    c in SINGLE_CHAR_OPS -> { tokens += Token(TokenType.OP, c.toString()); i++ }
                    else -> throw ExprException("caractere inesperado '$c'")
                }
            }
        }
    }
    tokens += Token(TokenType.EOF, "")
    return tokens
}

class ExprParser private constructor(private val tokens: List<Token>) {
    private var pos = 0
    private var depth = 0

    companion object {
        fun parseExpression(source: String): Expr {
            val parser = ExprParser(tokenize(source))
            val expr = parser.parseTernary()
            parser.expectEnd()
            return expr
        }

        fun parseStatements(source: String): List<Stmt> {
            val parser = ExprParser(tokenize(source))
            val statements = ArrayList<Stmt>()
            while (!parser.atEnd()) {
                if (parser.matchOp(";")) continue
                statements += parser.parseStatement()
                if (!parser.atEnd() && !parser.matchOp(";")) throw ExprException("esperava ';' entre instrucoes")
            }
            return statements
        }
    }

    private fun peek(offset: Int = 0): Token = tokens[minOf(pos + offset, tokens.size - 1)]
    private fun atEnd() = peek().type == TokenType.EOF
    private fun matchOp(op: String): Boolean {
        if (peek().type == TokenType.OP && peek().text == op) {
            pos++
            return true
        }
        return false
    }

    private fun expectOp(op: String) {
        if (!matchOp(op)) throw ExprException("esperava '$op'")
    }

    private fun expectEnd() {
        if (!atEnd()) throw ExprException("sobrou texto apos a expressao: '${peek().text}'")
    }

    private fun parseStatement(): Stmt {
        val first = peek()
        val second = peek(1)
        if (first.type == TokenType.IDENT && second.type == TokenType.OP && second.text in setOf("=", "+=", "-=")) {
            pos += 2
            return Stmt.Assign(first.text, second.text, parseTernary())
        }
        return Stmt.Eval(parseTernary())
    }

    private inline fun <T> nested(block: () -> T): T {
        if (++depth > MAX_PARSE_DEPTH) throw ExprException("expressao aninhada demais")
        try {
            return block()
        } finally {
            depth--
        }
    }

    private fun parseTernary(): Expr = nested {
        val condition = parseNullish()
        if (matchOp("?")) {
            val whenTrue = parseTernary()
            expectOp(":")
            val whenFalse = parseTernary()
            Expr.Ternary(condition, whenTrue, whenFalse)
        } else {
            condition
        }
    }

    private fun parseNullish(): Expr {
        var left = parseOr()
        while (matchOp("??")) left = Expr.Binary("??", left, parseOr())
        return left
    }

    private fun parseOr(): Expr {
        var left = parseAnd()
        while (matchOp("||")) left = Expr.Binary("||", left, parseAnd())
        return left
    }

    private fun parseAnd(): Expr {
        var left = parseEquality()
        while (matchOp("&&")) left = Expr.Binary("&&", left, parseEquality())
        return left
    }

    private fun parseEquality(): Expr {
        var left = parseRelational()
        while (true) {
            val op = listOf("===", "!==", "==", "!=").firstOrNull { matchOp(it) } ?: break
            val normalized = if (op == "===") "==" else if (op == "!==") "!=" else op
            left = Expr.Binary(normalized, left, parseRelational())
        }
        return left
    }

    private fun parseRelational(): Expr {
        var left = parseAdditive()
        while (true) {
            val op = listOf("<=", ">=", "<", ">").firstOrNull { matchOp(it) } ?: break
            left = Expr.Binary(op, left, parseAdditive())
        }
        return left
    }

    private fun parseAdditive(): Expr {
        var left = parseMultiplicative()
        while (true) {
            val op = listOf("+", "-").firstOrNull { matchOp(it) } ?: break
            left = Expr.Binary(op, left, parseMultiplicative())
        }
        return left
    }

    private fun parseMultiplicative(): Expr {
        var left = parseUnary()
        while (true) {
            val op = listOf("*", "/", "%").firstOrNull { matchOp(it) } ?: break
            left = Expr.Binary(op, left, parseUnary())
        }
        return left
    }

    private fun parseUnary(): Expr = nested {
        when {
            matchOp("!") -> Expr.Unary("!", parseUnary())
            matchOp("-") -> Expr.Unary("-", parseUnary())
            matchOp("+") -> parseUnary()
            else -> parsePostfix()
        }
    }

    private fun parsePostfix(): Expr {
        var expr = parsePrimary()
        while (true) {
            expr = when {
                matchOp(".") -> {
                    val name = peek()
                    if (name.type != TokenType.IDENT) throw ExprException("esperava nome depois de '.'")
                    pos++
                    Expr.Member(expr, name.text)
                }
                matchOp("[") -> {
                    val index = parseTernary()
                    expectOp("]")
                    Expr.Index(expr, index)
                }
                else -> return expr
            }
        }
    }

    private fun parsePrimary(): Expr {
        val token = peek()
        when (token.type) {
            TokenType.NUMBER -> { pos++; return Expr.Num(token.number) }
            TokenType.STRING -> { pos++; return Expr.Str(token.text) }
            TokenType.IDENT -> {
                pos++
                return when (token.text) {
                    "true" -> Expr.Bool(true)
                    "false" -> Expr.Bool(false)
                    "null" -> Expr.Null
                    else -> if (matchOp("(")) {
                        val args = ArrayList<Expr>()
                        if (!matchOp(")")) {
                            do {
                                args += parseTernary()
                            } while (matchOp(","))
                            expectOp(")")
                        }
                        Expr.Call(token.text, args)
                    } else {
                        Expr.Ident(token.text)
                    }
                }
            }
            TokenType.OP -> {
                when (token.text) {
                    "(" -> {
                        pos++
                        val inner = parseTernary()
                        expectOp(")")
                        return inner
                    }
                    "[" -> {
                        pos++
                        val items = ArrayList<Expr>()
                        if (!matchOp("]")) {
                            do {
                                if (peek().type == TokenType.OP && peek().text == "]") break
                                items += parseTernary()
                            } while (matchOp(","))
                            expectOp("]")
                        }
                        return Expr.ArrayLit(items)
                    }
                    "{" -> {
                        pos++
                        val entries = ArrayList<Pair<String, Expr>>()
                        if (!matchOp("}")) {
                            do {
                                if (peek().type == TokenType.OP && peek().text == "}") break
                                val key = peek()
                                if (key.type != TokenType.IDENT && key.type != TokenType.STRING) {
                                    throw ExprException("esperava nome de campo no objeto")
                                }
                                pos++
                                expectOp(":")
                                entries += key.text to parseTernary()
                            } while (matchOp(","))
                            expectOp("}")
                        }
                        return Expr.ObjectLit(entries)
                    }
                }
            }
            TokenType.EOF -> throw ExprException("expressao incompleta")
        }
        throw ExprException("token inesperado '${token.text}'")
    }
}

/** Escopo de variaveis. [set] altera a variavel no escopo que a declarou. */
class Env(private val parent: Env? = null, private val vars: MutableMap<String, Any?> = HashMap()) {
    fun has(name: String): Boolean = vars.containsKey(name) || (parent?.has(name) == true)
    fun get(name: String): Any? = if (vars.containsKey(name)) vars[name] else parent?.get(name)
    fun define(name: String, value: Any?) {
        vars[name] = value
    }

    fun set(name: String, value: Any?): Boolean {
        if (vars.containsKey(name)) {
            vars[name] = value
            return true
        }
        return parent?.set(name, value) ?: false
    }

    fun child(): Env = Env(this)
}

/** Acoes que so existem dentro de handlers de evento (issueNewTurn, copy, ...). */
interface ActionHandler {
    fun handles(name: String): Boolean
    fun call(name: String, args: List<Any?>): Any?
}

class Evaluator(private val actions: ActionHandler? = null, private var budget: Int = DEFAULT_BUDGET) {

    companion object {
        const val DEFAULT_BUDGET = 20_000
        const val MAX_RANGE = 1_000
        const val MAX_STRING = 20_000

        fun truthy(value: Any?): Boolean = when (value) {
            null -> false
            is Boolean -> value
            is Double -> value != 0.0 && !value.isNaN()
            is String -> value.isNotEmpty()
            else -> true
        }

        fun display(value: Any?): String = when (value) {
            null -> ""
            is Boolean -> value.toString()
            is Double -> formatNumber(value)
            is String -> value
            is List<*> -> value.joinToString(", ") { display(it) }
            is Map<*, *> -> "[objeto]"
            else -> value.toString()
        }

        fun formatNumber(value: Double): String {
            if (!value.isFinite()) return "-"
            if (value == Math.floor(value) && Math.abs(value) < 1e15) return value.toLong().toString()
            return BigDecimal(value.toString()).stripTrailingZeros().toPlainString()
        }
    }

    fun eval(expr: Expr, env: Env): Any? {
        if (--budget < 0) throw ExprException("limite de operacoes excedido")
        return when (expr) {
            is Expr.Num -> expr.value
            is Expr.Str -> expr.value
            is Expr.Bool -> expr.value
            Expr.Null -> null
            is Expr.Ident -> {
                if (!env.has(expr.name)) throw ExprException("variavel desconhecida: ${expr.name}")
                env.get(expr.name)
            }
            is Expr.ArrayLit -> expr.items.map { eval(it, env) }
            is Expr.ObjectLit -> LinkedHashMap<String, Any?>().also { map ->
                expr.entries.forEach { (key, value) -> map[key] = eval(value, env) }
            }
            is Expr.Unary -> {
                val value = eval(expr.operand, env)
                if (expr.op == "!") !truthy(value) else -toNumber(value)
            }
            is Expr.Binary -> evalBinary(expr, env)
            is Expr.Ternary -> if (truthy(eval(expr.condition, env))) eval(expr.whenTrue, env) else eval(expr.whenFalse, env)
            is Expr.Member -> member(eval(expr.target, env), expr.name)
            is Expr.Index -> index(eval(expr.target, env), eval(expr.index, env))
            is Expr.Call -> call(expr, env)
        }
    }

    private fun evalBinary(expr: Expr.Binary, env: Env): Any? {
        when (expr.op) {
            "&&" -> {
                val left = eval(expr.left, env)
                return if (truthy(left)) eval(expr.right, env) else left
            }
            "||" -> {
                val left = eval(expr.left, env)
                return if (truthy(left)) left else eval(expr.right, env)
            }
            "??" -> {
                val left = eval(expr.left, env)
                return left ?: eval(expr.right, env)
            }
        }
        val left = eval(expr.left, env)
        val right = eval(expr.right, env)
        return binary(expr.op, left, right)
    }

    fun binary(op: String, left: Any?, right: Any?): Any? = when (op) {
        "+" -> if (left is String || right is String) {
            val text = display(left) + display(right)
            if (text.length > MAX_STRING) throw ExprException("texto longo demais")
            text
        } else {
            toNumber(left) + toNumber(right)
        }
        "-" -> toNumber(left) - toNumber(right)
        "*" -> toNumber(left) * toNumber(right)
        "/" -> {
            val divisor = toNumber(right)
            if (divisor == 0.0) throw ExprException("divisao por zero")
            toNumber(left) / divisor
        }
        "%" -> {
            val divisor = toNumber(right)
            if (divisor == 0.0) throw ExprException("divisao por zero")
            toNumber(left) % divisor
        }
        "==" -> left == right
        "!=" -> left != right
        "<", "<=", ">", ">=" -> compare(op, left, right)
        else -> throw ExprException("operador desconhecido: $op")
    }

    private fun compare(op: String, left: Any?, right: Any?): Boolean {
        val order = if (left is String && right is String) {
            left.compareTo(right)
        } else {
            toNumber(left).compareTo(toNumber(right))
        }
        return when (op) {
            "<" -> order < 0
            "<=" -> order <= 0
            ">" -> order > 0
            else -> order >= 0
        }
    }

    private fun toNumber(value: Any?): Double = when (value) {
        is Double -> value
        null -> 0.0
        is Boolean -> if (value) 1.0 else 0.0
        is String -> value.trim().toDoubleOrNull() ?: throw ExprException("'$value' nao e um numero")
        else -> throw ExprException("valor nao numerico")
    }

    private fun member(target: Any?, name: String): Any? = when {
        name == "length" && target is String -> target.length.toDouble()
        name == "length" && target is List<*> -> target.size.toDouble()
        target is Map<*, *> -> target[name]
        else -> throw ExprException("campo '$name' indisponivel")
    }

    private fun index(target: Any?, index: Any?): Any? = when (target) {
        is List<*> -> {
            val i = toNumber(index).toInt()
            if (i in target.indices) target[i] else null
        }
        is String -> {
            val i = toNumber(index).toInt()
            if (i in target.indices) target[i].toString() else null
        }
        is Map<*, *> -> target[display(index)]
        else -> throw ExprException("valor nao indexavel")
    }

    private fun call(expr: Expr.Call, env: Env): Any? {
        val args = expr.args.map { eval(it, env) }
        actions?.let { handler ->
            if (handler.handles(expr.name)) return handler.call(expr.name, args)
        }
        return builtin(expr.name, args)
    }

    private fun builtin(name: String, args: List<Any?>): Any? {
        fun arg(i: Int): Any? = args.getOrNull(i)
        fun list(i: Int): List<*> = arg(i) as? List<*> ?: throw ExprException("$name espera uma lista")
        fun numbers(list: List<*>) = list.map { toNumber(it) }
        return when (name) {
            "round" -> {
                val digits = if (args.size > 1) toNumber(arg(1)).toInt().coerceIn(0, 10) else 0
                BigDecimal(toNumber(arg(0))).setScale(digits, RoundingMode.HALF_UP).toDouble()
            }
            "floor" -> Math.floor(toNumber(arg(0)))
            "ceil" -> Math.ceil(toNumber(arg(0)))
            "abs" -> Math.abs(toNumber(arg(0)))
            "min" -> (if (args.size == 1 && arg(0) is List<*>) numbers(list(0)) else args.map { toNumber(it) }).minOrNull()
                ?: throw ExprException("min sem valores")
            "max" -> (if (args.size == 1 && arg(0) is List<*>) numbers(list(0)) else args.map { toNumber(it) }).maxOrNull()
                ?: throw ExprException("max sem valores")
            "clamp" -> toNumber(arg(0)).coerceIn(toNumber(arg(1)), toNumber(arg(2)))
            "sum" -> numbers(list(0)).sum()
            "avg" -> numbers(list(0)).let { if (it.isEmpty()) throw ExprException("avg sem valores") else it.sum() / it.size }
            "len" -> when (val v = arg(0)) {
                is String -> v.length.toDouble()
                is List<*> -> v.size.toDouble()
                is Map<*, *> -> v.size.toDouble()
                else -> 0.0
            }
            "fixed" -> {
                val digits = toNumber(arg(1)).toInt().coerceIn(0, 10)
                String.format(Locale.ROOT, "%.${digits}f", toNumber(arg(0)))
            }
            "str" -> display(arg(0))
            "num" -> toNumber(arg(0))
            "upper" -> display(arg(0)).uppercase(Locale.ROOT)
            "lower" -> display(arg(0)).lowercase(Locale.ROOT)
            "join" -> list(0).joinToString(if (args.size > 1) display(arg(1)) else ", ") { display(it) }
            "includes" -> when (val c = arg(0)) {
                is String -> c.contains(display(arg(1)))
                is List<*> -> c.contains(arg(1))
                else -> false
            }
            "range" -> {
                val n = toNumber(arg(0)).toInt()
                if (n < 0 || n > MAX_RANGE) throw ExprException("range fora do limite")
                (0 until n).map { it.toDouble() }
            }
            "sort" -> list(0).sortedWith(compareBy<Any?> { if (it is Double) it else Double.MAX_VALUE }.thenBy { display(it) })
            "reverse" -> list(0).reversed()
            "slice" -> {
                val items = list(0)
                val from = toNumber(arg(1)).toInt().coerceIn(0, items.size)
                val to = if (args.size > 2) toNumber(arg(2)).toInt().coerceIn(from, items.size) else items.size
                items.subList(from, to)
            }
            "pluck" -> list(0).map { (it as? Map<*, *>)?.get(display(arg(1))) }
            else -> throw ExprException("funcao desconhecida: $name")
        }
    }
}
