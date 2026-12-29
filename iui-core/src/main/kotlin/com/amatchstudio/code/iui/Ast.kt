package com.amatchstudio.code.iui

/** Diagnostico do compilador/runtime (propriedade removida, tag sem fechar, expressao que falhou...). */
data class Diagnostic(val code: String, val message: String)

sealed class TextPart {
    data class Lit(val text: String) : TextPart()
    data class Interp(val expr: Expr) : TextPart()
}

sealed class PropValue {
    data class Literal(val value: Any?) : PropValue()
    data class Expression(val expr: Expr) : PropValue()
    data class Handler(val statements: List<Stmt>) : PropValue()
}

data class Prop(val name: String, val value: PropValue)

sealed class Node

data class TextNode(val parts: List<TextPart>) : Node()

data class Element(val name: String, val props: List<Prop>, val children: List<Node>) : Node()

/** `{@state nome = expr}`: estado local; o valor inicial so vale na primeira vez em que o nome aparece. */
data class StateDecl(val name: String, val init: Expr) : Node()

/** `{@let nome = expr}`: valor derivado, recalculado a cada renderizacao. */
data class LetDecl(val name: String, val value: Expr) : Node()

data class Branch(val condition: Expr?, val body: List<Node>)

data class IfNode(val branches: List<Branch>) : Node()

data class EachNode(val list: Expr, val item: String, val index: String?, val body: List<Node>) : Node()

data class ParseResult(val nodes: List<Node>, val diagnostics: List<Diagnostic>, val complete: Boolean)

/**
 * Catalogo: o que o modelo pode pedir. O compilador remove tudo o que nao esta aqui (componente
 * desconhecido vira texto, propriedade desconhecida ou com valor invalido e descartada e registrada).
 */
object Catalog {
    enum class Kind { STRING, NUMBER, BOOL, ENUM, ANY, HANDLER }

    data class PropSpec(val kind: Kind, val values: Set<String> = emptySet())

    data class ComponentSpec(
        val name: String,
        val props: Map<String, PropSpec>,
        /** Sem filhos (`<slider ... />`). */
        val void: Boolean = false,
        /** Filhos sao texto em linha (titulo, botao...), nao blocos Markdown. */
        val textual: Boolean = false,
        /** O conteudo e texto tal e qual: codigo, saida de um comando, formula ou diagrama. */
        val raw: Boolean = false,
    )

    private val tones = setOf("info", "success", "warning", "error", "neutral")

    /** Cores com nome; o aspeto exato de cada uma é decidido por quem desenha. */
    val colors = setOf("blue", "orange", "teal", "yellow", "pink", "green", "purple", "red", "gray")
    private fun color() = "color" to oneOf(*colors.toTypedArray())

    private fun str() = PropSpec(Kind.STRING)
    private fun num() = PropSpec(Kind.NUMBER)
    private fun bool() = PropSpec(Kind.BOOL)
    private fun any() = PropSpec(Kind.ANY)
    private fun handler() = PropSpec(Kind.HANDLER)
    private fun oneOf(vararg values: String) = PropSpec(Kind.ENUM, values.toSet())

    private fun spec(
        name: String,
        vararg props: Pair<String, PropSpec>,
        void: Boolean = false,
        textual: Boolean = false,
        raw: Boolean = false,
    ) = ComponentSpec(name, props.toMap(), void, textual || raw, raw)

    /** Elementos de formatacao em linha: viram marcadores Markdown no texto que os contem. */
    val inlineFormatting: Set<String> = setOf("bold", "italic", "code", "link")

