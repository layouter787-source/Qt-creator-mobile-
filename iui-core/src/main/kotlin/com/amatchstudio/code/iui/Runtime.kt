package com.amatchstudio.code.iui

/** O que o Intelligent UI pode pedir ao app. Cada chamada vem de um clique do usuario. */
interface QdlHost {
    /** Envia uma nova mensagem do usuario ao modelo (o unico caminho de volta ate ele). */
    fun issueNewTurn(text: String)

    fun copy(text: String)

    /** Insere texto/codigo no editor (o app decide e pede confirmacao). */
    fun insert(text: String)

    /** Apenas http/https chegam aqui. */
    fun openUrl(url: String)

    /** Abre no editor um ficheiro do projeto; o app valida o caminho. */
    fun openFile(path: String) = Unit
}

/** Handler de evento ja ligado ao escopo onde foi declarado (variaveis de {#each}, {@let}). */
class Handler(val statements: List<Stmt>, val scope: Env)

/** No resolvido: tipo do catalogo, propriedades ja avaliadas, texto, filhos e handlers. */
class UiNode(
    val key: String,
    val type: String,
    val props: Map<String, Any?>,
    val text: String,
    val children: List<UiNode>,
    val handlers: Map<String, Handler>,
)

data class ResolvedDocument(val nodes: List<UiNode>, val diagnostics: List<Diagnostic>)

/**
 * Uma resposta com Intelligent UI. Guarda o ESTADO LOCAL (sliders, campos, checklists...) e o
 * programa compilado. Interagir muda o estado aqui, sem chamar o modelo; durante o streaming,
 * [update] troca o programa mas preserva o estado ja alterado pelo usuario (chaveado pelo nome).
 *
 * Nao e thread-safe: use sempre da mesma thread (a principal, no app).
 */
class QdlSession(private val host: QdlHost) {
    companion object {
        const val MAX_RESOLVED_NODES = 600
        const val MAX_EACH_ITEMS = 200
        const val MAX_TURN_TEXT = 4_000
        const val MAX_LIST_ITEMS = 200
        private val ACTION_NAMES = setOf("issueNewTurn", "copy", "insert", "openUrl", "openFile", "submit", "toggle", "set", "push", "removeAt")
    }

    private val state = LinkedHashMap<String, Any?>()
    private var program = ParseResult(emptyList(), emptyList(), false)
    private val runtimeDiagnostics = ArrayList<Diagnostic>()

    /** Aumenta a cada mudanca de estado ou de programa; a UI observa isto para redesenhar. */
    var revision: Int = 0
        private set

    fun update(source: String, complete: Boolean) {
        program = Qdl.parse(source, complete)
        revision++
    }

    fun stateSnapshot(): Map<String, Any?> = LinkedHashMap(state)

    /** Repõe o que a pessoa já tinha mudado, quando a conversa é reaberta. */
    fun restore(values: Map<String, Any?>) {
        state.putAll(values)
        revision++
    }

    /**
     * O que pertence a um componente e nao foi declarado pelo modelo: uma pergunta ja respondida, uma seccao
     * aberta. Vive com o resto do estado, por isso volta quando a conversa e reaberta.
     */
    fun local(key: String): Any? = state["#$key"]

    fun setLocal(key: String, value: Any?) {
        state["#$key"] = value
        revision++
    }

    fun resolve(): ResolvedDocument = Resolver().run()

