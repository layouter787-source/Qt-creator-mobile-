package com.amatchstudio.code.ide

import java.io.File
import java.util.concurrent.TimeUnit

data class GitCommandResult(val exitCode: Int, val output: String) {
    val successful: Boolean get() = exitCode == 0
}

data class GitWorkspaceSnapshot(
    val branch: String,
    val status: String,
    val branches: List<String>,
    val recentCommits: String,
    val diff: String,
    val remotes: List<String>,
)

/** Um ficheiro alterado. [staged] e [unstaged] são as letras do `git status` (espaço: sem alteração). */
data class GitChange(val path: String, val staged: Char, val unstaged: Char) {
    val isStaged: Boolean get() = staged != ' ' && staged != '?'
    /** Há alterações que ainda não estão no próximo commit. */
    val hasUnstaged: Boolean get() = unstaged != ' '
    val letter: Char get() = if (staged == '?') 'N' else if (isStaged) staged else unstaged
}

data class GitCommit(val hash: String, val subject: String, val author: String, val whenText: String)

data class GitOverview(
    val branch: String,
    val upstream: String?,
    val ahead: Int,
    val behind: Int,
    val changes: List<GitChange>,
    val branches: List<String>,
    val commits: List<GitCommit>,
    val remoteUrl: String?,
)

