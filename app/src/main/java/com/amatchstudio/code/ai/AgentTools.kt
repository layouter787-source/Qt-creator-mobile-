package com.amatchstudio.code.ai

import com.amatchstudio.code.aiclient.ChatMessage
import com.amatchstudio.code.aiclient.ToolCall
import com.amatchstudio.code.aiclient.ToolSpec
import java.io.File
import java.nio.file.FileSystems
import org.json.JSONArray
import org.json.JSONObject

/** O que o agente pode fazer sem perguntar. Comandos e remoções perguntam em todos os modos. */
enum class AgentMode(val label: String, val detail: String) {
    ASK("Perguntar", "Cada alteração espera pela tua aprovação."),
    EDITS("Aceitar edições", "Cria e edita ficheiros sozinho. Comandos, mudanças de lugar e remoções continuam a perguntar."),
    PLAN("Só planear", "Lê e investiga, e apresenta um plano sem mudar nada."),
}

/** Uma pergunta do agente com respostas prontas a tocar. */
data class AgentQuestion(val question: String, val options: List<String>, val multiple: Boolean)

/** As ferramentas do agente: nomes, descrições e argumentos, tal como o modelo os vê. */
object AgentTools {
    private class Arg(val name: String, val type: String, val description: String, val required: Boolean = true, val values: List<String> = emptyList(), val items: String? = null)

    private fun tool(name: String, description: String, vararg args: Arg): ToolSpec {
        val properties = JSONObject()
        args.forEach { arg ->
            properties.put(arg.name, JSONObject().put("type", arg.type).put("description", arg.description).apply {
                if (arg.values.isNotEmpty()) put("enum", JSONArray(arg.values))
                arg.items?.let { put("items", JSONObject(it)) }
            })
        }
        val schema = JSONObject().put("type", "object").put("properties", properties).put("required", JSONArray(args.filter { it.required }.map { it.name }))
        return ToolSpec(name, description, schema.toString())
    }

    private val path = Arg("path", "string", "Caminho relativo à raiz do projeto.")