    val components: Map<String, ComponentSpec> = listOf(
        // layout
        spec(
            "box",
            "border" to bool(), "padding" to num(), "gap" to num(),
            "direction" to oneOf("row", "column"),
            "align" to oneOf("start", "center", "end", "stretch"),
            "scroll" to bool(),
        ),
        spec("grid", "columns" to num(), "gap" to num()),
        spec("divider", void = true),
        spec("spacer", "size" to num(), void = true),
        spec("card", color(), "title" to str(), "subtitle" to str(), "image" to str(), "onClick" to handler()),
        spec("tabs", color(), "options" to any(), "value" to any(), "onChange" to handler(), void = true),
        spec("details", color(), "title" to str(), "open" to bool()),
        spec("callout", "tone" to oneOf(*tones.toTypedArray()), "title" to str()),
        // texto
        spec("title", color(), "size" to oneOf("sm", "md", "lg", "xl"), textual = true),
        spec("text", color(), textual = true),
        spec("caption", textual = true),
        spec("badge", color(), "tone" to oneOf(*tones.toTypedArray()), textual = true),
        spec("bullet", color(), "ordered" to bool(), "index" to num(), "level" to num(), "checked" to bool(), textual = true),
        spec("quote", textual = true),
        spec("codeblock", "language" to str(), "title" to str(), raw = true),
        spec("terminal", "title" to str(), raw = true),
        spec("diff", "path" to str(), raw = true),
        spec("math", raw = true),
        spec("diagram", color(), "title" to str(), "direction" to oneOf("down", "right"), "nodes" to any(), "edges" to any(), raw = true),
        spec("file", "path" to str(), "line" to num(), "label" to str(), void = true),
        spec("bold", textual = true),
        spec("italic", textual = true),
        spec("code", textual = true),
        spec("link", "href" to str(), textual = true),
        // entradas (o estado muda localmente, sem chamar o modelo)
        spec(
            "slider", color(),
            "min" to num(), "max" to num(), "step" to num(), "value" to num(),
            "label" to str(), "unit" to str(), "onChange" to handler(),
            void = true,
        ),
        spec(
            "input",
            "value" to str(), "placeholder" to str(), "label" to str(),
            "multiline" to bool(), "type" to oneOf("text", "number"), "error" to str(), "onChange" to handler(),
            void = true,
        ),
        spec("date", "label" to str(), "value" to str(), "onChange" to handler(), void = true),
        spec("checkbox", "checked" to bool(), "label" to str(), "onChange" to handler(), void = true),
        spec("switch", "checked" to bool(), "label" to str(), "onChange" to handler(), void = true),
        spec("select", "options" to any(), "value" to any(), "label" to str(), "onChange" to handler(), void = true),
        spec(
            "choice", color(),
            "options" to any(), "value" to any(), "multi" to bool(), "label" to str(),
            "onChange" to handler(),
            void = true,
        ),
        spec(
            "button", color(),
            "onClick" to handler(),
            "variant" to oneOf("primary", "secondary", "text"),
            "block" to bool(), "disabled" to bool(), "icon" to str(),
            textual = true,
        ),
        // uma pergunta com botao de enviar proprio; a resposta segue como mensagem
        spec("question", color(), "text" to str(), "options" to any(), "multi" to bool(), "other" to bool(), void = true),
        // dados
        spec("image", "src" to str(), "alt" to str(), "caption" to str(), void = true),
        spec("gallery", "images" to any(), void = true),
        spec("carousel"),
        spec("table", color(), "title" to str(), "columns" to any(), "rows" to any(), void = true),
        spec("chart", color(), "title" to str(), "kind" to oneOf("bar", "column", "line", "area", "pie"), "data" to any(), "series" to any(), "stacked" to bool(), "unit" to str(), void = true),
        spec(
            "metric", color(),
            "label" to str(), "value" to any(), "detail" to str(),
            "trend" to oneOf("up", "down", "flat"),
            void = true,
        ),
        spec("progress", color(), "value" to num(), "max" to num(), "label" to str(), "detail" to str(), void = true),
        spec("timeline"),
        spec("step", "state" to oneOf("pending", "running", "done", "error"), "title" to str(), textual = true),
    ).associateBy { it.name }

    /** Nomes que os modelos trazem de outras bibliotecas: sao o mesmo componente, com um atributo ja escolhido. */
    private val aliases: Map<String, Pair<String, Map<String, String>>> = mapOf(
        "row" to ("box" to mapOf("direction" to "row")), "flow" to ("box" to mapOf("direction" to "row")),
        "column" to ("box" to emptyMap()), "stack" to ("box" to emptyMap()), "list" to ("box" to emptyMap()), "form" to ("box" to emptyMap()),
        "textarea" to ("input" to mapOf("multiline" to "true")), "datepicker" to ("date" to emptyMap()),
        "radiogroup" to ("choice" to emptyMap()), "segmented" to ("tabs" to emptyMap()),
        "stat" to ("metric" to emptyMap()), "accordion" to ("details" to emptyMap()), "flowchart" to ("diagram" to emptyMap()),
        "blockquote" to ("quote" to emptyMap()), "formula" to ("math" to emptyMap()),
    )

    val names: Set<String> = components.keys + aliases.keys

    fun canonical(name: String): String = aliases[name]?.first ?: name

    fun implied(name: String): Map<String, String> = aliases[name]?.second.orEmpty()

    fun isComponent(name: String): Boolean = name in names
}
