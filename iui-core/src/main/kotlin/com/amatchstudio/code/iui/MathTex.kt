package com.amatchstudio.code.iui

/** Uma fórmula já lida. Quem desenha só tem de medir e colocar. */
sealed interface MathNode {
    enum class Look { ITALIC, ROMAN, BOLD, OPERATOR, BIG }

    data class Row(val items: List<MathNode>) : MathNode
    data class Symbol(val text: String, val look: Look, val spaced: Boolean = false) : MathNode
    data class Fraction(val top: MathNode, val bottom: MathNode, val line: Boolean = true) : MathNode
    data class Root(val body: MathNode, val index: MathNode?) : MathNode
    data class Scripts(val base: MathNode, val above: MathNode?, val below: MathNode?, val stacked: Boolean) : MathNode
    data class Grid(val rows: List<List<MathNode>>, val alternating: Boolean) : MathNode
    data class Fence(val left: String, val body: MathNode, val right: String) : MathNode
    data class Accent(val body: MathNode, val mark: String) : MathNode
    data class Space(val em: Double) : MathNode
}

/** Leitor do LaTeX que os modelos usam em respostas. Nunca falha: um comando desconhecido aparece pelo nome. */
object MathTex {
    private const val MAX = 6_000
    private const val MAX_DEPTH = 40

    fun parse(tex: String): MathNode = Reader(tex.take(MAX)).run { row { false } }