    private val updateTasks = tool(
        "update_tasks",
        "Cria ou atualiza a lista de tarefas que o utilizador vê ao vivo. Usa-a quando o pedido precisa de três ou mais passos. Manda sempre a lista completa. " +
            "Só uma tarefa fica in_progress de cada vez; marca completed logo que o resultado prove que está feita, sem juntar várias. Se algo falhar, mantém-na in_progress ou acrescenta uma tarefa. " +
            "Tarefas concretas deste pedido, nunca etapas genéricas. Podes chamá-la na mesma resposta que a ferramenta seguinte.",
        Arg(
            "tasks", "array", "A lista completa, pela ordem de execução.",
            items = """{"type":"object","properties":{"title":{"type":"string","description":"O que fazer: Corrigir o botão"},"doing":{"type":"string","description":"O mesmo, a acontecer: A corrigir o botão"},"status":{"type":"string","enum":["pending","in_progress","completed"]}},"required":["title","doing","status"]}""",
        ),
    )
    private val listFiles = tool("list_files", "Lista os ficheiros de uma pasta do projeto, com o tamanho.", Arg("path", "string", "Pasta relativa; vazio para a raiz.", required = false))
    private val findFiles = tool(
        "find_files", "Encontra ficheiros pelo nome com um padrão glob, os alterados há menos tempo primeiro. Exemplos: **/*.kt, src/**/Main*.java, *.xml.",
        Arg("pattern", "string", "Padrão glob."),
    )
    private val searchFiles = tool(
        "search_files", "Procura uma expressão regular no conteúdo dos ficheiros do projeto e devolve ficheiro:linha. É a forma mais rápida de achar onde algo está definido ou é usado.",
        Arg("query", "string", "Expressão regular, por exemplo fun\\s+save."),
        Arg("path", "string", "Limita a uma pasta ou ficheiro.", required = false),
        Arg("glob", "string", "Limita aos ficheiros com este padrão, por exemplo *.kt.", required = false),
        Arg("context", "integer", "Linhas a mostrar antes e depois de cada resultado (0 a 5).", required = false),
        Arg("case_sensitive", "boolean", "Distinguir maiúsculas de minúsculas. Por omissão não distingue.", required = false),
    )
    private val readFile = tool(
        "read_file", "Lê um ficheiro de texto com as linhas numeradas. Lê sempre um ficheiro antes de o alterar. Podes ler vários na mesma resposta.", path,
        Arg("start_line", "integer", "Primeira linha, para ficheiros grandes.", required = false),
        Arg("line_count", "integer", "Quantas linhas ler.", required = false),
    )
    private val webSearch = tool("web_search", "Pesquisa na Web e devolve resultados com os endereços. Usa-a para informação recente ou documentação que não conheces.", Arg("query", "string", "O que pesquisar."))
    private val webFetch = tool("web_fetch", "Abre uma página pública da Web e devolve o texto.", Arg("url", "string", "Endereço https completo."))
    private val browser = tool(
        "browser",
        "Um navegador verdadeiro, com JavaScript, para sites que o web_fetch não consegue ler e para usar páginas: pesquisar na Internet, seguir ligações, preencher campos, transferir ficheiros para downloads/ no projeto, testar um servidor local. " +
            "Devolve o texto da página com cada elemento numerado, como [3] botão \"Pesquisar\"; usa esse número em click e type. Os números mudam a cada leitura. " +
            "O utilizador preenche ele próprio palavras-passe e pagamentos: usa show e pede-lhe. Os envios que mudam algo num site esperam a autorização dele.",
        Arg("action", "string", "O que fazer.", values = listOf("search", "open", "read", "click", "type", "scroll", "back", "download", "show", "close")),
        Arg("target", "string", "As palavras para search, o endereço para open, o número do elemento para click e type, o endereço ou o número da ligação para download, up ou down para scroll.", required = false),
        Arg("text", "string", "O que escrever no campo, ou a opção a escolher numa lista.", required = false),
        Arg("enter", "boolean", "Carregar em Enter depois de escrever.", required = false),
    )
    private val loadSkill = tool(
        "load_skill", "Abre uma skill: instruções testadas para um tipo de trabalho. Quando o pedido corresponder a uma da lista em Skills, abre-a antes de começares e segue-a.",
        Arg("name", "string", "O nome da skill, tal como está na lista."),
        Arg("file", "string", "Um ficheiro referido pela skill, por exemplo references/layouts.md.", required = false),
    )
    private val gitStatus = tool("git_status", "Mostra o branch, os ficheiros alterados e a distância ao remoto.")
    private val gitDiff = tool("git_diff", "Mostra as linhas alteradas desde o último commit.", Arg("staged", "boolean", "Só o que está preparado para commit.", required = false))

    /** O que um subagente pode usar: nada que altere o projeto ou fale com a pessoa. */
    val reading = listOf(listFiles, findFiles, searchFiles, readFile, webSearch, webFetch, gitStatus, gitDiff)

