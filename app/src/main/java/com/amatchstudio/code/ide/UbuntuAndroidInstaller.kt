package com.amatchstudio.code.ide

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Build
import com.amatchstudio.code.buildengine.DeviceAbi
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
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class UbuntuInstallResult(val ubuntuVersion: String)

/** Installs a private Ubuntu rootfs (ARM64 or x86_64) and leaves CLI installation under the user's control. */
class UbuntuAndroidInstaller(private val context: Context) {
    companion object {
        private const val UBUNTU_VERSION = "24.04.5"
        private val ROOTFS_ARCHIVE = "ubuntu-base-$UBUNTU_VERSION-base-${DeviceAbi.current.ubuntuArch}.tar.gz"
        private val ROOTFS_URL =
            "https://cdimages.ubuntu.com/ubuntu-base/releases/24.04/release/$ROOTFS_ARCHIVE"
        private val ROOTFS_SHA256 = when (DeviceAbi.current) {
            DeviceAbi.ARM64 -> "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2"
            DeviceAbi.X86_64 -> "e77b6f10c2590cef872b33ee9f635a0e3fd1f57fb074c0e52b5c7f56147a0c86"
        }
        private const val MAX_ROOTFS_ARCHIVE_BYTES = 64L * 1024 * 1024
        private const val MAX_UNPACKED_ROOTFS_BYTES = 900L * 1024 * 1024
        private const val MAX_TAR_ENTRIES = 120_000
        private const val MIN_FREE_BYTES = 700L * 1024 * 1024
        private val followingNetwork = AtomicBoolean(false)
        private val installingSkills = AtomicBoolean(false)

        private fun dnsServersOf(link: LinkProperties): List<String> =
            link.dnsServers.mapNotNull(InetAddress::getHostAddress).filter { it.isNotBlank() }

        /** O glibc só lê três servidores: os dois primeiros da rede e um público, para o caso de esses falharem. */
        internal fun resolvConf(network: List<String>): String =
            (network.distinct().take(2) + listOf("1.1.1.1", "8.8.8.8")).distinct().take(3)
                .joinToString("") { "nameserver $it\n" } + "options timeout:2 attempts:2\n"

        private fun writeResolvConf(rootfs: File, network: List<String>) {
            val file = File(rootfs, "etc/resolv.conf")
            file.parentFile?.mkdirs()
            file.writeText(resolvConf(network))
        }

        /** Ao trocar de Wi-Fi para dados móveis, os terminais já abertos passam a usar o DNS da rede nova. */
        private fun followNetwork(manager: ConnectivityManager?, rootfs: File) {
            if (manager == null || !followingNetwork.compareAndSet(false, true)) return
            runCatching {
                manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) {
                        if (rootfs.isDirectory) runCatching { writeResolvConf(rootfs, dnsServersOf(link)) }
                    }
                })
            }.onFailure { followingNetwork.set(false) }
        }
    }

    private val app = context.applicationContext
    private val root = File(app.filesDir, "ubuntu-runtime")
    private val rootfs = File(root, "rootfs")
    private val termuxRoot = File(root, "termux")
    private val agentBin = File(app.filesDir, "agents/bin")
    private val bridge = File(app.filesDir, "agents/bridge")
    private val ubuntuLauncher = File(agentBin, "ubuntu")
    private val agentSetupLauncher = File(agentBin, "agent-setup")

    /** O rootfs e o proot estão utilizáveis. Os scripts são regenerados por [prepareForLaunch]. */
    fun isInstalled(): Boolean = isRootfsUsable(rootfs) && prootBinary.canExecute()

    /** Dos comandos indicados, os que existem no Ubuntu. Os links apontam para caminhos de dentro do rootfs e não se seguem. */
    internal fun installedCommands(commands: Collection<String>): Set<String> {
        val folders = listOf("usr/local/bin", "root/.local/bin", "root/.opencode/bin", "root/.npm-global/bin", "usr/bin").map { File(rootfs, it) }
        return commands.filterTo(HashSet()) { command ->
            folders.any { Files.exists(File(it, command).toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) }
        }
    }

    private val prootBinary get() = File(termuxRoot, "usr/bin/proot")

    // bin é um link para usr/bin dentro do rootfs, por isso usa-se o caminho real.
    private fun isRootfsUsable(candidate: File): Boolean =
        File(candidate, "usr/bin/bash").isFile && File(candidate, "usr/bin/apt-get").isFile

    /**
     * Atualiza scripts, DNS e atalhos de um Ubuntu já instalado. Corre antes de cada sessão, para que
     * uma atualização da app corrija também as instalações antigas. Nunca mexe nos ficheiros do utilizador.
     */
    fun prepareForLaunch() {
        val github = runCatching { GitHubAccount(app).user?.login }.getOrNull()
        writeIfChanged(File(agentBin, "amatch"), AgentBridge.script(bridge.absolutePath, "/system/bin/sh"), executable = true)
        val skills = com.amatchstudio.code.ai.AgentSkillStore(app)
        writeBriefing(File(app.filesDir, "home"), AgentBriefing.text(inUbuntu = false, github))
        // Copiar as skills leva segundos na primeira vez: o terminal não espera por elas.
        val homes = listOfNotNull(File(app.filesDir, "home"), File(rootfs, "root").takeIf { isInstalled() })
        if (installingSkills.compareAndSet(false, true)) kotlin.concurrent.thread(name = "skills", isDaemon = true) {
            try { homes.forEach { home -> runCatching { skills.installFor(home) } } } finally { installingSkills.set(false) }
        }
        if (!isInstalled()) return
        writeBriefing(File(rootfs, "root"), AgentBriefing.text(inUbuntu = true, github))
        ensureProotAlias()
        writeSystemFiles(rootfs)
        writeLaunchers()
    }

    suspend fun install(onProgress: (String) -> Unit = {}): UbuntuInstallResult =
        withContext(Dispatchers.IO) {
            require(DeviceAbi.current.abi in Build.SUPPORTED_ABIS) {
                "O Ubuntu deste ambiente requer um Android de 64 bits."
            }
            agentBin.mkdirs()
            checkLauncherCollision(ubuntuLauncher, UbuntuRuntimeScripts.LAUNCHER_MARKER)
            checkLauncherCollision(agentSetupLauncher, "# AMATCH_UBUNTU_COMMAND:")
            if (!isRootfsUsable(rootfs) && app.filesDir.usableSpace < MIN_FREE_BYTES) {
                throw IOException("Liberta espaço: o Ubuntu precisa de pelo menos 700 MB livres.")
            }

            onProgress("A preparar o proot no armazenamento privado…")
            val proot = ensureProot(onProgress)
            if (!isRootfsUsable(rootfs)) {
                val stage = File(root, ".install-${UUID.randomUUID()}").apply { mkdirs() }
                val stagedRootfs = File(stage, "rootfs").apply { mkdirs() }
                val archive = File(stage, ROOTFS_ARCHIVE)
                try {
                    onProgress("A descarregar Ubuntu $UBUNTU_VERSION…")
                    download(ROOTFS_URL, archive, MAX_ROOTFS_ARCHIVE_BYTES) { percent ->
                        onProgress("A descarregar Ubuntu $UBUNTU_VERSION… $percent%")
                    }
                    verifySha256(archive, ROOTFS_SHA256)
                    onProgress("A extrair o sistema Ubuntu…")
                    extractRootfs(archive, stagedRootfs, onProgress)
                    writeSystemFiles(stagedRootfs)
                    onProgress("A verificar o Ubuntu…")
                    runProcess(proot, stagedRootfs, listOf("/bin/bash", "--version"), 60)
                    activateRootfs(stagedRootfs)
                } finally {
                    stage.deleteRecursively()
                }
            }
            prepareForLaunch()
            UbuntuInstallResult(UBUNTU_VERSION)
        }

    private fun checkLauncherCollision(file: File, marker: String) {
        if (file.exists() && !runCatching { file.readText().startsWith("#!/system/bin/sh\n$marker") }.getOrDefault(false)) {
            throw IOException("Já existe um comando '${file.name}' em files/agents/bin. Foi preservado; renomeia-o antes de continuar.")
        }
    }

    private fun ensureProot(onProgress: (String) -> Unit): File {
        val alias = "/data/data/${app.packageName}/files/ub"
        require(alias.length <= 31) { "O caminho privado desta app excede o limite do proot Android." }
        val proot = File(termuxRoot, "usr/bin/proot")
        if (!proot.isFile || !proot.canExecute()) {
            onProgress("A instalar proot e dependências Android…")
            TermuxToolchainInstaller(
                rootPackage = "proot",
                prefixAlias = alias,
            ).install(termuxRoot)
        } else {
            ensureProotAlias()
        }
        require(proot.isFile && proot.canExecute()) { "O pacote não disponibilizou o executável proot." }
        ensureProotTempDirectory()
        return proot
    }

    private fun ensureProotAlias() {
        val alias = File("/data/data/${app.packageName}/files/ub")
        val prefix = File(termuxRoot, "usr")
        if (!runCatching { alias.canonicalFile == prefix.canonicalFile }.getOrDefault(false)) {
            PrefixAliasLinker.link(alias, prefix)
        }
    }

    private fun ensureProotTempDirectory() {
        val temporary = File(termuxRoot, "usr/tmp")
        if (!temporary.isDirectory && !temporary.mkdirs() && !temporary.isDirectory) {
            throw IOException("Não foi possível preparar a pasta temporária do proot: ${temporary.path}")
        }
    }

    private fun download(url: String, destination: File, maxBytes: Long, onPercent: (Int) -> Unit) {
        destination.parentFile?.mkdirs()
        val connection = openConnection(url)
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Download falhou (HTTP $code).")
            if (connection.contentLengthLong > maxBytes) throw IOException("O pacote excede o tamanho máximo permitido.")
            val expected = connection.contentLengthLong
            var lastPercent = -1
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
                        val percent = if (expected > 0) (total * 100 / expected).toInt() else -1
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onPercent(percent)
                        }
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
                                Files.deleteIfExists(output.toPath())
                                Files.createSymbolicLink(output.toPath(), Paths.get(entry.linkName))
                            }
                            entry.isLink -> {
                                val linkMember = safeTarMember(entry.linkName)
                                if (linkMember.isNotEmpty()) {
                                    output.parentFile?.mkdirs()
                                    Files.deleteIfExists(output.toPath())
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

    /** Ficheiros de sistema geridos pela app. O `.bashrc` só tem o seu bloco substituído. */
    private fun writeSystemFiles(target: File) {
        listOf("dev", "proc", "sys", "sdcard", "projects", "workspace", "tmp", "root").forEach { File(target, it).mkdirs() }
        File(target, "tmp").apply {
            setReadable(true, false); setWritable(true, false); setExecutable(true, false)
        }
        UbuntuRuntimeScripts.systemFiles().forEach { (path, file) -> writeIfChanged(File(target, path), file.first, file.second) }
        UbuntuRuntimeScripts.fakeProcFiles(Runtime.getRuntime().availableProcessors()).forEach { (name, text) ->
            writeIfChanged(File(target, "var/lib/amatch/proc/$name"), text, executable = false)
        }
        writeIfChanged(File(target, "usr/local/bin/agent-setup"), AgentCliSetupScriptBuilder.build(), executable = true)
        val bashrc = File(target, "root/.bashrc")
        val existing = if (bashrc.isFile) bashrc.readText() else ""
        writeIfChanged(bashrc, UbuntuRuntimeScripts.mergeBashrc(existing), executable = false)
        val profile = File(target, "root/.profile")
        if (!profile.exists()) writeIfChanged(profile, "[ -f ~/.bashrc ] && . ~/.bashrc\n", executable = false)
        updateRootfsDns(target)
    }

    /** Cada agente lê o seu ficheiro ao arrancar; falhar um não pode impedir o terminal de abrir. */
    private fun writeBriefing(home: File, block: String) {
        AgentBriefing.FILES.forEach { path ->
            runCatching {
                val file = File(home, path)
                writeIfChanged(file, AgentBriefing.merge(if (file.isFile) file.readText() else "", block), executable = false)
            }
        }
    }

    private fun updateRootfsDns(targetRootfs: File) {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val servers = runCatching {
            manager?.activeNetwork?.let(manager::getLinkProperties)?.let(::dnsServersOf).orEmpty()
        }.getOrDefault(emptyList())
        writeResolvConf(targetRootfs, servers)
        followNetwork(manager, targetRootfs)
    }

    /** Troca o rootfs e conserva a pasta pessoal (logins, histórico e configuração dos agentes). */
    private fun activateRootfs(stagedRootfs: File) {
        val backup = File(root, "rootfs.previous")
        // Uma ativação interrompida deixa aqui o sistema anterior: recupera-o antes de continuar.
        if (backup.exists() && !rootfs.exists()) backup.renameTo(rootfs)
        if (backup.exists()) backup.deleteRecursively()
        val oldHome = File(rootfs, "root")
        val newHome = File(stagedRootfs, "root")
        if (oldHome.isDirectory) {
            val pristine = File(stagedRootfs, "root.new")
            if (!newHome.renameTo(pristine) || !oldHome.renameTo(newHome)) {
                pristine.renameTo(newHome)
                throw IOException("Não foi possível conservar a pasta pessoal do Ubuntu anterior.")
            }
            pristine.deleteRecursively()
        }
        if (rootfs.exists() && !rootfs.renameTo(backup)) {
            newHome.renameTo(oldHome)
            throw IOException("Não foi possível substituir o Ubuntu anterior.")
        }
        if (!stagedRootfs.renameTo(rootfs)) {
            backup.renameTo(rootfs)
            newHome.renameTo(File(rootfs, "root"))
            throw IOException("Não foi possível ativar o novo Ubuntu.")
        }
        backup.deleteRecursively()
    }

    private fun writeLaunchers() {
        val script = UbuntuRuntimeScripts.launcher(
            UbuntuRuntimeScripts.Paths(
                rootfs = rootfs.absolutePath,
                prefix = File(termuxRoot, "usr").absolutePath,
                proot = prootBinary.absolutePath,
                projects = File(app.filesDir, "projects").apply { mkdirs() }.canonicalPath,
                temporary = File(app.cacheDir, "ubuntu-tmp").absolutePath,
                bridge = bridge.absolutePath,
            ),
        )
        writeIfChanged(ubuntuLauncher, script, executable = true)
        writeForwarder("agent-setup")
        AgentCliCatalog.agents.forEach { writeForwarder(it.commandName) }
    }

    private fun writeForwarder(command: String) {
        val destination = File(agentBin, command)
        val marker = "#!/system/bin/sh\n# AMATCH_UBUNTU_COMMAND:"
        // Um comando com o mesmo nome criado pelo utilizador é respeitado.
        if (destination.exists() && !runCatching { destination.readText().startsWith(marker) }.getOrDefault(false)) return
        writeIfChanged(destination, UbuntuRuntimeScripts.forwarder(command, ubuntuLauncher.absolutePath), executable = true)
    }

    private fun writeIfChanged(destination: File, text: String, executable: Boolean) {
        if (destination.isFile && destination.length() < 1_000_000 && destination.readText() == text &&
            (!executable || destination.canExecute())
        ) return
        destination.parentFile?.mkdirs()
        val temporary = File(destination.parentFile, destination.name + ".amatch-new")
        try {
            temporary.writeText(text)
            temporary.setReadable(true, false)
            if (executable) temporary.setExecutable(true, false)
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
            throw IOException("Não foi possível escrever ${destination.name}.", failure)
        }
    }

    private fun runProcess(proot: File, selectedRootfs: File, command: List<String>, timeoutSeconds: Long): String {
        val temporary = File(app.cacheDir, "ubuntu-tmp").apply { mkdirs() }
        val process = ProcessBuilder(
            listOf(
                proot.absolutePath,
                "--link2symlink", "--kill-on-exit", "-0", "-r", selectedRootfs.absolutePath,
                "-b", "/dev", "-b", "/proc", "-w", "/root",
                "/usr/bin/env", "-u", "LD_LIBRARY_PATH", "-u", "LD_PRELOAD",
                "HOME=/root", "USER=root", "LOGNAME=root", "TERM=xterm-256color",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "SHELL=/bin/bash", "TMPDIR=/tmp",
            ) + command,
        ).directory(app.filesDir).redirectErrorStream(true).apply {
            environment()["PROOT_TMP_DIR"] = temporary.absolutePath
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
}