    private val letters = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ϵ", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η",
        "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π",
        "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ", "phi" to "ϕ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
        "ell" to "ℓ", "hbar" to "ℏ", "partial" to "∂", "imath" to "ı",
    )
    private val upright = mapOf(
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
        "infty" to "∞", "nabla" to "∇", "forall" to "∀", "exists" to "∃", "emptyset" to "∅", "varnothing" to "∅", "neg" to "¬", "lnot" to "¬",
        "ldots" to "…", "dots" to "…", "cdots" to "⋯", "vdots" to "⋮", "ddots" to "⋱", "prime" to "′", "degree" to "°", "circ" to "∘", "angle" to "∠",
        "%" to "%", "$" to "$", "#" to "#", "_" to "_", "{" to "{", "}" to "}", "&" to "&", "|" to "‖", "lvert" to "|", "rvert" to "|",
        "langle" to "⟨", "rangle" to "⟩", "lfloor" to "⌊", "rfloor" to "⌋", "lceil" to "⌈", "rceil" to "⌉", "Re" to "ℜ", "Im" to "ℑ", "top" to "⊤", "bot" to "⊥",
    )
    private val operators = mapOf(
        "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓", "ast" to "∗", "star" to "⋆", "oplus" to "⊕", "otimes" to "⊗",
        "leq" to "≤", "le" to "≤", "geq" to "≥", "ge" to "≥", "neq" to "≠", "ne" to "≠", "approx" to "≈", "equiv" to "≡", "sim" to "∼", "simeq" to "≃", "cong" to "≅",
        "propto" to "∝", "ll" to "≪", "gg" to "≫", "in" to "∈", "notin" to "∉", "ni" to "∋", "subset" to "⊂", "subseteq" to "⊆", "supset" to "⊃", "supseteq" to "⊇",
        "cup" to "∪", "cap" to "∩", "setminus" to "∖", "land" to "∧", "wedge" to "∧", "lor" to "∨", "vee" to "∨", "mid" to "∣", "parallel" to "∥", "perp" to "⊥",
        "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "gets" to "←", "leftrightarrow" to "↔", "Rightarrow" to "⇒", "implies" to "⟹", "Leftarrow" to "⇐",
        "Leftrightarrow" to "⇔", "iff" to "⟺", "mapsto" to "↦", "uparrow" to "↑", "downarrow" to "↓", "longrightarrow" to "⟶", "colon" to ":",
        "therefore" to "∴", "because" to "∵", "models" to "⊨", "vdash" to "⊢",
    )
    private val big = mapOf(
        "sum" to "∑", "prod" to "∏", "coprod" to "∐", "int" to "∫", "iint" to "∬", "iiint" to "∭", "oint" to "∮", "bigcup" to "⋃", "bigcap" to "⋂", "bigoplus" to "⨁", "bigotimes" to "⨂",
    )
    private val names = setOf("sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh", "log", "ln", "lg", "exp", "det", "dim", "ker", "deg", "gcd", "arg", "Pr")
    private val limits = setOf("lim", "max", "min", "sup", "inf", "limsup", "liminf", "argmax", "argmin")
    private val spaces = mapOf("," to 0.17, ":" to 0.22, ">" to 0.22, ";" to 0.28, " " to 0.25, "!" to -0.12, "quad" to 1.0, "qquad" to 2.0)
    private val accents = mapOf("hat" to "^", "widehat" to "^", "bar" to "¯", "overline" to "¯", "vec" to "→", "overrightarrow" to "→", "dot" to "˙", "ddot" to "¨", "tilde" to "~", "widetilde" to "~", "underline" to "_")
    private val double = mapOf('R' to "ℝ", 'N' to "ℕ", 'Z' to "ℤ", 'Q' to "ℚ", 'C' to "ℂ", 'P' to "ℙ", 'H' to "ℍ", 'E' to "𝔼", 'F' to "𝔽", '1' to "𝟙")
    private val ignored = setOf("displaystyle", "textstyle", "scriptstyle", "limits", "nolimits", "nonumber", "notag", "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr", "biggl", "biggr", "middle")

    private class Reader(private val src: String, private var depth: Int = 0) {
        private var at = 0

        private fun blanks() { while (at < src.length && src[at].isWhitespace()) at++ }

        private fun command(): String {
            at++
            if (at >= src.length) return ""
            if (!src[at].isLetter()) return src[at++].toString()
            val start = at
            while (at < src.length && src[at].isLetter()) at++
            return src.substring(start, at)
        }

        private fun peekCommand(name: String) = src.startsWith("\\$name", at) && src.getOrNull(at + 1 + name.length)?.isLetter() != true

        fun row(stop: () -> Boolean): MathNode {
            val out = ArrayList<MathNode>()
            if (++depth > MAX_DEPTH) { at = src.length; depth--; return MathNode.Row(out) }
            while (true) {
                blanks()
                if (at >= src.length || stop()) break
                val c = src[at]
                if (c == '}' || c == '&') { at++; continue }
                if (c == '^' || c == '_') {
                    at++
                    val script = argument()
                    val previous = out.removeLastOrNull() ?: MathNode.Row(emptyList())
                    out += if (previous is MathNode.Scripts && (if (c == '^') previous.above else previous.below) == null) {
                        if (c == '^') previous.copy(above = script) else previous.copy(below = script)
                    } else MathNode.Scripts(
                        previous, script.takeIf { c == '^' }, script.takeIf { c == '_' },
                        stacked = previous is MathNode.Symbol && (previous.look == MathNode.Look.BIG && previous.text !in "∫∬∭∮" || previous.text in limits),
                    )
                    continue
                }
                if (c == '\'') {
                    at++
                    val previous = out.removeLastOrNull() ?: MathNode.Row(emptyList())
                    val prime = MathNode.Symbol("′", MathNode.Look.ROMAN)
                    out += if (previous is MathNode.Scripts && previous.above != null) previous.copy(above = MathNode.Row(listOf(previous.above, prime))) else MathNode.Scripts(previous, prime, null, false)
                    continue
                }
                atom()?.let { out += it }
            }
            depth--
            return out.singleOrNull() ?: MathNode.Row(out)
        }

        private fun group(): MathNode {
            at++
            val body = row { src[at] == '}' }
            if (at < src.length) at++
            return body
        }

        private fun argument(): MathNode {
            blanks()
            if (at >= src.length) return MathNode.Row(emptyList())
            // `\\frac\\frac\\frac…` desce sem abrir chavetas: conta como profundidade na mesma.
            if (++depth > MAX_DEPTH) { at = src.length; depth--; return MathNode.Row(emptyList()) }
            val found = if (src[at] == '{') group() else atom() ?: MathNode.Row(emptyList())
            depth--
            return found
        }

        private fun raw(): String {
            blanks()
            if (src.getOrNull(at) != '{') return if (at < src.length) src[at++].toString() else ""
            var level = 0
            val start = at + 1
            while (at < src.length) {
                if (src[at] == '{') level++
                if (src[at] == '}' && --level == 0) return src.substring(start, at++)
                at++
            }
            return src.substring(start.coerceAtMost(src.length))
        }

        private fun delimiter(): String {
            blanks()
            if (at >= src.length) return ""
            val text = if (src[at] == '\\') command().let { upright[it] ?: operators[it] ?: "" } else src[at++].toString()
            return if (text == ".") "" else text
        }

        private fun atom(): MathNode? {
            val c = src[at]
            if (c == '{') return group()
            if (c != '\\') {
                at++
                return when {
                    c.isDigit() || c == '.' && src.getOrNull(at)?.isDigit() == true -> {
                        val start = at - 1
                        while (at < src.length && (src[at].isDigit() || src[at] in ".," && src.getOrNull(at + 1)?.isDigit() == true)) at++
                        MathNode.Symbol(src.substring(start, at), MathNode.Look.ROMAN)
                    }
                    c.isLetter() -> MathNode.Symbol(c.toString(), MathNode.Look.ITALIC)
                    c in "+=<>*:" -> MathNode.Symbol(if (c == '*') "∗" else c.toString(), MathNode.Look.OPERATOR, true)
                    c == '-' -> MathNode.Symbol("−", MathNode.Look.OPERATOR, true)
                    c == '~' -> MathNode.Space(0.25)
                    c == ',' -> MathNode.Row(listOf(MathNode.Symbol(",", MathNode.Look.ROMAN), MathNode.Space(0.17)))
                    else -> MathNode.Symbol(c.toString(), MathNode.Look.ROMAN)
                }
            }
            val name = command()
            letters[name]?.let { return MathNode.Symbol(it, MathNode.Look.ITALIC) }
            upright[name]?.let { return MathNode.Symbol(it, MathNode.Look.ROMAN) }
            operators[name]?.let { return MathNode.Symbol(it, MathNode.Look.OPERATOR, true) }
            big[name]?.let { return MathNode.Symbol(it, MathNode.Look.BIG) }
            spaces[name]?.let { return MathNode.Space(it) }
            accents[name]?.let { return MathNode.Accent(argument(), it) }
            if (name in names || name in limits) return MathNode.Symbol(name, MathNode.Look.ROMAN, spaced = false).let { MathNode.Row(listOf(it)).takeIf { _ -> name in names } ?: it }
            if (name in ignored || name.isEmpty()) return null
            return when (name) {
                "frac", "dfrac", "tfrac", "cfrac" -> MathNode.Fraction(argument(), argument())
                "binom" -> MathNode.Fence("(", MathNode.Fraction(argument(), argument(), line = false), ")")
                "sqrt" -> {
                    blanks()
                    var index: MathNode? = null
                    if (src.getOrNull(at) == '[') { at++; index = row { src[at] == ']' }; if (at < src.length) at++ }
                    MathNode.Root(argument(), index)
                }
                "text", "mathrm", "operatorname", "textrm", "mathsf", "mathtt", "textit" -> MathNode.Symbol(raw(), MathNode.Look.ROMAN)
                "mathbf", "boldsymbol", "textbf", "bm" -> raw().let { text -> if ('\\' in text && depth < MAX_DEPTH) Reader(text, depth + 1).row { false } else MathNode.Symbol(text, MathNode.Look.BOLD) }
                "mathbb" -> MathNode.Symbol(raw().map { double[it] ?: it.toString() }.joinToString(""), MathNode.Look.ROMAN)
                "mathcal", "mathscr", "mathfrak", "boxed", "color" -> argument()
                "left" -> {
                    val open = delimiter()
                    val body = row { peekCommand("right") }
                    if (at < src.length) command()
                    MathNode.Fence(open, body, delimiter())
                }
                "right" -> { delimiter(); null }
                "begin" -> environment(raw())
                "end" -> { raw(); null }
                "\\" -> null
                else -> MathNode.Symbol(name, MathNode.Look.ROMAN)
            }
        }

        private fun environment(kind: String): MathNode {
            blanks()
            if (kind == "array" && src.getOrNull(at) == '{') raw()
            val rows = ArrayList<List<MathNode>>()
            var cells = ArrayList<MathNode>()
            while (true) {
                cells += row { src[at] == '&' || peekCommand("end") || src.startsWith("\\\\", at) }
                if (at >= src.length) break
                if (src[at] == '&') { at++; continue }
                rows += cells
                cells = ArrayList()
                if (peekCommand("end")) { command(); raw(); break }
                at += 2
                if (rows.size >= 40) break
            }
            if (cells.isNotEmpty()) rows += cells
            val grid = MathNode.Grid(rows.filterNot { row -> row.all { it == MathNode.Row(emptyList()) } }, alternating = kind.startsWith("align") || kind == "cases" || kind.startsWith("split"))
            return when (kind) {
                "pmatrix" -> MathNode.Fence("(", grid, ")")
                "bmatrix" -> MathNode.Fence("[", grid, "]")
                "vmatrix" -> MathNode.Fence("|", grid, "|")
                "Bmatrix" -> MathNode.Fence("{", grid, "}")
                "cases" -> MathNode.Fence("{", grid, "")
                else -> grid
            }
        }
    }
}