    private val changing = listOf(
        tool(
            "edit_file", "Troca um excerto exato de um ficheiro. É a forma preferida de alterar ficheiros existentes. old_text tem de existir tal e qual, com a mesma indentação e sem os números de linha, e aparecer uma só vez.", path,
            Arg("old_text", "string", "O texto atual, com linhas suficientes à volta para ser único."),
            Arg("new_text", "string", "O texto que fica no lugar."),
            Arg("replace_all", "boolean", "Trocar todas as ocorrências, por exemplo para mudar um nome.", required = false),
        ),
        tool("write_file", "Cria um ficheiro, ou substitui-o por inteiro se já o leste. As pastas em falta são criadas.", path, Arg("content", "string", "O conteúdo completo do ficheiro.")),
        tool("create_directory", "Cria uma pasta no projeto.", path),
        tool("move_path", "Move ou muda o nome de um ficheiro ou pasta.", path, Arg("destination_path", "string", "Caminho novo, relativo ao projeto.")),
        tool("copy_path", "Copia um ficheiro ou pasta.", path, Arg("destination_path", "string", "Caminho da cópia, relativo ao projeto.")),
        tool("delete_path", "Remove um ficheiro ou pasta do projeto. Fica uma cópia na área de recuperação.", path),
        tool("create_pdf", "Cria um PDF A4 dentro do projeto.", Arg("path", "string", "Caminho relativo terminado em .pdf."), Arg("title", "string", "Título."), Arg("content", "string", "Texto do documento.")),
    )
    private val runCommand = tool(
        "run_terminal_command",
        "Executa um comando na pasta do projeto e devolve a saída. Se o Ubuntu estiver instalado corre lá, com apt, pip, npm e git; senão corre na shell do Android. O utilizador aprova cada comando. " +
            "Não o uses para ler, procurar ou editar ficheiros: há ferramentas próprias. Não corras programas interativos nem servidores que nunca terminam.",
        Arg("command", "string", "O comando completo."),
        Arg("description", "string", "O que faz, em poucas palavras, para o utilizador perceber o que aprova."),
    )
    private val build = tool("build_project", "Compila o projeto com o motor da IDE e devolve os erros. Usa-a depois de alterar código, para provar que funciona. Não instala o APK.", Arg("variant", "string", "debug e release dão um APK; bundle dá o AAB assinado para a Google Play.", required = false, values = listOf("debug", "release", "bundle")))
    private val openFile = tool("open_file", "Abre um ficheiro no editor, para o utilizador o ver.", path)
    private val github = tool(
        "github_api", "Chama a API REST do GitHub com a conta ligada: repositórios, branches, issues, pull requests e Actions. Pedidos que alteram algo esperam aprovação.",
        Arg("method", "string", "Método.", values = listOf("GET", "POST", "PATCH", "PUT", "DELETE")),
        Arg("path", "string", "Caminho da API, por exemplo /repos/dono/projeto/pulls?per_page=20."),
        Arg("body", "object", "Corpo JSON.", required = false),
    )
    private val askUser = tool(
        "ask_user", "Faz uma pergunta ao utilizador com respostas prontas a tocar, e espera. Só para decisões que são mesmo dele e que mudam o resultado; o que dá para descobrir com as outras ferramentas, descobre.",
        Arg("question", "string", "A pergunta."),
        Arg("options", "array", "Duas a cinco respostas curtas; põe primeiro a que recomendas. O utilizador pode sempre escrever outra.", items = """{"type":"string"}"""),
        Arg("multiple", "boolean", "Pode escolher várias.", required = false),
    )
    private val subagent = tool(
        "run_subagent", "Lança um ajudante que investiga sozinho, só de leitura, e devolve um resumo. Bom para procurar em muitos ficheiros ou rever uma alteração com olhos novos. Chama-o várias vezes na mesma resposta para investigar em paralelo.",
        Arg("description", "string", "Três a seis palavras para mostrar ao utilizador."),
        Arg("prompt", "string", "A tarefa completa. O ajudante não vê esta conversa: dá-lhe todo o contexto e diz o que deve devolver."),
    )
    private val createProject = tool(
        "create_project", "Cria um projeto novo a partir de um modelo.",
        Arg("project_name", "string", "Nome do projeto."), Arg("package_name", "string", "Pacote, por exemplo com.exemplo.app.", required = false),
        Arg("template_id", "string", "Modelo.", required = false, values = listOf("kotlin", "java", "cpp-native", "java-cpp", "kotlin-cpp", "kotlin-java-cpp")),
    )

