package com.qtcreatormobile.app.ide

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

/** Safe, bounded Git wrapper. No shell interpolation, force/reset/clean commands or interactive prompts. */
class WorkspaceGitManager(private val privateFilesDir: File) {
    private val executableCandidates = listOf(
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
            "Stage All recusado: foi detetado um ficheiro potencialmente sensível ($sensitive). Usa staging por caminho apenas para ficheiros não sensíveis e confirma o .gitignore."
        }
        return run(root, listOf("add", "-A", "--", "."))
    }

    fun unstageAll(workspace: File): GitCommandResult =
        run(requireWorkspace(workspace), listOf("reset", "--", "."))

    fun commit(workspace: File, message: String): GitCommandResult {
        val root = requireWorkspace(workspace)
        val clean = message.trim()
        require(clean.isNotBlank()) { "A mensagem do commit não pode estar vazia." }
        require(clean.length <= 200) { "A mensagem do commit excede 200 caracteres." }
        val staged = run(root, listOf("diff", "--cached", "--name-only"))
        check(staged.successful) { staged.output }
        val sensitive = staged.output.lineSequence().map { it.trim() }.firstOrNull(::isSensitiveGitPath)
        require(sensitive == null) {
            "Commit recusado: o staging contém um ficheiro potencialmente sensível ($sensitive). Remove-o do staging e revê o conteúdo."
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
        return run(root, listOf("push", "-u", "origin", branch.output.trim()), timeoutSeconds = 90)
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
        return run(root, listOf("pull", "--ff-only"), timeoutSeconds = 90)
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
            listOf("secret", "credential", "password", "token", "private", "api-key", "api_key").any { marker -> name.contains(marker) }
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
        require(target.exists()) { "O caminho não existe: $path" }
        if (command == "add") {
            require(!isSensitiveGitPath(path)) { "Staging de ficheiros potencialmente sensíveis foi bloqueado." }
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
                    }
                    val home = File(privateFilesDir, "home").apply { mkdirs() }
                    val temp = File(privateFilesDir, "tmp").apply { mkdirs() }
                    env["HOME"] = home.absolutePath
                    env["TMPDIR"] = temp.absolutePath
                    env["GIT_TERMINAL_PROMPT"] = "0"
                    env["GIT_OPTIONAL_LOCKS"] = "0"
                    env["GCM_INTERACTIVE"] = "Never"
                }
                .start()
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                if (!process.waitFor(500, TimeUnit.MILLISECONDS)) process.destroyForcibly()
                GitCommandResult(124, "Git excedeu o limite de ${timeoutSeconds}s. Operação interrompida.")
            } else {
                GitCommandResult(process.exitValue(), output.takeIf { it.isFile }?.let(::readBoundedOutput).orEmpty())
            }
        } catch (error: Exception) {
            GitCommandResult(126, "Não foi possível executar Git: ${error.message ?: error.javaClass.simpleName}")
        } finally {
            output.delete()
        }
    }
}