/** Safe, bounded Git wrapper. No shell interpolation, force/reset/clean commands or interactive prompts. */
class WorkspaceGitManager(
    private val privateFilesDir: File,
    /** Variáveis de autenticação, lidas em cada operação. */
    private val credentials: () -> Map<String, String> = { emptyMap() },
) {
    companion object {
        /** Pasta do pacote Git que a app instala. */
        const val INSTALL_DIRECTORY = "toolchain/git"

        /** O que a app e o Gradle geram, e ficheiros com chaves ou senhas. */
        private val IGNORED = listOf(".amatch/", "build/", ".qbuild/", ".gradle/", ".kotlin/", "local.properties", "*.jks", "*.keystore", ".env")

        private val SOURCE_EXTENSIONS = setOf("kt", "java", "c", "cc", "cpp", "cxx", "h", "hh", "hpp", "py", "js", "jsx", "ts", "tsx", "go", "rs", "swift", "dart", "cs", "rb", "php", "html", "css", "md")

        internal fun parseStatus(output: String): Pair<String, List<GitChange>> {
            val fields = output.split('\u0000')
            val header = fields.firstOrNull { it.startsWith("## ") }?.removePrefix("## ").orEmpty()
            val changes = mutableListOf<GitChange>()
            var index = 0
            while (index < fields.size) {
                val field = fields[index++]
                if (field.length < 4 || field.startsWith("## ") || field[2] != ' ') continue
                changes += GitChange(field.substring(3), field[0], field[1])
                // Numa mudança de nome, o campo seguinte é o nome antigo.
                if (field[0] == 'R' || field[0] == 'C') index++
            }
            return header to changes.sortedBy { it.path.lowercase() }
        }
    }

    private val executableCandidates = listOf(
        File(privateFilesDir, "$INSTALL_DIRECTORY/usr/bin/git"),
        File(privateFilesDir, "usr/bin/git"),
        File(privateFilesDir, "toolchain/cpp/usr/bin/git"),
        File("/system/bin/git"),
    )

    private fun gitExecutable(): File? =
        executableCandidates.firstOrNull { it.isFile && it.canExecute() }

    fun isAvailable(): Boolean = gitExecutable() != null

    fun inspect(workspace: File): Result<GitWorkspaceSnapshot> = runCatching {
        val root = requireWorkspace(workspace)
        val top = run(root, listOf("rev-parse", "--show-toplevel"))
        check(top.successful) { top.output.ifBlank { "Esta pasta ainda não é um repositório Git." } }
        val status = run(root, listOf("status", "--short", "--branch"))
        check(status.successful) { status.output }
        val branch = run(root, listOf("branch", "--show-current"))
        val branches = run(root, listOf("branch", "--list", "--no-color"))
        val log = run(root, listOf("log", "-8", "--oneline", "--decorate", "--no-color"))
        val diff = run(root, listOf("diff", "--no-ext-diff", "--no-color", "--stat"))
        val remotes = run(root, listOf("remote", "-v"))
        GitWorkspaceSnapshot(
            branch = branch.output.trim().ifBlank { "(HEAD destacado)" },
            status = status.output.ifBlank { "Árvore de trabalho limpa." },
            branches = branches.output.lineSequence().map { it.trim().removePrefix("*").trim() }.filter { it.isNotBlank() }.toList(),
            recentCommits = log.output.ifBlank { "Ainda não existem commits." },
            diff = diff.output.ifBlank { "Sem alterações não staged." },
            remotes = remotes.output.lineSequence()
                .filter { it.isNotBlank() }
                .map(::redactRemoteCredentials)
                .distinct()
                .toList(),
        )
    }

    /** O estado do repositório, ou null se a pasta não é um. */
    fun overview(workspace: File): GitOverview? {
        val root = requireWorkspace(workspace)
        // Só conta o repositório do próprio projeto, não um que esteja numa pasta acima.
        if (!File(root, ".git").exists()) return null
        val status = run(root, listOf("status", "--porcelain=v1", "-z", "--branch", "--untracked-files=all"), maxChars = 400_000)
        check(status.successful) { status.output }
        val (header, changes) = parseStatus(status.output)
        val branch = run(root, listOf("symbolic-ref", "--short", "HEAD")).takeIf { it.successful }?.output?.trim() ?: "(sem branch)"
        val branches = run(root, listOf("for-each-ref", "--format=%(refname:short)", "refs/heads"))
        val log = run(root, listOf("log", "-20", "--no-color", "--format=%h%x1f%s%x1f%an%x1f%ar"))
        val remote = run(root, listOf("config", "--get", "remote.origin.url"))
        return GitOverview(
            branch = branch,
            upstream = header.substringAfter("...", "").substringBefore(" [").ifBlank { null },
            ahead = Regex("ahead (\\d+)").find(header)?.groupValues?.get(1)?.toInt() ?: 0,
            behind = Regex("behind (\\d+)").find(header)?.groupValues?.get(1)?.toInt() ?: 0,
            changes = changes,
            branches = branches.output.lines().filter(String::isNotBlank),
            // Antes do primeiro commit o `log` falha; não é um erro.
            commits = if (!log.successful) emptyList() else log.output.lines().mapNotNull { line ->
                line.split('\u001f').takeIf { it.size == 4 }?.let { GitCommit(it[0], it[1], it[2], it[3]) }
            },
            remoteUrl = remote.output.trim().takeIf { remote.successful && it.isNotBlank() },
        )
    }

    fun initialize(workspace: File): GitCommandResult {
        val root = requireWorkspace(workspace)
        val ignore = File(root, ".gitignore")
        val present = if (ignore.isFile) ignore.readText() else ""
        val missing = IGNORED - present.lines().map { it.trim().trimStart('/') }.toSet()
        if (missing.isNotEmpty()) ignore.writeText(present.trimEnd().let { if (it.isEmpty()) "" else it + "\n" } + missing.joinToString("\n", postfix = "\n"))
        return run(root, listOf("init", "-b", "main"))
    }

    /** Guarda no próximo commit tudo o que mudou e cria-o; com ficheiros já escolhidos, usa só esses. */
    fun commitChanges(workspace: File, message: String): GitCommandResult {
        val current = checkNotNull(overview(workspace)) { "Esta pasta ainda não é um repositório Git." }
        require(current.changes.isNotEmpty()) { "Não há alterações para guardar." }
        if (current.changes.none { it.isStaged }) stageAll(workspace).let { if (!it.successful) return it }
        return commit(workspace, message)
    }

    fun hasIdentity(workspace: File): Boolean = run(requireWorkspace(workspace), listOf("config", "user.email")).let { it.successful && it.output.isNotBlank() }

    fun setIdentity(workspace: File, name: String, email: String): GitCommandResult {
        val root = requireWorkspace(workspace)
        require(name.isNotBlank() && email.contains('@')) { "Indica um nome e um e-mail." }
        val first = run(root, listOf("config", "--global", "user.name", name.trim()))
        return if (first.successful) run(root, listOf("config", "--global", "user.email", email.trim())) else first
    }

    fun setOrigin(workspace: File, url: String): GitCommandResult {
        require(isHttpsRemote(url)) { "Endereço do repositório inválido." }
        val root = requireWorkspace(workspace)
        val exists = run(root, listOf("remote")).output.lines().any { it.trim() == "origin" }
        return run(root, listOf("remote", if (exists) "set-url" else "add", "origin", url))
    }

    /** Clona para [destination], que ainda não pode existir. */
    fun clone(url: String, destination: File): GitCommandResult {
        require(isHttpsRemote(url)) { "Usa um endereço https:// de um repositório." }
        require(!destination.exists()) { "Já existe um projeto chamado ${destination.name}." }
        val parent = requireWorkspace(requireNotNull(destination.parentFile))
        return run(parent, listOf("clone", "--", url, destination.name), timeoutSeconds = 1_800)
            .also { if (!it.successful) destination.deleteRecursively() }
    }

    /** Sem credenciais no endereço: ficariam gravadas em claro na configuração do repositório. */
    private fun isHttpsRemote(url: String) = Regex("https://[\\w.-]+(:\\d+)?/[^\\s@?#]+").matches(url)

    /** Diferenças de um ficheiro; um ficheiro novo aparece por inteiro. */
    fun fileDiff(workspace: File, change: GitChange): String {
        val root = requireWorkspace(workspace)
        val arguments = when {
            change.staged == '?' -> listOf("diff", "--no-ext-diff", "--no-color", "--no-index", "--", "/dev/null", change.path)
            change.hasUnstaged -> listOf("diff", "--no-ext-diff", "--no-color", "--", change.path)
            else -> listOf("diff", "--cached", "--no-ext-diff", "--no-color", "--", change.path)
        }
        return run(root, arguments, maxChars = 200_000).output.ifBlank { "Sem diferenças de texto." }
    }

    fun stage(workspace: File, relativePath: String): GitCommandResult =
        runSafePathCommand(workspace, "add", relativePath)

    fun unstage(workspace: File, relativePath: String): GitCommandResult =
        runSafePathCommand(workspace, "reset", relativePath)

    fun stageAll(workspace: File): GitCommandResult {
        val root = requireWorkspace(workspace)
        val untracked = run(root, listOf("ls-files", "--others", "--exclude-standard"))
        check(untracked.successful) { untracked.output }
        val modified = run(root, listOf("diff", "--name-only"))
        check(modified.successful) { modified.output }
        val staged = run(root, listOf("diff", "--cached", "--name-only"))
        check(staged.successful) { staged.output }
        val sensitive = (untracked.output + "\n" + modified.output + "\n" + staged.output)
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .firstOrNull(::isSensitiveGitPath)
        require(sensitive == null) {
            "Há um ficheiro potencialmente sensível ($sensitive), que não deve ir para o repositório. Junta-o ao .gitignore ou escolhe os outros ficheiros um a um."
        }
        return run(root, listOf("add", "-A", "--", "."))
    }

    fun unstageAll(workspace: File): GitCommandResult =
        run(requireWorkspace(workspace), listOf("reset", "--", "."))

    fun commit(workspace: File, message: String): GitCommandResult {
        val root = requireWorkspace(workspace)
        val clean = message.trim()
        require(clean.isNotBlank()) { "A mensagem do commit não pode estar vazia." }
        require(clean.length <= 5_000) { "A mensagem do commit excede 5000 caracteres." }
        val staged = run(root, listOf("diff", "--cached", "--name-only"))
        check(staged.successful) { staged.output }
        val sensitive = staged.output.lineSequence().map { it.trim() }.firstOrNull(::isSensitiveGitPath)
        require(sensitive == null) {
            "O commit inclui um ficheiro potencialmente sensível ($sensitive). Tira-o da seleção."
        }
        return run(root, listOf("commit", "-m", clean))
    }

    fun createBranch(workspace: File, name: String): GitCommandResult {
        val clean = name.trim()
        require(validBranchName(workspace, clean)) { "Nome de branch inválido ou já existente." }
        return run(requireWorkspace(workspace), listOf("switch", "-c", clean))
    }

    fun switchBranch(workspace: File, name: String): GitCommandResult {
        val root = requireWorkspace(workspace)
        val clean = name.trim()
        require(clean.isNotBlank() && clean.length <= 120 && !clean.startsWith("-")) { "Nome de branch inválido." }
        val format = run(root, listOf("check-ref-format", "--branch", clean))
        require(format.successful) { "Nome de branch inválido." }
        val status = run(root, listOf("status", "--porcelain"))
        check(status.successful) { status.output }
        require(status.output.isBlank()) {
            "Existem alterações locais. Faz commit ou guarda-as antes de mudar de branch; não vou descartar alterações."
        }
        val exists = run(root, listOf("show-ref", "--verify", "--quiet", "refs/heads/$clean"))
        require(exists.successful) { "A branch local '$clean' não existe." }
        return run(root, listOf("switch", clean))
    }

    fun push(workspace: File): GitCommandResult {
        val root = requireWorkspace(workspace)
        val branch = run(root, listOf("branch", "--show-current"))
        require(branch.successful && branch.output.trim().isNotBlank()) { "Não é possível enviar a partir de HEAD destacado." }
        val remotes = run(root, listOf("remote"))
        require(remotes.successful && remotes.output.lineSequence().any { it.trim() == "origin" }) {
            "O repositório não tem um remoto chamado origin."
        }
        return run(root, listOf("push", "-u", "origin", branch.output.trim()), timeoutSeconds = 600)
    }

    fun pullFastForward(workspace: File): GitCommandResult {
        val root = requireWorkspace(workspace)
        val status = run(root, listOf("status", "--porcelain"))
        check(status.successful) { status.output }
        require(status.output.isBlank()) {
            "Existem alterações locais. Faz commit ou guarda-as antes de atualizar."
        }
        val branch = run(root, listOf("branch", "--show-current"))
        require(branch.successful && branch.output.trim().isNotBlank()) { "Não é possível atualizar a partir de HEAD destacado." }
        return run(root, listOf("pull", "--ff-only"), timeoutSeconds = 600)
    }

    fun diff(workspace: File, staged: Boolean = false): GitCommandResult =
        run(requireWorkspace(workspace), if (staged) {
            listOf("diff", "--cached", "--no-ext-diff", "--no-color")
        } else {
            listOf("diff", "--no-ext-diff", "--no-color")
        })

    private fun redactRemoteCredentials(line: String): String {
        val url = Regex("(https?://)([^/@\\s]+@)", RegexOption.IGNORE_CASE)
            .replace(line) { match -> match.groupValues[1] + "[credentials]@" }
        return Regex("([?&](?:token|access_token|password|auth)=)[^&\\s]+", RegexOption.IGNORE_CASE)
            .replace(url) { match -> match.groupValues[1] + "[redacted]" }
    }

    private fun isSensitiveGitPath(value: String): Boolean {
        val path = value.replace('\\', '/').lowercase()
        val name = path.substringAfterLast('/')
        return path.split('/').any { segment ->
            segment == "local.properties" || segment == "secrets" || segment == "credentials" ||
                segment == ".env" || segment.startsWith(".env.") || segment.startsWith(".env_")
        } ||
            listOf(".jks", ".keystore", ".pem", ".p12", ".pfx", ".key").any { suffix -> name.endsWith(suffix) } ||
            // Código que fala de tokens ou senhas (TokenParser.kt) não é um segredo.
            name.substringAfterLast('.', "") !in SOURCE_EXTENSIONS && listOf("secret", "credential", "password", "token", "private", "api-key", "api_key").any { marker -> name.contains(marker) }
    }

    private fun runSafePathCommand(workspace: File, command: String, relativePath: String): GitCommandResult {
        val root = requireWorkspace(workspace)
        val path = relativePath.trim().replace('\\', '/')
        require(path.isNotBlank() && !path.startsWith("/") && !path.split('/').any { it == ".." || it == ".git" }) {
            "Indica um caminho relativo seguro dentro do projeto."
        }
        val target = File(root, path).canonicalFile
        require(target.path == root.path || target.path.startsWith(root.path + File.separator)) {
            "O caminho sai da pasta do projeto."
        }
        // Um ficheiro apagado já não existe no disco, mas a remoção também se guarda.
        val tracked = target.exists() || run(root, listOf("ls-files", "--error-unmatch", "--", path)).successful || command != "add"
        require(tracked) { "O caminho não existe: $path" }
        if (command == "add") {
            require(!isSensitiveGitPath(path)) { "Este ficheiro pode ter senhas ou chaves e não entra em commits." }
        }
        return run(root, listOf(command, "--", path))
    }

    private fun validBranchName(workspace: File, name: String): Boolean {
        if (name.isBlank() || name.length > 120 || name.startsWith("-") || name.contains("..") ||
            name.contains(" ") || name.endsWith("/") || name.contains("//")
        ) return false
        val root = requireWorkspace(workspace)
        val check = run(root, listOf("check-ref-format", "--branch", name))
        if (!check.successful) return false
        val exists = run(root, listOf("show-ref", "--verify", "--quiet", "refs/heads/$name"))
        return !exists.successful
    }

    private fun requireWorkspace(workspace: File): File {
        val root = workspace.canonicalFile
        require(root.isDirectory) { "O projeto não está disponível." }
        val git = gitExecutable() ?: error("Git CLI não está instalado nas toolchains privadas.")
        check(git.canExecute()) { "O executável Git não pode ser iniciado." }
        return root
    }

    private fun readBoundedOutput(file: File, maxChars: Int = 64_000): String {
        return file.inputStream().bufferedReader().use { reader ->
            val output = StringBuilder()
            val buffer = CharArray(4_096)
            while (output.length < maxChars) {
                val count = reader.read(buffer, 0, minOf(buffer.size, maxChars - output.length))
                if (count < 0) break
                output.append(buffer, 0, count)
            }
            output.toString()
        }
    }

    private fun run(
        workspace: File,
        arguments: List<String>,
        timeoutSeconds: Long = 12,
        maxChars: Int = 64_000,
    ): GitCommandResult {
        val git = gitExecutable() ?: return GitCommandResult(127, "Git CLI não está instalado.")
        privateFilesDir.mkdirs()
        val output = File(privateFilesDir, "git-output-${System.nanoTime()}.txt")
        return try {
            val process = ProcessBuilder(listOf(git.absolutePath) + arguments)
                .directory(workspace)
                .redirectErrorStream(true)
                .redirectOutput(output)
                .apply {
                    val env = environment()
                    val usrRoot = git.parentFile?.parentFile
                    val inheritedPath = env["PATH"].orEmpty()
                    val inheritedLibraries = env["LD_LIBRARY_PATH"].orEmpty()
                    if (usrRoot != null) {
                        val bin = File(usrRoot, "bin")
                        val lib = File(usrRoot, "lib")
                        env["PREFIX"] = usrRoot.absolutePath
                        env["PATH"] = (listOf(bin.absolutePath) + inheritedPath.split(File.pathSeparator))
                            .filter { it.isNotBlank() }.distinct().joinToString(File.pathSeparator)
                        env["LD_LIBRARY_PATH"] = (listOf(lib.absolutePath) + inheritedLibraries.split(File.pathSeparator))
                            .filter { it.isNotBlank() }.distinct().joinToString(File.pathSeparator)
                        val execPath = File(usrRoot, "libexec/git-core")
                        if (execPath.isDirectory) env["GIT_EXEC_PATH"] = execPath.absolutePath
                        val templates = File(usrRoot, "share/git-core/templates")
                        if (templates.isDirectory) env["GIT_TEMPLATE_DIR"] = templates.absolutePath
                        val certificates = File(usrRoot, "etc/tls/cert.pem")
                        if (certificates.isFile) env["GIT_SSL_CAINFO"] = certificates.absolutePath
                    }
                    val home = File(privateFilesDir, "home").apply { mkdirs() }
                    val temp = File(privateFilesDir, "tmp").apply { mkdirs() }
                    env["HOME"] = home.absolutePath
                    env["TMPDIR"] = temp.absolutePath
                    env["GIT_TERMINAL_PROMPT"] = "0"
                    env["GIT_OPTIONAL_LOCKS"] = "0"
                    env["GCM_INTERACTIVE"] = "Never"
                    env["LC_ALL"] = "C"
                    env.putAll(credentials())
                }
                .start()
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                if (!process.waitFor(500, TimeUnit.MILLISECONDS)) process.destroyForcibly()
                GitCommandResult(124, "Git excedeu o limite de ${timeoutSeconds}s. Operação interrompida.")
            } else {
                GitCommandResult(process.exitValue(), output.takeIf { it.isFile }?.let { readBoundedOutput(it, maxChars) }.orEmpty())
            }
        } catch (error: Exception) {
            GitCommandResult(126, "Não foi possível executar Git: ${error.message ?: error.javaClass.simpleName}")
        } finally {
            output.delete()
        }
    }
}