    /** As ferramentas para este turno: só aparece o que pode mesmo funcionar. */
    fun available(hasProject: Boolean, isProjectsRoot: Boolean, mode: AgentMode, github: Boolean): List<ToolSpec> = buildList {
        add(updateTasks)
        add(askUser)
        if (hasProject) addAll(reading) else { add(webSearch); add(webFetch) }
        add(browser)
        add(loadSkill)
        if (hasProject) { add(openFile); add(subagent) }
        if (github) add(this@AgentTools.github)
        if (hasProject && mode != AgentMode.PLAN) {
            addAll(changing)
            add(runCommand)
            if (isProjectsRoot) add(createProject) else add(build)
        }
    }

    private val aliases = mapOf(
        "todo_write" to "update_tasks", "read" to "read_file", "write" to "write_file", "edit" to "edit_file", "glob" to "find_files", "grep" to "search_files",
        "ls" to "list_files", "bash" to "run_terminal_command", "run_command" to "run_terminal_command", "rename_path" to "move_path",
        "delegate_analysis" to "run_subagent", "task" to "run_subagent", "verify_file" to "read_file", "skill" to "load_skill", "navigate" to "browser", "web_browser" to "browser",
    )

    /** O nome que a aplicação usa, mesmo que o modelo tenha escrito um parecido. */
    fun canonicalName(name: String): String = name.trim().let { aliases[it.lowercase()] ?: it }

    private val parallel = setOf("list_files", "find_files", "search_files", "read_file", "web_search", "web_fetch", "git_status", "git_diff", "run_subagent")

    /** Pode correr ao mesmo tempo que outras, porque não muda nada nem fala com a pessoa. */
    fun isParallel(name: String): Boolean = name in parallel

    // ------------------------------------------------------------------ modelos sem ferramentas nativas

    /** As mesmas ferramentas explicadas por texto, para modelos que não as sabem pedir de outra forma. */
    fun textProtocol(tools: List<ToolSpec>): String = buildString {
        append("Pedes ferramentas escrevendo no fim da resposta um bloco por ferramenta, com JSON válido numa só linha:\n")
        append("<qt_workspace_tool>{\"name\":\"read_file\",\"path\":\"src/Main.kt\"}</qt_workspace_tool>\n")
        append("Depois para e espera pelos resultados. Ferramentas (? = opcional):\n")
        tools.forEach { tool ->
            val schema = JSONObject(tool.parameters)
            val required = schema.getJSONArray("required").let { array -> (0 until array.length()).map(array::getString) }
            val args = schema.getJSONObject("properties").let { properties ->
                properties.keys().asSequence().joinToString(", ") { name ->
                    name + (if (name in required) "" else "?") + ": " + properties.getJSONObject(name).optString("description")
                }
            }
            append("- ").append(tool.name).append('(').append(args).append("): ").append(tool.description).append('\n')
        }
    }

    /** Os pedidos escritos no texto, na mesma forma que os nativos. */
    fun textCalls(response: String, firstId: Int): List<ToolCall> {
        val fromBlocks = AiUiPayloadParser.internalBlocks(response).filter { it.complete && it.name == "qtworkspacetool" }.mapNotNull { block ->
            val json = runCatching { JSONObject(block.content.trim()) }.getOrNull() ?: return@mapNotNull null
            val name = json.optString("name")
            if (name.isBlank()) null else name to (json.optJSONObject("arguments") ?: json.apply { remove("name") }).toString()
        }
        val plan = AgentTasks.parse(response)?.let { "update_tasks" to JSONObject().put("tasks", AgentTasks.encodeTasks(it)).toString() }
        return (listOfNotNull(plan) + fromBlocks).mapIndexed { index, (name, arguments) -> ToolCall("text_${firstId + index}", name, arguments) }
    }

