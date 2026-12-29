package com.amatchstudio.code.ai

import android.content.Context
import java.io.File

data class AgentSkill(
    val name: String,
    val description: String,
    val instructions: String,
    val builtIn: Boolean,
    val file: File? = null,
)

class AgentSkillStore(private val context: Context) {
    private val root = File(context.filesDir, "agent-skills").apply { mkdirs() }

    /** As skills da app vêm em assets/skills, no mesmo formato SKILL.md que os agentes CLI leem. */
    private val builtIns: List<AgentSkill> = integrated(context)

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

    /** A lista entra sempre; o conteúdo só quando o modelo a abre, ou quando a pessoa a pede pelo nome. */
    fun contextForPrompt(prompt: String): String = buildString {
        val all = listSkills()
        append("# Skills\nQuando o pedido corresponder a uma destas, abre-a com load_skill antes de começares:\n")
        all.forEach { append("- ").append(it.name).append(": ").append(it.description.let { text -> if (text.length > 220) text.take(220).substringBeforeLast(' ') + "…" else text }).append('\n') }
        all.filter { Regex("(^|\\s)/(skill )?${Regex.escape(it.name)}(\\s|$)").containsMatchIn(prompt) }.forEach {
            append("\nO utilizador pediu a skill ").append(it.name).append(":\n").append(it.instructions).append('\n')
        }
    }

    /** O que o modelo recebe ao abrir uma skill, ou um dos ficheiros que ela refere. */
    fun open(name: String, path: String, linux: Boolean): String {
        val skill = listSkills().firstOrNull { it.name == name.trim().lowercase() } ?: return "Erro: não há essa skill. Existem: " + listSkills().joinToString { it.name }
        val files = if (skill.builtIn) assetFiles("skills/${skill.name}") else skill.file?.parentFile?.let { root -> root.walk().filter { it.isFile }.map { it.relativeTo(root).path }.toList() }.orEmpty()
        if (path.isNotBlank()) {
            val wanted = path.trim().removePrefix("./")
            if (wanted !in files) return "Erro: a skill ${skill.name} não tem $wanted. Tem: ${files.joinToString()}"
            val text = if (skill.builtIn) context.assets.open("skills/${skill.name}/$wanted").use { it.readBytes() } else File(skill.file!!.parentFile, wanted).readBytes()
            return text.decodeToString().take(60_000)
        }
        val extra = files.filter { it != "SKILL.md" && it != "LICENSE.txt" && !it.endsWith(".xsd") }
        return "# Skill ${skill.name}\n${skill.instructions}" + if (extra.isEmpty()) "" else
            "\n\nFicheiros desta skill, que abres com load_skill(name, file): ${extra.joinToString()}" + if (linux) "\nNo terminal, a pasta da skill é /root/.agents/skills/${skill.name}. O que ela der como instalado pode faltar neste Ubuntu: instala com apt, pip ou npm." else "\nOs scripts desta skill precisam do Ubuntu do terminal, que ainda não está instalado."
    }

    private fun assetFiles(folder: String): List<String> {
        val out = ArrayList<String>()
        fun visit(path: String, relative: String) {
            val children = context.assets.list(path).orEmpty()
            if (children.isEmpty()) out += relative else children.forEach { visit("$path/$it", if (relative.isEmpty()) it else "$relative/$it") }
        }
        visit(folder, "")
        return out
    }

    /**
     * Deixa as skills também onde os agentes do terminal as procuram: uma cópia em .agents/skills e ligações para as pastas próprias
     * de cada agente. Uma skill com o mesmo nome posta lá pela pessoa fica como está.
     */
    fun installFor(home: File) {
        val shared = File(home, ".agents/skills").apply { mkdirs() }
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        val names = builtIns.map { it.name } + userSkills().map { it.name }
        listSkills().forEach { skill ->
            runCatching {
                val folder = File(shared, skill.name)
                val mark = File(folder, MARK)
                if (folder.exists() && !mark.isFile) return@runCatching
                val wanted = if (skill.builtIn) version else skill.file!!.lastModified().toString()
                if (mark.isFile && mark.readText() == wanted) return@runCatching
                folder.deleteRecursively()
                if (skill.builtIn) assetFiles("skills/${skill.name}").forEach { path ->
                    val file = File(folder, path).apply { parentFile?.mkdirs() }
                    context.assets.open("skills/${skill.name}/$path").use { input -> file.outputStream().use(input::copyTo) }
                    if ("/scripts/" in "/$path") file.setExecutable(true, false)
                } else skill.file!!.parentFile!!.copyRecursively(folder, overwrite = true)
                mark.writeText(wanted)
            }
        }
        // As que saíram da app ou que a pessoa apagou saem também daqui.
        shared.listFiles().orEmpty().filter { File(it, MARK).isFile && it.name !in names }.forEach { it.deleteRecursively() }
        AGENT_FOLDERS.forEach { place ->
            runCatching {
                val folder = File(home, "$place/skills").apply { mkdirs() }
                val up = "../".repeat(place.count { it == '/' } + 2)
                folder.listFiles().orEmpty().filter { java.nio.file.Files.isSymbolicLink(it.toPath()) && !it.exists() }.forEach { it.delete() }
                names.forEach { name ->
                    val link = File(folder, name).toPath()
                    if (!java.nio.file.Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) java.nio.file.Files.createSymbolicLink(link, java.nio.file.Paths.get("$up.agents/skills/$name"))
                }
            }
        }
    }

    private fun parseSkill(file: File): AgentSkill? = parse(file.readText(Charsets.UTF_8), file.parentFile?.name, file)

    companion object {
        private const val MARK = ".amatch"
        /** Agentes que não leem a pasta comum .agents/skills. */
        private val AGENT_FOLDERS = listOf(".claude", ".codex", ".config/opencode", ".gemini", ".qwen", ".copilot", ".factory", ".cursor")

        fun integrated(context: Context): List<AgentSkill> = context.assets.list("skills").orEmpty().sorted().mapNotNull { name ->
            runCatching { parse(context.assets.open("skills/$name/SKILL.md").use { it.readBytes().decodeToString() }, name, null) }.getOrNull()
        }

        /** Sem [file], é uma skill que vem com a app. */
        internal fun parse(text: String, folder: String?, file: File?): AgentSkill? = runCatching {
        val match = FRONT_MATTER.find(text) ?: return null
        val header = match.groupValues[1]
        val body = text.substring(match.range.last + 1).trim()
        val name = NAME_VALUE.find(header)?.groupValues?.get(1)?.trim() ?: folder ?: return null
        // A descrição pode continuar nas linhas seguintes, recuadas, como o YAML permite.
        val description = DESCRIPTION_VALUE.find(header)?.groupValues?.get(1).orEmpty().trim().removePrefix(">-").removePrefix(">").removePrefix("|-").removePrefix("|")
            .replace(Regex("\\s+"), " ").trim().removeSurrounding("\"").removeSurrounding("'")
        if (!NAME.matches(name) || description.isBlank() || body.isBlank()) return null
        AgentSkill(name, description, body, file == null, file)
    }.getOrNull()

        private val NAME = Regex("[a-z0-9][a-z0-9-]{1,63}")
        private val FRONT_MATTER = Regex("(?s)^---\\s*\\n(.*?)\\n---\\s*\\n")
        private val NAME_VALUE = Regex("(?m)^name:\\s*[\"']?([^\"'\\n]+?)[\"']?\\s*$")
        private val DESCRIPTION_VALUE = Regex("(?m)^description:[ \\t]*(.*(?:\\n[ \\t]+.*)*)")
    }
}