    private inner class Resolver {
        private val diagnostics = ArrayList<Diagnostic>()
        private var produced = 0

        fun run(): ResolvedDocument {
            // Enquanto o texto ainda chega, diagnosticos de construcoes incompletas sao esperados.
            val relevant = if (program.complete) program.diagnostics else program.diagnostics.filter {
                it.code != "unterminated_braced_value" && it.code != "unterminated_tag" && it.code != "unclosed_tag" &&
                    it.code != "unclosed_block" && it.code != "unclosed_code"
            }
            diagnostics += relevant
            diagnostics += runtimeDiagnostics
            val root = Env(null, state)
            val nodes = resolveNodes(program.nodes, root.child(), "n")
            return ResolvedDocument(nodes, diagnostics.distinct())
        }

        private fun report(code: String, message: String) {
            if (diagnostics.size < 50) diagnostics += Diagnostic(code, message)
        }

        private fun evaluate(expr: Expr, env: Env, where: String): Any? = try {
            Evaluator().eval(expr, env)
        } catch (error: RuntimeException) {
            report("expression_error", "$where: ${error.message}")
            null
        }

        private fun resolveNodes(list: List<Node>, env: Env, path: String): List<UiNode> {
            val out = ArrayList<UiNode>()
            list.forEachIndexed { index, node ->
                val key = "$path.$index"
                when (node) {
                    is StateDecl -> declareState(node, env)
                    is LetDecl -> env.define(node.name, evaluate(node.value, env, "let ${node.name}"))
                    is Element -> resolveElement(node, env, key)?.let { out += it }
                    is IfNode -> {
                        val chosen = chooseBranch(node, env)
                        if (chosen != null) out += resolveNodes(chosen.body, env.child(), "$key.if")
                    }
                    is EachNode -> eachItems(node, env, key) { itemEnv, itemKey ->
                        out += resolveNodes(node.body, itemEnv, itemKey)
                    }
                    is TextNode -> Unit // texto solto fora de um elemento textual nao tem onde aparecer
                }
            }
            return out
        }

        private fun declareState(node: StateDecl, env: Env) {
            if (!state.containsKey(node.name)) state[node.name] = evaluate(node.init, env, "state ${node.name}")
        }

        private fun chooseBranch(node: IfNode, env: Env): Branch? =
            node.branches.firstOrNull { branch ->
                branch.condition == null || Evaluator.truthy(evaluate(branch.condition, env, "if"))
            }

        private fun eachItems(node: EachNode, env: Env, key: String, body: (Env, String) -> Unit) {
            val items = evaluate(node.list, env, "each") as? List<*>
            if (items == null) {
                report("expression_error", "each: a expressão não é uma lista")
                return
            }
            if (items.size > MAX_EACH_ITEMS) report("each_truncated", "lista cortada em $MAX_EACH_ITEMS itens")
            items.take(MAX_EACH_ITEMS).forEachIndexed { i, item ->
                val itemEnv = env.child()
                itemEnv.define(node.item, item)
                node.index?.let { itemEnv.define(it, i.toDouble()) }
                body(itemEnv, "$key[$i]")
            }
        }

        private fun resolveElement(element: Element, env: Env, key: String): UiNode? {
            if (++produced > MAX_RESOLVED_NODES) {
                if (produced == MAX_RESOLVED_NODES + 1) report("too_many_nodes", "limite de $MAX_RESOLVED_NODES elementos na tela")
                return null
            }
            val spec = Catalog.components[element.name] ?: return null
            val props = LinkedHashMap<String, Any?>()
            val handlers = LinkedHashMap<String, Handler>()
            for (prop in element.props) {
                when (val value = prop.value) {
                    is PropValue.Literal -> props[prop.name] = value.value
                    is PropValue.Expression -> {
                        val result = coerce(spec.props[prop.name], evaluate(value.expr, env, "${element.name}.${prop.name}"))
                        if (result != null) props[prop.name] = result
                    }
                    is PropValue.Handler -> handlers[prop.name] = Handler(value.statements, env)
                }
            }

            val childEnv = env.child()
            return if (spec.textual) {
                val text = StringBuilder()
                val children = ArrayList<UiNode>()
                collectText(element.children, childEnv, key, text, children)
                val raw = text.toString()
                val finalText = if (spec.raw) raw.trimEnd('\n') else raw.replace(Regex("\\s*\\n\\s*"), " ").trim()
                UiNode(key, element.name, props, finalText, children, handlers)
            } else {
                UiNode(key, element.name, props, "", resolveNodes(element.children, childEnv, key), handlers)
            }
        }

        private fun collectText(list: List<Node>, env: Env, path: String, out: StringBuilder, children: MutableList<UiNode>) {
            list.forEachIndexed { index, node ->
                val key = "$path.$index"
                when (node) {
                    is TextNode -> node.parts.forEach { part ->
                        when (part) {
                            is TextPart.Lit -> out.append(part.text)
                            is TextPart.Interp -> out.append(Evaluator.display(evaluate(part.expr, env, "texto")))
                        }
                    }
                    is LetDecl -> env.define(node.name, evaluate(node.value, env, "let ${node.name}"))
                    is StateDecl -> declareState(node, env)
                    is IfNode -> chooseBranch(node, env)?.let { collectText(it.body, env.child(), "$key.if", out, children) }
                    is EachNode -> eachItems(node, env, key) { itemEnv, itemKey ->
                        collectText(node.body, itemEnv, itemKey, out, children)
                    }
                    is Element -> resolveElement(node, env, key)?.let { children += it }
                }
            }
        }

        private fun coerce(spec: Catalog.PropSpec?, value: Any?): Any? {
            val kind = spec?.kind ?: return value
            return when (kind) {
                Catalog.Kind.NUMBER -> (value as? Double) ?: (value as? String)?.toDoubleOrNull()
                Catalog.Kind.BOOL -> Evaluator.truthy(value)
                Catalog.Kind.STRING -> if (value == null) null else Evaluator.display(value)
                Catalog.Kind.ENUM -> (value as? String)?.takeIf { it in spec.values }
                Catalog.Kind.ANY, Catalog.Kind.HANDLER -> value
            }
        }
    }