    /** A conversa escrita só com texto, para os modelos que não aceitam mensagens de ferramentas. */
    fun flatten(conversation: List<ChatMessage>): List<ChatMessage> = merge(
        conversation.map { message ->
            when {
                message.role == ChatMessage.TOOL -> ChatMessage(ChatMessage.USER, "Resultado da ferramenta:\n" + message.content)
                message.toolCalls.isNotEmpty() -> ChatMessage(
                    message.role,
                    (listOf(message.content) + message.toolCalls.map { call ->
                        val json = runCatching { JSONObject(call.arguments) }.getOrDefault(JSONObject()).put("name", call.name)
                        "<qt_workspace_tool>$json</qt_workspace_tool>"
                    }).filter { it.isNotBlank() }.joinToString("\n"),
                )
                else -> message
            }
        },
    )

    /** Vários fornecedores recusam duas mensagens seguidas do mesmo lado. */
    fun merge(messages: List<ChatMessage>): List<ChatMessage> {
        val out = mutableListOf<ChatMessage>()
        for (message in messages) {
            val last = out.lastOrNull()
            val plain = message.toolCalls.isEmpty() && message.toolCallId == null && last?.toolCalls.isNullOrEmpty() && last?.toolCallId == null
            if (last != null && plain && last.role == message.role) out[out.lastIndex] = ChatMessage(last.role, last.content + "\n\n" + message.content)
            else out += message
        }
        return out
    }

    // ------------------------------------------------------------------ procura

    /** Ficheiros que casam com o glob, do alterado há menos tempo para o mais antigo. */
    fun find(root: File, files: List<File>, pattern: String): List<File> {
        val matches = globMatcher(pattern)
        return files.filter { matches(it.relativeTo(root).invariantSeparatorsPath) }.sortedByDescending { it.lastModified() }
    }

    fun globMatcher(pattern: String): (String) -> Boolean {
        val clean = pattern.trim().removePrefix("./").removePrefix("/")
        val system = FileSystems.getDefault()
        val nameOnly = '/' !in clean
        val matchers = buildList {
            add(system.getPathMatcher("glob:$clean"))
            // Em Java "**/x" não casa com x na raiz, e quem escreve espera que case.
            if (clean.startsWith("**/")) add(system.getPathMatcher("glob:" + clean.removePrefix("**/")))
            if ("/**/" in clean) add(system.getPathMatcher("glob:" + clean.replace("/**/", "/")))
        }
        return { relative ->
            val path = system.getPath(if (nameOnly) relative.substringAfterLast('/') else relative)
            matchers.any { it.matches(path) }
        }
    }

    class SearchResult(val text: String, val hits: Int)

    /** Procura linha a linha; uma expressão inválida é procurada como texto simples. */
    fun search(root: File, files: List<File>, query: String, context: Int, caseSensitive: Boolean, clean: (String) -> String, limit: Int = 120, budgetMillis: Long = 15_000): SearchResult {
        val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        val regex = runCatching { Regex(query, options) }.getOrElse { Regex(Regex.escape(query), options) }
        val around = context.coerceIn(0, 5)
        val deadline = System.nanoTime() + budgetMillis * 1_000_000
        val out = StringBuilder()
        var hits = 0
        var stopped = false
        search@ for (file in files) {
            val lines = runCatching { file.readLines() }.getOrNull() ?: continue
            val relative = file.relativeTo(root).invariantSeparatorsPath
            var shownUntil = -1
            for ((index, line) in lines.withIndex()) {
                if (System.nanoTime() > deadline) { stopped = true; break@search }
                if (!regex.containsMatchIn(line.take(2_000))) continue
                hits++
                for (shown in maxOf(index - around, shownUntil + 1)..minOf(index + around, lines.lastIndex)) {
                    out.append(relative).append(if (shown == index) ':' else '-').append(shown + 1).append(if (shown == index) ": " else "- ")
                        .append(clean(lines[shown]).trimEnd().take(300)).append('\n')
                    shownUntil = shown
                }
                if (hits >= limit || out.length > 30_000) { stopped = true; break@search }
            }
        }
        if (stopped) out.append("[há mais resultados; aperta a procura com path, glob ou uma expressão mais específica]")
        return SearchResult(out.toString().trimEnd(), hits)
    }

