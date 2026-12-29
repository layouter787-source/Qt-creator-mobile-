package com.amatchstudio.code.iui

/**
 * Versao em Markdown puro de uma resposta com Intelligent UI, para clientes que nao sabem renderizar
 * (historico exportado, notificacoes, modo seguro). Mantem o texto e os dados; partes interativas
 * viram texto estatico com os valores atuais do estado.
 */
object FallbackMarkdown {

    fun render(document: ResolvedDocument): String {
        val out = StringBuilder()
        document.nodes.forEach { render(it, out) }
        return out.toString().trim().replace(Regex("\n{3,}"), "\n\n")
    }

    private fun render(node: UiNode, out: StringBuilder) {
        when (node.type) {
            "title" -> out.append("\n## ").append(node.text).append("\n\n")
            "text" -> out.append(node.text).append("\n\n")
            "caption" -> out.append("_").append(node.text).append("_\n\n")
            "bullet" -> {
                val ordered = node.props["ordered"] == true
                val prefix = if (ordered) "${Evaluator.formatNumber((node.props["index"] as? Double) ?: 1.0)}. " else "- "
                out.append(prefix).append(node.text).append('\n')
            }
            "quote" -> out.append("> ").append(node.text).append("\n\n")
            "terminal" -> out.append("```console\n").append(node.text).append("\n```\n\n")
            "diff" -> out.append("```diff\n").append(node.text).append("\n```\n\n")
            "math" -> out.append("$$\n").append(node.text).append("\n$$\n\n")
            "file" -> out.append("`").append(node.props["path"] ?: "").append((node.props["line"] as? Double)?.let { ":" + it.toInt() } ?: "").append("`\n\n")
            "diagram" -> {
                val title = node.props["title"] as? String
                if (!title.isNullOrBlank()) out.append("**").append(title).append("**\n\n")
                val diagram = Diagram.mermaid(node.text) ?: Diagram.of(node.props["nodes"] as? List<*> ?: emptyList<Any?>(), node.props["edges"] as? List<*> ?: emptyList<Any?>(), false)
                diagram?.let { out.append(describe(it)).append("\n\n") }
            }
            "gallery" -> (node.props["images"] as? List<*>)?.forEach { out.append("- ").append(Evaluator.display((it as? Map<*, *>)?.get("src") ?: it)).append('\n') }
            "divider" -> out.append("\n---\n\n")
            "codeblock" -> out.append("```").append(node.props["language"] ?: "").append('\n').append(node.text).append("\n```\n\n")
            "callout" -> {
                val title = node.props["title"] as? String
                if (!title.isNullOrBlank()) out.append("> **").append(title).append("**\n")
                val inner = StringBuilder()
                node.children.forEach { render(it, inner) }
                inner.toString().trim().lines().forEach { out.append("> ").append(it).append('\n') }
                out.append('\n')
            }
            "metric" -> out.append("- **").append(node.props["label"] ?: "").append(":** ")
                .append(Evaluator.display(node.props["value"])).append('\n')
            "progress" -> {
                val value = (node.props["value"] as? Double) ?: 0.0
                val max = (node.props["max"] as? Double) ?: 100.0
                out.append("- ").append(node.props["label"] ?: "Progresso").append(": ")
                    .append(Evaluator.formatNumber(value)).append(" / ").append(Evaluator.formatNumber(max)).append('\n')
            }
            "step" -> out.append("- [").append(node.props["state"] ?: "pending").append("] ")
                .append(node.props["title"] ?: "").append(if (node.text.isNotBlank()) " - ${node.text}" else "").append('\n')
            "table" -> table(node, out)
            "chart" -> {
                val title = node.props["title"] as? String
                if (!title.isNullOrBlank()) out.append("**").append(title).append("**\n\n")
                (node.props["data"] as? List<*>)?.forEach { item ->
                    val map = item as? Map<*, *>
                    if (map != null) {
                        out.append("- ").append(Evaluator.display(map["label"])).append(": ")
                            .append(Evaluator.display(map["value"] ?: map["values"])).append('\n')
                    }
                }
                out.append('\n')
            }
            "slider", "input", "date", "checkbox", "switch", "select", "choice", "tabs" -> {
                val label = node.props["label"] as? String
                val value = node.props["value"] ?: node.props["checked"]
                if (!label.isNullOrBlank()) out.append("- ").append(label).append(": ").append(Evaluator.display(value)).append('\n')
            }
            "button" -> Unit
            "image" -> out.append("- ").append(node.props["caption"] ?: node.props["alt"] ?: "Imagem").append(": ").append(node.props["src"] ?: "").append('\n')
            "question" -> {
                out.append("\n**").append(node.props["text"] ?: "").append("**\n")
                (node.props["options"] as? List<*>)?.forEach { out.append("- ").append(Evaluator.display(it)).append('\n') }
                out.append('\n')
            }
            else -> node.children.forEach { render(it, out) }
        }
    }

    /** Um diagrama por palavras: tambem e o que ouve quem usa um leitor de ecra. */
    fun describe(diagram: Diagram): String {
        val names = diagram.nodes.associate { it.id to it.label.replace('\n', ' ').ifBlank { "•" } }
        return if (diagram.edges.isEmpty()) names.values.joinToString("\n") { "- $it" }
        else diagram.edges.joinToString("\n") { edge -> "- ${names[edge.from]} → ${names[edge.to]}" + if (edge.label.isBlank()) "" else ": ${edge.label}" }
    }

    private fun table(node: UiNode, out: StringBuilder) {
        val columns = (node.props["columns"] as? List<*>)?.map { Evaluator.display(it) } ?: return
        val rows = node.props["rows"] as? List<*> ?: return
        if (columns.isEmpty()) return
        out.append("| ").append(columns.joinToString(" | ")).append(" |\n")
        out.append("| ").append(columns.joinToString(" | ") { "---" }).append(" |\n")
        rows.forEach { row ->
            val cells = (row as? List<*>)?.map { Evaluator.display(it).replace("|", "/") } ?: return@forEach
            out.append("| ").append(cells.take(columns.size).joinToString(" | ")).append(" |\n")
        }
        out.append('\n')
    }
}