    // ------------------------------------------------------------------ interacao

    /**
     * Executa um handler. Atribuicoes so valem para nomes declarados com {@state}; as acoes
     * (issueNewTurn, copy, insert, openUrl, toggle, set, push, removeAt) so existem aqui.
     * [eventValue] chega como `$value` (numero do slider, texto do campo, booleano, opcao escolhida).
     */
    fun dispatch(handler: Handler, eventValue: Any?) {
        val env = handler.scope.child()
        env.define("\$value", eventValue)
        val actions = SessionActions()
        val evaluator = Evaluator(actions)
        var changed = false
        for (statement in handler.statements) {
            try {
                when (statement) {
                    is Stmt.Assign -> {
                        if (!state.containsKey(statement.name)) {
                            throw ExprException("'${statement.name}' não é um estado declarado com {@state}")
                        }
                        val right = evaluator.eval(statement.value, env)
                        state[statement.name] = when (statement.op) {
                            "=" -> right
                            "+=" -> evaluator.binary("+", state[statement.name], right)
                            "-=" -> evaluator.binary("-", state[statement.name], right)
                            else -> throw ExprException("operador ${statement.op} inválido")
                        }
                        changed = true
                    }
                    is Stmt.Eval -> evaluator.eval(statement.expr, env)
                }
            } catch (error: RuntimeException) {
                if (runtimeDiagnostics.size < 20) runtimeDiagnostics += Diagnostic("handler_error", error.message ?: "erro")
                changed = true // redesenha para mostrar o diagnostico
            }
        }
        if (changed || actions.changed) revision++
    }

    private inner class SessionActions : ActionHandler {
        var changed = false

        override fun handles(name: String): Boolean = name in ACTION_NAMES

        private fun text(args: List<Any?>): String {
            val value = Evaluator.display(args.getOrNull(0))
            if (value.isBlank()) throw ExprException("texto vazio")
            return value.take(MAX_TURN_TEXT)
        }

        /** Um formulario segue como texto legivel: a pessoa ve o que enviou e qualquer modelo o entende. */
        private fun form(title: String, values: Any?): String {
            val fields = values as? Map<*, *> ?: state.filterKeys { !it.startsWith("#") }
            return (title + fields.entries.joinToString("") { (name, value) -> "\n- $name: " + Evaluator.display(value).ifBlank { "—" } }).take(MAX_TURN_TEXT)
        }

        private fun stateName(args: List<Any?>): String {
            val name = Evaluator.display(args.getOrNull(0))
            if (!state.containsKey(name)) throw ExprException("'$name' não é um estado declarado")
            return name
        }

        override fun call(name: String, args: List<Any?>): Any? {
            when (name) {
                "issueNewTurn" -> host.issueNewTurn(text(args))
                "submit" -> host.issueNewTurn(form(text(args), args.getOrNull(1)))
                "copy" -> host.copy(text(args))
                "insert" -> host.insert(text(args))
                "openFile" -> host.openFile(text(args).trim())
                "openUrl" -> {
                    val url = text(args).trim()
                    if (!(url.startsWith("https://") || url.startsWith("http://"))) {
                        throw ExprException("openUrl só aceita http/https")
                    }
                    host.openUrl(url)
                }
                "toggle" -> {
                    val key = stateName(args)
                    state[key] = !Evaluator.truthy(state[key])
                    changed = true
                }
                "set" -> {
                    state[stateName(args)] = args.getOrNull(1)
                    changed = true
                }
                "push" -> {
                    val key = stateName(args)
                    val current = state[key] as? List<*> ?: emptyList<Any?>()
                    if (current.size >= MAX_LIST_ITEMS) throw ExprException("lista cheia")
                    state[key] = current + args.getOrNull(1)
                    changed = true
                }
                "removeAt" -> {
                    val key = stateName(args)
                    val current = state[key] as? List<*> ?: throw ExprException("'$key' não é uma lista")
                    val index = (args.getOrNull(1) as? Double)?.toInt() ?: throw ExprException("índice inválido")
                    if (index in current.indices) state[key] = current.filterIndexed { i, _ -> i != index }
                    changed = true
                }
            }
            return null
        }
    }
}