    /** Um ficheiro do projeto pelo caminho relativo, ou null se não existir ou sair do projeto. */
    fun projectFile(root: File, path: String): File? = runCatching {
        val base = root.canonicalFile
        File(base, path.substringBefore(':')).canonicalFile.takeIf { it.isFile && it.path.startsWith(base.path + File.separator) && !isSensitive(it.name) }
    }.getOrNull()

    /** A linha de "caminho:12", "caminho:12-20" ou "caminho:12:5". */
    fun lineIn(path: String): Int? = path.substringAfter(':', "").takeWhile(Char::isDigit).toIntOrNull()?.takeIf { it > 0 }

    // ------------------------------------------------------------------ edição

    class Edit(val content: String?, val error: String?)

    fun edit(current: String, oldText: String, newText: String, all: Boolean): Edit {
        if (oldText.isEmpty()) return Edit(null, "old_text vazio.")
        // O modelo escreve \n; um ficheiro do Windows tem \r\n e continua assim.
        val windows = "\r\n" in current && "\r\n" !in oldText
        val old = if (windows) oldText.replace("\n", "\r\n") else oldText
        val new = if (windows) newText.replace("\r\n", "\n").replace("\n", "\r\n") else newText
        if (old == new) return Edit(null, "old_text e new_text são iguais.")
        var found = 0
        var from = current.indexOf(old)
        while (from >= 0) { found++; from = current.indexOf(old, from + old.length) }
        return when {
            found == 0 -> Edit(null, "old_text não existe no ficheiro. Lê-o outra vez e copia o texto exato, sem os números de linha.")
            found > 1 && !all -> Edit(null, "old_text aparece $found vezes. Inclui mais linhas à volta para ser único, ou usa replace_all.")
            else -> Edit(current.replace(old, new), null)
        }
    }

