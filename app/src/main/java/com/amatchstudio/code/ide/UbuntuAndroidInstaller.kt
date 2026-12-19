package com.amatchstudio.code.ide

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import com.amatchstudio.code.buildengine.PrefixAliasLinker
import com.amatchstudio.code.buildengine.TermuxToolchainInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.Paths
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

data class UbuntuInstallResult(val ubuntuVersion: String)

/** Installs a private Ubuntu ARM64 rootfs and leaves CLI installation under the user's control. */
class UbuntuAndroidInstaller(private val context: Context) {
    companion object {
        private const val UBUNTU_VERSION = "24.04.5"
        private const val ROOTFS_ARCHIVE = "ubuntu-base-$UBUNTU_VERSION-base-arm64.tar.gz"
        private const val ROOTFS_URL =
            "https://cdimages.ubuntu.com/ubuntu-base/releases/24.04/release/$ROOTFS_ARCHIVE"
        private const val ROOTFS_SHA256 = "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2"
        private const val MAX_ROOTFS_ARCHIVE_BYTES = 64L * 1024 * 1024
        private const val MAX_UNPACKED_ROOTFS_BYTES = 900L * 1024 * 1024
        private const val MAX_TAR_ENTRIES = 120_000
        private const val INSTALL_MARKER = "AMATCH_UBUNTU_ROOTFS_24_04_AGENT_SETUP_1"
        private const val UBUNTU_LAUNCHER_MARKER = "# AMATCH_UBUNTU_ROOTFS_24_04"
        private const val AGENT_SETUP_MARKER = "# AMATCH_UBUNTU_AGENT_SETUP"
    }

    private val app = context.applicationContext
    private val root = File(app.filesDir, "ubuntu-runtime")
    private val rootfs = File(root, "rootfs")
    private val termuxRoot = File(root, "termux")
    private val agentBin = File(app.filesDir, "agents/bin")
    private val ubuntuLauncher = File(agentBin, "ubuntu")
    private val agentSetupLauncher = File(agentBin, "agent-setup")
    private val rootfsVersionFile = File(root, "rootfs.version")

    fun isInstalled(): Boolean =
        rootfsVersionFile.isFile &&
            runCatching { rootfsVersionFile.readText().trim() == INSTALL_MARKER }.getOrDefault(false) &&
            File(rootfs, "bin/bash").exists() &&
            File(rootfs, "usr/local/bin/agent-setup").canExecute() &&
            ubuntuLauncher.isFile && ubuntuLauncher.canExecute() &&
            agentSetupLauncher.isFile && agentSetupLauncher.canExecute() &&
            File(termuxRoot, "usr/bin/proot").let { it.isFile && it.canExecute() }

    suspend fun install(onProgress: (String) -> Unit = {}): UbuntuInstallResult =
        withContext(Dispatchers.IO) {
            require(Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }) {
                "O Ubuntu deste ambiente requer Android ARM64 (arm64-v8a)."
            }
            agentBin.mkdirs()
            checkLauncherCollision(ubuntuLauncher, UBUNTU_LAUNCHER_MARKER)
            checkLauncherCollision(agentSetupLauncher, "# AMATCH_UBUNTU_COMMAND:agent-setup")

