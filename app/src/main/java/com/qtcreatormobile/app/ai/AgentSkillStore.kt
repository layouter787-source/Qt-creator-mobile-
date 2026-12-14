package com.qtcreatormobile.app.ai

import android.content.Context
import java.io.File

data class AgentSkill(
    val name: String,
    val description: String,
    val instructions: String,
    val builtIn: Boolean,
    val file: File? = null,
)

class AgentSkillStore(context: Context) {
    private val root = File(context.filesDir, "agent-skills").apply { mkdirs() }

    private val builtIns = listOf(
        AgentSkill(
            "web-research",
            "Pesquisa assuntos atuais na Web, compara fontes e apresenta referências.",
            "Quando a tarefa exigir informação atual, usa a ferramenta web_search. Faz pesquisas específicas, verifica datas e distingue factos confirmados de inferências. Inclui os URLs das fontes devolvidas pela ferramenta. Não inventes fontes nem afirmes que pesquisaste quando a ferramenta não foi executada.",
            true,
        ),
        AgentSkill(
            "android-development",
            "Analisa, implementa e depura projetos Android em Kotlin, Java e C/C++.",
            "Inspeciona primeiro a estrutura do projeto e os ficheiros relevantes. Antes de editar, apresenta um plano curto. Usa caminhos relativos. Para alterar ficheiros, prepara write_file e espera aprovação humana. Nunca declares um build bem-sucedido sem receber o resultado real do build.",
            true,
        ),
        AgentSkill(
            "code-review",
            "Revê código, identifica bugs, riscos e problemas de arquitetura.",
            "Analisa primeiro o contexto e as chamadas relacionadas. Prioriza bugs reproduzíveis, segurança, concorrência, ciclo de vida e regressões. Para cada problema indica ficheiro e linha quando disponíveis, impacto e correção sugerida. Não inventes referências de linha.",
            true,
        ),
        AgentSkill(
            "document-analysis",
            "Analisa documentos de texto, Markdown, CSV, JSON e XML com conclusões rastreáveis.",
            "Lê o documento antes de resumir. Preserva títulos, termos e organização do original. Separa conteúdo explícito, inferências e lacunas. Para documentos binários ou PDF sem extração textual disponível, informa que não consegues ler o conteúdo; não finjas ter analisado páginas.",
            true,
        ),
        AgentSkill(
            "pdf-creator",
            "Cria documentos PDF a partir de conteúdo estruturado e revisto.",
            "Organiza o conteúdo em título, secções e parágrafos. Confirma que o texto está completo e usa a ferramenta create_pdf com um caminho relativo terminado em .pdf, título e conteúdo. A aplicação pede aprovação antes de criar ou substituir o PDF. Não afirmes que o ficheiro foi criado antes da aprovação e do resultado da escrita.",
            true,
        ),
        AgentSkill(
            "skill-creator",
            "Cria competências reutilizáveis em formato SKILL.md.",
            "Ao criar uma skill, define um nome curto em kebab-case, uma descrição orientada ao momento de ativação e instruções claras, verificáveis e reutilizáveis. Evita instruções genéricas. A skill deve declarar as ferramentas de que depende e os seus limites. Orienta o utilizador para Skill Creator quando precisar de guardar uma nova skill.",
            true,
        ),
    )

    fun listSkills(): List<AgentSkill> = builtIns + userSkills()

    fun userSkills(): List<AgentSkill> = root.listFiles()
        .orEmpty()
        .filter { it.isDirectory }
        .mapNotNull { directory ->
            val file = File(directory, "SKILL.md")
            if (!file.isFile || file.length() > 256_000) return@mapNotNull null
            parseSkill(file)
        }
        .sortedBy { it.name }

    fun createSkill(name: String, description: String, instructions: String): AgentSkill {
        val normalized = name.trim().lowercase()
        require(NAME.matches(normalized)) { "Usa um nome com 2–64 caracteres: letras minúsculas, números e hífen." }
        require(description.trim().length in 12..240) { "A descrição deve ter entre 12 e 240 caracteres." }
        require(instructions.trim().length >= 40) { "As instruções precisam de pelo menos 40 caracteres." }
        require(builtIns.none { it.name == normalized }) { "Esse nome está reservado para uma skill integrada." }
        val directory = File(root, normalized)
        require(!directory.exists()) { "Já existe uma skill com esse nome." }
        check(directory.mkdirs()) { "Não foi possível criar a pasta da skill." }
        val file = File(directory, "SKILL.md")
        val safeDescription = description.trim().replace("\n", " ")
        file.writeText(
            "---\nname: $normalized\ndescription: ${safeDescription}\n---\n\n${instructions.trim()}\n",
            Charsets.UTF_8,
        )
        return AgentSkill(normalized, safeDescription, instructions.trim(), false, file)
    }

    fun deleteSkill(name: String): Boolean {
        val directory = File(root, name)
        if (!directory.isDirectory || builtIns.any { it.name == name }) return false
        return directory.deleteRecursively()
    }

    fun contextForPrompt(prompt: String): String {
        val query = prompt.lowercase()
        val all = listSkills()
        val selected = all.filter { skill ->
            val nameWords = skill.name.replace('-', ' ')
            val words = (nameWords + " " + skill.description).lowercase()
                .split(Regex("[^a-z0-9áéíóúâêôãõç]+"))
                .filter { it.length >= 4 }
            words.any(query::contains) || query.contains("/skill ${skill.name}")
        }.take(3)
        if (selected.isEmpty()) return ""
        return buildString {
            append("SKILLS ATIVADAS PARA ESTA TAREFA (carregadas sob demanda):\n")
            selected.forEach { skill ->
                append("\n### ${skill.name}\n")
                append("Descrição: ${skill.description}\n")
                append(skill.instructions).append('\n')
            }
            append("\nSegue as instruções das skills ativadas, mas respeita sempre as ferramentas realmente disponíveis e as aprovações da aplicação.")
        }
    }

    private fun parseSkill(file: File): AgentSkill? = runCatching {
        val text = file.readText(Charsets.UTF_8)
        val match = FRONT_MATTER.find(text) ?: return null
        val header = match.groupValues[1]
        val body = text.substring(match.range.last + 1).trim()
        val name = NAME_VALUE.find(header)?.groupValues?.get(1)?.trim() ?: file.parentFile?.name ?: return null
        val description = DESCRIPTION_VALUE.find(header)?.groupValues?.get(1)?.trim().orEmpty()
        if (!NAME.matches(name) || description.isBlank() || body.isBlank()) return null
        AgentSkill(name, description, body, false, file)
    }.getOrNull()

    companion object {
        private val NAME = Regex("[a-z0-9][a-z0-9-]{1,63}")
        private val FRONT_MATTER = Regex("(?s)^---\\s*\\n(.*?)\\n---\\s*\\n")
        private val NAME_VALUE = Regex("(?m)^name:\\s*(.+)$")
        private val DESCRIPTION_VALUE = Regex("(?m)^description:\\s*(.+)$")
    }
}