    /** As linhas que mudam, com três de contexto. Linhas começadas por + entram e por - saem. */
    fun diff(before: String, after: String, maxLines: Int = 400): String {
        val old = before.replace("\r\n", "\n").let { if (it.isEmpty()) emptyList() else it.removeSuffix("\n").split("\n") }
        val new = after.replace("\r\n", "\n").let { if (it.isEmpty()) emptyList() else it.removeSuffix("\n").split("\n") }
        var start = 0
        while (start < old.size && start < new.size && old[start] == new[start]) start++
        var oldEnd = old.size
        var newEnd = new.size
        while (oldEnd > start && newEnd > start && old[oldEnd - 1] == new[newEnd - 1]) { oldEnd--; newEnd-- }
        val a = old.subList(start, oldEnd)
        val b = new.subList(start, newEnd)
        val lines = mutableListOf<String>()
        for (index in maxOf(0, start - 3) until start) lines += "  " + old[index]
        // A comparação fina custa a × b; em trocas enormes mostra-se tudo a sair e tudo a entrar.
        if (a.size.toLong() * b.size > 1_000_000) {
            a.forEach { lines += "- $it" }
            b.forEach { lines += "+ $it" }
        } else {
            val common = Array(a.size + 1) { IntArray(b.size + 1) }
            for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
                common[i][j] = if (a[i] == b[j]) common[i + 1][j + 1] + 1 else maxOf(common[i + 1][j], common[i][j + 1])
            }
            var i = 0
            var j = 0
            while (i < a.size || j < b.size) when {
                i < a.size && j < b.size && a[i] == b[j] -> { lines += "  " + a[i]; i++; j++ }
                i < a.size && (j == b.size || common[i + 1][j] >= common[i][j + 1]) -> lines += "- " + a[i++]
                else -> lines += "+ " + b[j++]
            }
        }
        for (index in oldEnd until minOf(old.size, oldEnd + 3)) lines += "  " + old[index]
        // Longe de qualquer mudança só interessa saber que há linhas iguais.
        val near = BooleanArray(lines.size)
        lines.forEachIndexed { index, line -> if (!line.startsWith("  ")) for (k in maxOf(0, index - 3)..minOf(lines.lastIndex, index + 3)) near[k] = true }
        val out = mutableListOf<String>()
        lines.forEachIndexed { index, line -> if (near[index]) out += line else if (out.lastOrNull() != "  ⋯") out += "  ⋯" }
        return if (out.size <= maxLines) out.joinToString("\n") else (out.take(maxLines) + "  ⋯ ${out.size - maxLines} linhas").joinToString("\n")
    }

    // ------------------------------------------------------------------ credenciais

    private val codeExtensions = setOf("kt", "kts", "java", "c", "cc", "cpp", "cxx", "h", "hpp", "xml", "js", "ts", "tsx", "jsx", "py", "rs", "go", "dart", "swift", "md", "html", "css", "sh", "cmake")

    /** Ficheiros que costumam guardar credenciais. Código chamado Tokenizer.kt ou PrivateScreen.kt não é um deles. */
    fun isSensitive(fileName: String): Boolean {
        val name = fileName.lowercase()
        val extension = name.substringAfterLast('.', "")
        if (name.startsWith(".env") || name == "local.properties" || extension in setOf("jks", "keystore", "pem", "p12", "pfx", "key")) return true
        return extension !in codeExtensions && listOf("secret", "credential", "token", "password", "keystore", "private").any { it in name }
    }

    private val secretName = """(?i)(password|passwd|token|authorization|secret|api[_-]?key|private[_-]?key)"""
    // chave = "valor literal", chave: valor longo sem espaços, ou os prefixos conhecidos.
    private val secretLiteral = Regex(secretName + """[\w"'\]]*\s*[:=]\s*(["'][^"'\s$]{8,}["']|(?=[^\s"'(){},;]*\d)[A-Za-z0-9+/_\-.=]{16,}\s*$)""")
    private val secretShape = Regex("""(sk-[A-Za-z0-9_-]{16,}|nvapi-[A-Za-z0-9_-]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|github_pat_\w{20,}|AIza[\w-]{30,}|AKIA[A-Z0-9]{16}|xox[abp]-[\w-]{10,}|-----BEGIN [A-Z ]*PRIVATE KEY-----)""")
    private val storePassword = Regex("""(?i)^\s*(storePassword|keyPassword|\w*password)\s*[:=]\s*\S+\s*$""")

    /** Tira valores que parecem credenciais, sem tocar no código que só fala delas. */
    fun redact(content: String): String = content.lineSequence().joinToString("\n") { line ->
        if (secretShape.containsMatchIn(line) || secretLiteral.containsMatchIn(line) || storePassword.containsMatchIn(line)) "[linha omitida: possível credencial]" else line
    }

    /** Guarda o princípio e o fim de uma saída longa: os erros costumam vir no fim. */
    class CommandOutput(private val head: Int = 12_000, private val tail: Int = 36_000) {
        private val first = StringBuilder()
        private val last = StringBuilder()
        private var skipped = 0L

        @Synchronized fun append(text: String) {
            val room = (head - first.length).coerceAtLeast(0)
            first.append(text.take(room))
            last.append(text.drop(room))
            if (last.length > tail * 2) { skipped += last.length - tail; last.delete(0, last.length - tail) }
        }

        @Synchronized fun text(): String {
            val extra = (last.length - tail).coerceAtLeast(0)
            val missing = skipped + extra
            return first.toString() + (if (missing > 0) "\n[… $missing caracteres omitidos …]\n" else "") + last.substring(extra)
        }

        @Synchronized fun tail(count: Int): String = (first.toString().takeLast(count) + last).takeLast(count)
    }
}