            onProgress("A preparar o proot ARM64 no armazenamento privado…")
            val proot = ensureProot(onProgress)
            if (!isRootfsPresent()) {
                val stage = File(root, ".install-${UUID.randomUUID()}").apply { mkdirs() }
                val stagedRootfs = File(stage, "rootfs").apply { mkdirs() }
                val archive = File(stage, ROOTFS_ARCHIVE)
                try {
                    onProgress("A descarregar Ubuntu Base 24.04.5 ARM64 (29 MB)…")
                    download(ROOTFS_URL, archive, MAX_ROOTFS_ARCHIVE_BYTES)
                    verifySha256(archive, ROOTFS_SHA256)
                    onProgress("A extrair a raiz Ubuntu privada…")
                    extractRootfs(archive, stagedRootfs, onProgress)
                    prepareRootfs(stagedRootfs)
                    onProgress("A validar a shell Ubuntu dentro do proot…")
                    runProcess(proot, stagedRootfs, listOf("/bin/bash", "--version"), 60)
                    activateRootfs(stagedRootfs)
                    rootfsVersionFile.writeText(INSTALL_MARKER)
                } finally {
                    stage.deleteRecursively()
                }
            }
            ensureBashShellIntegration(rootfs)
            writeAgentSetupScript(rootfs)
            writeLaunchers()
            UbuntuInstallResult(UBUNTU_VERSION)
        }

    private fun isRootfsPresent(): Boolean =
        rootfsVersionFile.isFile &&
            runCatching { rootfsVersionFile.readText().trim() == INSTALL_MARKER }.getOrDefault(false) &&
            File(rootfs, "bin/bash").exists() && File(rootfs, "usr/bin/apt-get").exists() &&
            File(rootfs, "usr/local/bin/agent-setup").canExecute()

    private fun checkLauncherCollision(file: File, marker: String) {
        if (file.exists() && !runCatching { file.readText().startsWith("#!/system/bin/sh\n$marker") }.getOrDefault(false)) {
            throw IOException("Já existe um comando '${file.name}' em files/agents/bin. Foi preservado; renomeia-o antes de continuar.")
        }
    }

    private fun ensureProot(onProgress: (String) -> Unit): File {
        val alias = "/data/data/${app.packageName}/files/ub"
        require(alias.length <= 31) { "O caminho privado desta app excede o limite do proot Android." }
        val proot = File(termuxRoot, "usr/bin/proot")
        val prefix = File(termuxRoot, "usr")
        if (!proot.isFile || !proot.canExecute()) {
            onProgress("A instalar proot e dependências Android…")
            TermuxToolchainInstaller(
                rootPackage = "proot",
                prefixAlias = alias,
            ).install(termuxRoot)
        } else if (!runCatching { File(alias).canonicalFile == prefix.canonicalFile }.getOrDefault(false)) {
            PrefixAliasLinker.link(File(alias), prefix)
        }
        require(proot.isFile && proot.canExecute()) { "O pacote ARM64 não disponibilizou o executável proot." }
        ensureProotTempDirectory()
        return proot
    }

    private fun ensureProotTempDirectory() {
        val temporary = File(termuxRoot, "usr/tmp")
        if (!temporary.isDirectory && !temporary.mkdirs() && !temporary.isDirectory) {
            throw IOException("Não foi possível preparar a pasta temporária do proot: ${temporary.path}")
        }
    }

    private fun download(url: String, destination: File, maxBytes: Long) {
        destination.parentFile?.mkdirs()
        val connection = openConnection(url)
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Download falhou (HTTP $code).")
            if (connection.contentLengthLong > maxBytes) throw IOException("O pacote excede o tamanho máximo permitido.")
            connection.inputStream.use { input ->
                destination.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxBytes) throw IOException("O download excedeu o tamanho máximo permitido.")
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (!destination.isFile || destination.length() == 0L) throw IOException("Download vazio.")
        } catch (failure: Exception) {
            destination.delete()
            throw failure
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(url: String): java.net.HttpURLConnection {
        val connection = URL(url).openConnection() as? java.net.HttpURLConnection
            ?: throw IOException("Protocolo de download inválido.")
        connection.connectTimeout = 25_000
        connection.readTimeout = 120_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "AMATCH-STUDIO-CODE/Ubuntu-Installer")
        connection.setRequestProperty("Accept-Encoding", "identity")
        return connection
    }

    private fun verifySha256(file: File, expected: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(expected, ignoreCase = true)) {
            file.delete()
            throw IOException("A verificação SHA-256 falhou para ${file.name}.")
        }
    }

    private fun extractRootfs(archive: File, destination: File, onProgress: (String) -> Unit) {
        val canonicalRoot = destination.canonicalFile
        var entries = 0
        var unpacked = 0L
        GzipCompressorInputStream(archive.inputStream().buffered(), true).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                var entry = tar.nextEntry
                while (entry != null) {
                    entries += 1
                    if (entries > MAX_TAR_ENTRIES) throw IOException("O Ubuntu Base tem entradas a mais para esta instalação.")
                    val member = safeTarMember(entry.name)
                    if (member.isNotEmpty()) {
                        val output = File(destination, member)
                        val outputPath = output.canonicalPath
                        if (outputPath != canonicalRoot.path && !outputPath.startsWith(canonicalRoot.path + File.separator)) {
                            throw IOException("O arquivo Ubuntu contém um caminho fora da raiz privada.")
                        }
                        when {
                            entry.isDirectory -> output.mkdirs()
                            entry.isSymbolicLink -> {
                                output.parentFile?.mkdirs()
                                if (Files.exists(output.toPath())) Files.delete(output.toPath())
                                Files.createSymbolicLink(output.toPath(), Paths.get(entry.linkName))
                            }
                            entry.isLink -> {
                                val linkMember = safeTarMember(entry.linkName)
                                if (linkMember.isNotEmpty()) {
                                    output.parentFile?.mkdirs()
                                    if (Files.exists(output.toPath())) Files.delete(output.toPath())
                                    val source = File(destination, linkMember)
                                    val relative = output.parentFile!!.toPath().relativize(source.toPath())
                                    if (source.isFile) runCatching { Files.createLink(output.toPath(), source.toPath()) }
                                        .getOrElse { Files.createSymbolicLink(output.toPath(), relative) }
                                    else Files.createSymbolicLink(output.toPath(), relative)
                                }
                            }
                            entry.isFile -> {
                                output.parentFile?.mkdirs()
                                output.outputStream().buffered().use { stream ->
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        val count = tar.read(buffer)
                                        if (count < 0) break
                                        unpacked += count
                                        if (unpacked > MAX_UNPACKED_ROOTFS_BYTES) {
                                            throw IOException("O Ubuntu Base excedeu o limite de extração permitido.")
                                        }
                                        stream.write(buffer, 0, count)
                                    }
                                }
                                val mode = entry.mode
                                output.setReadable((mode and 0b100100100) != 0, false)
                                output.setWritable((mode and 0b010010010) != 0, false)
                                output.setExecutable((mode and 0b001001001) != 0, false)
                                if (entries % 10_000 == 0) onProgress("A extrair Ubuntu Base… $entries ficheiros")
                            }
                        }
                    }
                    entry = tar.nextEntry
                }
            }
        }
        require(File(destination, "bin/bash").exists()) { "O arquivo Ubuntu não contém /bin/bash." }
        require(File(destination, "usr/bin/apt-get").isFile) { "O arquivo Ubuntu não contém apt-get." }
    }

    private fun safeTarMember(raw: String): String {
        val normalized = raw.replace('\\', '/').removePrefix("./")
        require(!normalized.startsWith('/')) { "O arquivo Ubuntu contém um caminho absoluto inválido." }
        val parts = normalized.split('/').filter { it.isNotEmpty() && it != "." }
        require(parts.none { it == ".." }) { "O arquivo Ubuntu contém navegação para fora da raiz." }
        return parts.joinToString(File.separator)
    }


    /**
     * Adds VS Code-style OSC 633 shell markers without replacing the user's existing .bashrc.
     * The terminal treats these markers as metadata only; arbitrary OSC output never runs actions.
     */
    /**
     * Adds VS Code-style OSC 633 shell markers without replacing the user's existing .bashrc.
     * The terminal treats these markers as metadata only; arbitrary OSC output never runs actions.
     */
    private fun ensureBashShellIntegration(targetRootfs: File) {
        val bashrc = File(targetRootfs, "root/.bashrc")
        bashrc.parentFile?.mkdirs()
        val existing = if (bashrc.isFile) bashrc.readText() else ""
        val marker = "# >>> AMATCH STUDIO CODE SHELL INTEGRATION >>>"
        if (existing.contains(marker)) return

        val integration = """
            $marker
            if [[ @DOLLAR@- == *i* && @DOLLAR@{TERM_PROGRAM:-} == "AMATCH STUDIO CODE" && @DOLLAR@{AMATCH_SHELL_INTEGRATION_ACTIVE:-0} != 1 ]]; then
              export AMATCH_SHELL_INTEGRATION_ACTIVE=1
              __amatch_original_prompt_command=@DOLLAR@{PROMPT_COMMAND:-}
              __amatch_prompt_command() {
                local __amatch_status=@DOLLAR@? __amatch_in_prompt=1
                if [[ -n "@DOLLAR@__amatch_original_prompt_command" ]]; then
                  builtin eval "@DOLLAR@__amatch_original_prompt_command"
                fi
                printf '\033]633;D;%s\a' "@DOLLAR@__amatch_status"
                printf '\033]633;A\a'
                case "@DOLLAR@PWD" in
                  *@DOLLAR@'\a'*|*@DOLLAR@'\e'*) ;;
                  *) printf '\033]633;P;Cwd=%s\a' "@DOLLAR@PWD" ;;
                esac
                printf '\033]633;B\a'
                __amatch_in_prompt=0
              }
              __amatch_preexec() {
                if [[ "@DOLLAR@{__amatch_in_prompt:-0}" == 1 ]]; then return; fi
                case "@DOLLAR@{BASH_COMMAND-}" in
                  __amatch_preexec*|__amatch_prompt_command*|local\ __amatch_status=*) return ;;
                esac
                printf '\033]633;C\a'
              }
              trap '__amatch_preexec' DEBUG
              PROMPT_COMMAND=__amatch_prompt_command
            fi
            # <<< AMATCH STUDIO CODE SHELL INTEGRATION <<<
        """.trimIndent().replace("@DOLLAR@", '$'.toString())

        val temporary = File(bashrc.parentFile, ".bashrc.amatch.tmp")
        temporary.writeText(existing.trimEnd() + "\n\n" + integration + "\n")
        try {
            Files.move(
                temporary.toPath(),
                bashrc.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), bashrc.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }


    private fun writeAgentSetupScript(targetRootfs: File) {
        val setup = File(targetRootfs, "usr/local/bin/agent-setup")
        setup.parentFile?.mkdirs()
        val temporary = File(setup.parentFile, "agent-setup.new")
        temporary.writeText(AgentCliSetupScriptBuilder.build())
        temporary.setExecutable(true, false)
        try {
            try {
                Files.move(
                    temporary.toPath(), setup.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), setup.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (failure: Exception) {
            temporary.delete()
            throw IOException("Não foi possível atualizar o gestor de agentes do Ubuntu.", failure)
        }
    }

    private fun prepareRootfs(destination: File) {
        listOf("dev", "proc", "sys", "workspace", "root", "usr/local/bin", "usr/sbin", "etc").forEach {
            File(destination, it).mkdirs()
        }
        // PRoot has no systemd/service manager. Prevent package post-install scripts from
        // trying to start daemons that cannot be supervised inside this Android userland.
        val servicePolicy = File(destination, "usr/sbin/policy-rc.d")
        servicePolicy.writeText(
            "#!/bin/sh\n# AMATCH Android userland: services are started manually.\nexit 101\n",
        )
        servicePolicy.setExecutable(true, false)
        File(destination, "etc/hostname").writeText("amatch-ubuntu\n")
        File(destination, "etc/hosts").writeText("127.0.0.1 localhost amatch-ubuntu\n::1 localhost ip6-localhost ip6-loopback\n")
        updateRootfsDns(destination)
        File(destination, "root/.bashrc").writeText(
            "export PS1='\\[\\033[1;32m\\]ubuntu@amatch\\[\\033[0m\\]:\\[\\033[1;34m\\]\\w\\[\\033[0m\\]# '\n" +
                "export TERM=\"\${TERM:-xterm-256color}\"\n" +
                "export COLORTERM=\"\${COLORTERM:-truecolor}\"\n" +
                "export PATH=\"\$HOME/.local/bin:\$HOME/.opencode/bin:\$HOME/.npm-global/bin:\$PATH\"\n" +
                "alias ll='ls -alF'\n",
        )
        File(destination, "root/.profile").writeText(
            "export PATH=\"\$HOME/.local/bin:\$HOME/.opencode/bin:\$HOME/.npm-global/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\"\n" +
                "[ -f \"\$HOME/.bashrc\" ] && . \"\$HOME/.bashrc\"\n",
        )
        File(destination, "usr/local/bin").mkdirs()    }

    fun refreshNetworkConfiguration() {
        if (isRootfsPresent()) {
            ensureProotTempDirectory()
            updateRootfsDns(rootfs)
        }
    }

    private fun updateRootfsDns(targetRootfs: File) {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val servers = runCatching {
            manager?.let { connectivity ->
                connectivity.activeNetwork?.let(connectivity::getLinkProperties)?.dnsServers
            }
                ?.mapNotNull(InetAddress::getHostAddress)
                ?.filter { it.isNotBlank() }
                .orEmpty()
        }.getOrDefault(emptyList())
        val nameservers = servers.ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
            .distinct().take(4).joinToString("\n") { "nameserver $it" }
        val resolv = File(targetRootfs, "etc/resolv.conf")
        resolv.parentFile?.mkdirs()
        resolv.writeText(nameservers + "\noptions timeout:2 attempts:2\n")
    }

    private fun activateRootfs(stagedRootfs: File) {
        val backup = File(root, "rootfs.previous")
        if (backup.exists()) backup.deleteRecursively()
        if (rootfs.exists() && !rootfs.renameTo(backup)) throw IOException("Não foi possível preservar a raiz Ubuntu anterior.")
        if (!stagedRootfs.renameTo(rootfs)) {
            if (backup.exists()) backup.renameTo(rootfs)
            throw IOException("Não foi possível ativar a nova raiz Ubuntu.")
        }
        backup.deleteRecursively()
    }

    private fun writeLaunchers() {
        val quote = ::shellQuote
        val proot = File(termuxRoot, "usr/bin/proot").absolutePath
        val runtimePrefix = File(termuxRoot, "usr").absolutePath
        val ubuntuScript = buildString {
            appendLine("#!/system/bin/sh")
            appendLine(UBUNTU_LAUNCHER_MARKER)
            appendLine("ROOT=${quote(rootfs.absolutePath)}")
            appendLine("PREFIX=${quote(runtimePrefix)}")
            appendLine("PROOT=${quote(proot)}")
            appendLine("WORKSPACE=\${PWD:-\$HOME}")
            appendLine("[ -d \"\$WORKSPACE\" ] || WORKSPACE=\$HOME")
            appendLine("export TMPDIR=\${TMPDIR:-${shellQuote(File(app.cacheDir, "ubuntu-tmp").absolutePath)}}")
            appendLine("mkdir -p \"\$TMPDIR\"")
            appendLine("export PATH=\"\$PREFIX/bin:/system/bin:/system/xbin\"")
            appendLine("export LD_LIBRARY_PATH=\"\$PREFIX/lib\${LD_LIBRARY_PATH:+:\$LD_LIBRARY_PATH}\"")
            appendLine("if [ \"\$#\" -gt 0 ]; then")
            appendLine("  exec \"\$PROOT\" --link2symlink -0 -r \"\$ROOT\" -b /dev -b /proc -b /sys -b \"\$WORKSPACE:/workspace\" -w /workspace /usr/bin/env HOME=/root USER=root LOGNAME=root TERM=\"\${TERM:-xterm-256color}\" COLORTERM=\"\${COLORTERM:-truecolor}\" PATH=/root/.local/bin:/root/.opencode/bin:/root/.npm-global/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin SHELL=/bin/bash \"\$@\"")
            appendLine("fi")
            appendLine("exec \"\$PROOT\" --link2symlink -0 -r \"\$ROOT\" -b /dev -b /proc -b /sys -b \"\$WORKSPACE:/workspace\" -w /workspace /usr/bin/env HOME=/root USER=root LOGNAME=root TERM=\"\${TERM:-xterm-256color}\" COLORTERM=\"\${COLORTERM:-truecolor}\" PATH=/root/.local/bin:/root/.opencode/bin:/root/.npm-global/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin SHELL=/bin/bash \${quote("TERM_PROGRAM=AMATCH STUDIO CODE")} TMPDIR=/tmp PAGER=cat HISTFILE=/root/.bash_history HISTSIZE=10000 HISTFILESIZE=20000 LANG=C.UTF-8 /bin/bash --login")
        }
        writeOwnedLauncher(ubuntuLauncher, ubuntuScript)
        writeForwarder(agentSetupLauncher, "agent-setup", "/usr/local/bin/agent-setup")
        listOf("opencode", "muse", "codex", "claude", "qwen", "agy", "kiro-cli", "goose", "aider", "gemini").forEach { command ->
            writeForwarder(File(agentBin, command), command, "/usr/bin/env")
        }
    }

    private fun writeForwarder(destination: File, command: String, target: String) {
        val marker = "# AMATCH_UBUNTU_COMMAND:$command"
        if (destination.exists() && !runCatching { destination.readText().startsWith("#!/system/bin/sh\n$marker") }.getOrDefault(false)) {
            return
        }
        val script = buildString {
            appendLine("#!/system/bin/sh")
            appendLine(marker)
            if (target == "/usr/bin/env") {
                appendLine("exec ${shellQuote(ubuntuLauncher.absolutePath)} /usr/bin/env ${shellQuote(command)} \"\$@\"")
            } else {
                appendLine("exec ${shellQuote(ubuntuLauncher.absolutePath)} ${shellQuote(target)} \"\$@\"")
            }
        }
        writeOwnedLauncher(destination, script)
    }

    private fun writeOwnedLauncher(destination: File, text: String) {
        destination.parentFile?.mkdirs()
        val temporary = File(destination.parentFile, destination.name + ".new")
        temporary.writeText(text)
        temporary.setExecutable(true, false)
        try {
            try {
                Files.move(
                    temporary.toPath(), destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (failure: Exception) {
            temporary.delete()
            throw IOException("Não foi possível ativar o comando ${destination.name}.", failure)
        }
    }

    private fun runProcess(proot: File, selectedRootfs: File, command: List<String>, timeoutSeconds: Long): String {
        val temporary = File(app.cacheDir, "ubuntu-tmp").apply { mkdirs() }
        val process = ProcessBuilder(
            listOf(
                proot.absolutePath,
                "--link2symlink", "-0", "-r", selectedRootfs.absolutePath,
                "-b", "/dev", "-b", "/proc", "-w", "/root",
                "/usr/bin/env",
                "HOME=/root", "USER=root", "LOGNAME=root", "TERM=xterm-256color",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "SHELL=/bin/bash", "TMPDIR=/tmp",
            ) + command,
        ).directory(app.filesDir).redirectErrorStream(true).apply {
            environment()["TMPDIR"] = temporary.absolutePath
            environment()["PATH"] = "${termuxRoot.absolutePath}/usr/bin:/system/bin:/system/xbin"
            environment()["LD_LIBRARY_PATH"] = "${termuxRoot.absolutePath}/usr/lib:/system/lib64:/system/lib"
        }.start()
        val output = ByteArrayOutputStream()
        val reader = Thread({
            runCatching {
                process.inputStream.use { input ->
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (output.size() < 64 * 1024) output.write(buffer, 0, minOf(count, 64 * 1024 - output.size()))
                    }
                }
            }
        }, "amatch-ubuntu-probe-output").apply { isDaemon = true; start() }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroy()
            if (!process.waitFor(500, TimeUnit.MILLISECONDS)) process.destroyForcibly()
            reader.join(500)
            throw IOException("A validação do Ubuntu excedeu $timeoutSeconds segundos.")
        }
        reader.join(1_000)
        val result = output.toString(Charsets.UTF_8.name())
        if (process.exitValue() != 0) {
            throw IOException("O ambiente Ubuntu não iniciou a shell (código ${process.exitValue()}): ${result.take(2_000)}")
        }
        return result
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
