package com.amatchstudio.code.ai

import android.content.Context
import android.os.Build
import com.amatchstudio.code.buildengine.TermuxToolchainInstaller
import com.amatchstudio.code.buildengine.TermuxPackageIndexResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

data class ClaudeProxyLease(val id: String, val environment: Map<String, String>)

/**
 * Loopback-only HTTP CONNECT bridge. Hostnames are resolved by Android's Bionic
 * resolver; the CLI receives a per-session token so this cannot become an open proxy.
 */
object ClaudeCodeAndroidProxyManager {
    private val leases = ConcurrentHashMap<String, LocalConnectProxy>()

    fun open(): ClaudeProxyLease {
        val proxy = LocalConnectProxy()
        proxy.start()
        val id = UUID.randomUUID().toString()
        leases[id] = proxy
        val url = "http://amatch:${proxy.token}@127.0.0.1:${proxy.port}"
        return ClaudeProxyLease(
            id,
            mapOf(
                "http_proxy" to url,
                "https_proxy" to url,
                "all_proxy" to url,
                "HTTP_PROXY" to url,
                "HTTPS_PROXY" to url,
                "ALL_PROXY" to url,
                "NO_PROXY" to "localhost,127.0.0.1,::1",
                "no_proxy" to "localhost,127.0.0.1,::1",
                "CLAUDE_CODE_PROXY_RESOLVES_HOSTS" to "true",
            ),
        )
    }

    fun close(id: String?) {
        if (!id.isNullOrBlank()) leases.remove(id)?.close()
    }

    private class LocalConnectProxy {
        private val random = ByteArray(32).also(SecureRandom()::nextBytes)
        val token = random.joinToString("") { "%02x".format(it) }
        private val server = ServerSocket()
        private val clients = ConcurrentHashMap.newKeySet<Socket>()
        private val workers = Executors.newCachedThreadPool { Thread(it, "amatch-claude-proxy").apply { isDaemon = true } }
        @Volatile private var closed = false
        val port: Int get() = server.localPort

        fun start() {
            server.reuseAddress = true
            server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 24)
            Thread({
                while (!closed) {
                    try {
                        val client = server.accept()
                        client.tcpNoDelay = true
                        clients.add(client)
                        workers.execute { handle(client) }
                    } catch (_: SocketException) {
                        if (!closed) close()
                    } catch (_: IOException) {
                        if (!closed) close()
                    }
                }
            }, "amatch-claude-proxy-accept").apply { isDaemon = true; start() }
        }

        private fun handle(client: Socket) {
            var upstream: Socket? = null
            try {
                client.soTimeout = 15_000
                val request = readHeaders(client.getInputStream()).toString(Charsets.ISO_8859_1)
                val parts = request.lineSequence().firstOrNull().orEmpty().trim().split(Regex("\\s+"))
                if (parts.size < 3 || !parts[0].equals("CONNECT", true)) {
                    respond(client, "HTTP/1.1 405 Method Not Allowed\r\nConnection: close\r\n\r\n")
                    return
                }
                val auth = request.lineSequence().drop(1)
                    .firstOrNull { it.substringBefore(':').equals("Proxy-Authorization", true) }
                    ?.substringAfter(':')?.trim().orEmpty()
                val expected = "Basic " + Base64.getEncoder()
                    .encodeToString(("amatch:$token").toByteArray(Charsets.UTF_8))
                if (!MessageDigest.isEqual(auth.toByteArray(), expected.toByteArray())) {
                    respond(client, "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=\"amatch Claude\"\r\nConnection: close\r\n\r\n")
                    return
                }

                val (host, port) = parseAuthority(parts[1])
                val addresses = InetAddress.getAllByName(host)
                var connected: Socket? = null
                var lastFailure: IOException? = null
                for (address in addresses) {
                    try {
                        connected = Socket().also {
                            it.tcpNoDelay = true
                            it.connect(InetSocketAddress(address, port), 15_000)
                        }
                        break
                    } catch (error: IOException) {
                        lastFailure = error
                    }
                }
                upstream = connected ?: throw (lastFailure ?: IOException("Não foi possível ligar ao destino."))
                client.soTimeout = 0
                upstream.soTimeout = 0
                respond(client, "HTTP/1.1 200 Connection Established\r\nProxy-Agent: amatch\r\n\r\n")
                relay(client, upstream)
            } catch (_: Exception) {
                if (!client.isClosed) runCatching {
                    respond(client, "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n")
                }
            } finally {
                runCatching { upstream?.close() }
                clients.remove(client)
                runCatching { client.close() }
            }
        }

        private fun readHeaders(input: java.io.InputStream): ByteArray {
            val output = ByteArrayOutputStream()
            val ending = byteArrayOf(13, 10, 13, 10)
            var matched = 0
            while (output.size() < 16 * 1024) {
                val value = input.read()
                if (value < 0) throw IOException("O cliente fechou os cabeçalhos CONNECT.")
                output.write(value)
                matched = if (value == ending[matched].toInt()) matched + 1
                    else if (value == ending[0].toInt()) 1 else 0
                if (matched == ending.size) return output.toByteArray()
            }
            throw IOException("Cabeçalhos CONNECT demasiado grandes.")
        }

        private fun parseAuthority(value: String): Pair<String, Int> {
            val host: String
            val portText: String
            if (value.startsWith("[")) {
                val end = value.indexOf(']')
                require(end > 1 && value.getOrNull(end + 1) == ':')
                host = value.substring(1, end)
                portText = value.substring(end + 2)
            } else {
                val colon = value.lastIndexOf(':')
                require(colon > 0)
                host = value.substring(0, colon)
                portText = value.substring(colon + 1)
            }
            val port = portText.toIntOrNull() ?: throw IOException("Porta CONNECT inválida.")
            require(host.isNotBlank() && port in 1..65535)
            return host to port
        }

        private fun respond(socket: Socket, text: String) {
            socket.getOutputStream().apply {
                write(text.toByteArray(Charsets.ISO_8859_1))
                flush()
            }
        }

        private fun relay(client: Socket, remote: Socket) {
            val completed = CountDownLatch(2)
            Thread({
                runCatching {
                    client.getInputStream().copyTo(remote.getOutputStream())
                    remote.shutdownOutput()
                }
                completed.countDown()
            }, "amatch-claude-proxy-up").apply { isDaemon = true; start() }
            Thread({
                runCatching {
                    remote.getInputStream().copyTo(client.getOutputStream())
                    client.shutdownOutput()
                }
                completed.countDown()
            }, "amatch-claude-proxy-down").apply { isDaemon = true; start() }
            completed.await()
        }

        fun close() {
            if (closed) return
            closed = true
            runCatching { server.close() }
            clients.toList().forEach { runCatching { it.close() } }
            workers.shutdownNow()
            runCatching { workers.awaitTermination(500, TimeUnit.MILLISECONDS) }
        }
    }
}

data class ClaudeRuntimeInstallResult(val version: String, val executable: File, val launcher: File)

/**
 * Installs Anthropic's official ARM64 musl package. npm's SHA-512 integrity is
 * verified before extraction; PT_INTERP is changed with patchelf; --version must
 * succeed before the new executable replaces the previous one.
 */
class ClaudeCodeAndroidInstaller(private val context: Context) {
    companion object {
        private const val NPM_METADATA =
            "https://registry.npmjs.org/%40anthropic-ai%2Fclaude-code-linux-arm64-musl/latest"
        private const val ALPINE_DIRECTORY =
            "https://dl-cdn.alpinelinux.org/alpine/latest-stable/main/aarch64/"
        private const val MAX_META = 2 * 1024 * 1024
        private const val MAX_NPM_PACKAGE = 320L * 1024L * 1024L
        private const val MAX_ALPINE_PACKAGE = 12L * 1024L * 1024L
        private const val MARKER = "# amatch_CLAUDE_ANDROID_RUNTIME"
    }

    private val runtimeRoot = File(context.filesDir, "claude-runtime")
    private val agentBin = File(context.filesDir, "agents/bin")
    private val claudeBinary = File(runtimeRoot, "claude")
    private val loaderFile = File(runtimeRoot, "loader/ld-musl-aarch64.so.1")
    private val libcFile = File(runtimeRoot, "loader/libc.musl-aarch64.so.1")
    private val versionFile = File(runtimeRoot, "version")
    private val launcherFile = File(agentBin, "claude")

    fun isInstalled(): Boolean =
        claudeBinary.isFile && claudeBinary.canExecute() &&
            loaderFile.isFile && loaderFile.canExecute() &&
            libcFile.isFile && libcFile.canRead() &&
            launcherFile.isFile && launcherFile.canExecute() &&
            toolchainBinariesAvailable() &&
            File(runtimeRoot, "termux/usr/bin/xdg-open").let { it.isFile && it.canExecute() } &&
            versionFile.isFile && runCatching { versionFile.readText().isNotBlank() }.getOrDefault(false)

    private fun toolchainBinariesAvailable(): Boolean {
        val bin = File(runtimeRoot, "termux/usr/bin")
        val required = listOf(
            "patchelf", "bash", "git", "ls", "find", "grep", "pkill",
            "rg", "curl", "npm", "node", "ssh", "make", "python", "pkg-config",
        )
        return required.all { name -> File(bin, name).let { it.isFile && it.canExecute() } }
    }

    fun installedVersion(): String? =
        versionFile.takeIf { it.isFile }?.let { runCatching { it.readText().trim() }.getOrNull() }

    suspend fun install(onProgress: (String) -> Unit = {}): ClaudeRuntimeInstallResult =
        withContext(Dispatchers.IO) {
            require(Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }) {
                "O runtime inicial do Claude Code suporta Android ARM64 (arm64-v8a)."
            }
            runtimeRoot.mkdirs()
            agentBin.mkdirs()
            if (launcherFile.exists() && !runCatching { launcherFile.readText().startsWith("#!/system/bin/sh\n$MARKER") }.getOrDefault(false)) {
                throw IOException("Já existe um executável 'claude' em files/agents/bin. Foi preservado; renomeia-o antes de instalar.")
            }

            val stage = File(runtimeRoot, ".install-${UUID.randomUUID()}")
            stage.mkdirs()
            try {
                onProgress("A consultar o pacote oficial Claude Code no npm…")
                val metadata = JSONObject(readText(NPM_METADATA, MAX_META))
                val version = metadata.optString("version")
                require(version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:[-+][A-Za-z0-9.-]+)?"))) {
                    "O registry npm devolveu uma versão inválida."
                }
                val dist = metadata.optJSONObject("dist") ?: throw IOException("O registry npm não forneceu metadados de distribuição.")
                val tarball = dist.optString("tarball")
                val integrity = dist.optString("integrity")
                requireOfficialNpmUrl(tarball)
                require(integrity.startsWith("sha512-")) { "O npm não forneceu integridade SHA-512 para o pacote." }

                val stagedLoader = File(stage, "ld-musl-aarch64.so.1")
                val stagedLibc = File(stage, "libc.musl-aarch64.so.1")
                if (loaderFile.isFile && isAarch64Elf(loaderFile)) {
                    loaderFile.copyTo(stagedLoader, overwrite = true)
                    (libcFile.takeIf { it.isFile && isAarch64Elf(it) } ?: loaderFile)
                        .copyTo(stagedLibc, overwrite = true)
                } else {
                    onProgress("A obter o carregador e a libc musl ARM64 do Alpine…")
                    val listing = readText(ALPINE_DIRECTORY, MAX_META)
                    val apkName = Regex("href=\"(musl-[0-9][^\"]*\\.apk)\"")
                        .findAll(listing).map { it.groupValues[1] }.lastOrNull()
                        ?: throw IOException("O índice Alpine não apresentou um pacote musl ARM64.")
                    val apk = File(stage, apkName)
                    download(ALPINE_DIRECTORY + apkName, apk, MAX_ALPINE_PACKAGE)
                    extractMuslLibraries(apk, stagedLoader, stagedLibc)
                }
                require(isAarch64Elf(stagedLoader)) { "O interpretador musl não é um ELF ARM64 válido." }
                require(isAarch64Elf(stagedLibc)) { "A libc musl não é um ELF ARM64 válido." }

                val patchRoot = File(runtimeRoot, "termux")
                val alias = "/data/data/" + context.packageName + "/files/cc"
                require(alias.length <= 31) { "O caminho privado do ambiente Termux excede o limite de compatibilidade." }
                val packageIndexResolver = TermuxPackageIndexResolver()
                val requiredPackages = listOf(
                    "patchelf" to "patchelf",
                    "bash" to "bash",
                    "git" to "git",
                    "coreutils" to "ls",
                    "findutils" to "find",
                    "grep" to "grep",
                    "procps" to "pkill",
                    "ripgrep" to "rg",
                    "curl" to "curl",
                    "nodejs" to "node",
                    "npm" to "npm",
                    "openssh" to "ssh",
                    "make" to "make",
                    "python" to "python",
                    "pkg-config" to "pkg-config",
                )
                for ((packageName, executableName) in requiredPackages) {
                    val executable = File(patchRoot, "usr/bin/" + executableName)
                    if (!executable.isFile || !executable.canExecute()) {
                        onProgress("A instalar " + packageName + " no ambiente privado do Claude…")
                        TermuxToolchainInstaller(rootPackage = packageName, prefixAlias = alias, indexResolver = packageIndexResolver).install(patchRoot)
                    }
                    require(executable.isFile && executable.canExecute()) {
                        "O pacote " + packageName + " não disponibilizou o executável " + executableName + "."
                    }
                }
                installAndroidUrlBridge(patchRoot)
                val patchelf = File(patchRoot, "usr/bin/patchelf")
                val termuxLibraryPath = File(patchRoot, "usr/lib").absolutePath
                val muslLibraryPath = loaderFile.parentFile!!.absolutePath
                val combinedLibraryPath = muslLibraryPath + ":" + termuxLibraryPath
                val toolEnvironment = mapOf(
                    "LD_LIBRARY_PATH" to combinedLibraryPath,
                    "PATH" to (File(patchRoot, "usr/bin").absolutePath + ":/system/bin:/system/xbin"),
                )

                onProgress("A descarregar o binário oficial e a verificar SHA-512…")
                val packageFile = File(stage, "claude-code.tgz")
                download(tarball, packageFile, MAX_NPM_PACKAGE)
                verifySha512(packageFile, integrity)
                val stagedClaude = File(stage, "claude")
                extractClaudeBinary(packageFile, stagedClaude)
                require(isAarch64Elf(stagedClaude)) { "O pacote npm não contém um executável ELF ARM64 válido." }

                onProgress("A corrigir o interpretador ELF e a testar Claude Code…")
                // PT_INTERP must reference the permanent app-private path, never the
                // temporary staging directory (which is deleted after installation).
                val loaderDir = loaderFile.parentFile ?: throw IOException("Diretório do carregador inválido.")
                loaderDir.mkdirs()
                val loaderTemp = File(loaderDir, "ld-musl-aarch64.so.1.new")
                stagedLoader.copyTo(loaderTemp, overwrite = true)
                loaderTemp.setExecutable(true, false)
                if (loaderFile.exists() && !loaderFile.delete()) throw IOException("Não foi possível substituir o carregador musl.")
                if (!loaderTemp.renameTo(loaderFile)) throw IOException("Não foi possível ativar o carregador musl.")

                val libcTemp = File(loaderDir, "libc.musl-aarch64.so.1.new")
                stagedLibc.copyTo(libcTemp, overwrite = true)
                if (libcFile.exists() && !libcFile.delete()) throw IOException("Não foi possível substituir a libc musl.")
                if (!libcTemp.renameTo(libcFile)) throw IOException("Não foi possível ativar a libc musl.")

                runProcess(
                    listOf(patchelf.absolutePath, "--set-interpreter", loaderFile.absolutePath, stagedClaude.absolutePath),
                    patchRoot,
                    30,
                    toolEnvironment,
                )
                val actualInterpreter = runProcess(
                    listOf(patchelf.absolutePath, "--print-interpreter", stagedClaude.absolutePath),
                    patchRoot,
                    15,
                    toolEnvironment,
                ).trim()
                require(actualInterpreter == loaderFile.absolutePath) { "O interpretador ELF não aponta para o carregador musl validado." }
                runProcess(
                    listOf(patchelf.absolutePath, "--set-rpath", muslLibraryPath, stagedClaude.absolutePath),
                    patchRoot,
                    30,
                    toolEnvironment,
                )
                stagedClaude.setExecutable(true, false)

                val certs = exportAndroidCertificates()
                val actualVersion = runProcess(
                    listOf(stagedClaude.absolutePath, "--version"), stage, 60,
                    mapOf(
                        "DISABLE_AUTOUPDATER" to "1",
                        "SSL_CERT_FILE" to certs.absolutePath,
                        "LD_LIBRARY_PATH" to combinedLibraryPath,
                        "PATH" to (File(patchRoot, "usr/bin").absolutePath + ":/system/bin:/system/xbin"),
                        "SHELL" to File(patchRoot, "usr/bin/bash").absolutePath,
                    ),
                )
                require(actualVersion.contains(version)) {
                    "O executável iniciou, mas a versão não corresponde ao pacote verificado: ${actualVersion.take(300)}"
                }
                val packageBin = File(patchRoot, "usr/bin")
                val validationEnvironment = mapOf(
                    "LD_LIBRARY_PATH" to combinedLibraryPath,
                    "PATH" to (packageBin.absolutePath + ":/system/bin:/system/xbin"),
                    "HOME" to File(context.filesDir, "home").absolutePath,
                    "SHELL" to File(packageBin, "bash").absolutePath,
                    "SSL_CERT_FILE" to certs.absolutePath,
                    "NODE_EXTRA_CA_CERTS" to certs.absolutePath,
                )
                val smokeChecks = listOf(
                    "bash" to listOf("--version"),
                    "git" to listOf("--version"),
                    "node" to listOf("--version"),
                    "npm" to listOf("--version"),
                    "rg" to listOf("--version"),
                    "curl" to listOf("--version"),
                    "python" to listOf("--version"),
                    "make" to listOf("--version"),
                )
                for ((binary, arguments) in smokeChecks) {
                    onProgress("A validar " + binary + " no ambiente Android…")
                    runProcess(
                        listOf(File(packageBin, binary).absolutePath) + arguments,
                        stage,
                        25,
                        validationEnvironment,
                    )
                }

                onProgress("A ativar a versão testada…")
                val binaryTemp = File(runtimeRoot, "claude.new")
                stagedClaude.copyTo(binaryTemp, overwrite = true)
                binaryTemp.setExecutable(true, false)
                val backup = File(runtimeRoot, "claude.previous")
                if (backup.exists()) backup.delete()
                if (claudeBinary.exists() && !claudeBinary.renameTo(backup)) {
                    binaryTemp.delete()
                    throw IOException("Não foi possível preservar a versão Claude Code anterior.")
                }
                if (!binaryTemp.renameTo(claudeBinary)) {
                    if (backup.exists()) backup.renameTo(claudeBinary)
                    throw IOException("Não foi possível ativar o novo executável Claude Code.")
                }
                writeLauncher()
                val versionTemp = File(runtimeRoot, "version.new")
                versionTemp.writeText(version)
                if (!versionTemp.renameTo(versionFile)) {
                    versionTemp.delete()
                    throw IOException("Não foi possível guardar a versão instalada.")
                }
                ClaudeRuntimeInstallResult(version, claudeBinary, launcherFile)
            } finally {
                stage.deleteRecursively()
            }
        }

    private fun installAndroidUrlBridge(patchRoot: File) {
        val bin = File(patchRoot, "usr/bin")
        val script = listOf(
            "#!/system/bin/sh",
            "# amatch_ANDROID_URL_BRIDGE",
            "url=\"\$1\"",
            "case \"\$url\" in http://*|https://*) ;; *) echo \"xdg-open: expected an HTTP(S) URL\" >&2; exit 2 ;; esac",
            "exec /system/bin/am start -a android.intent.action.VIEW -d \"\$url\"",
        ).joinToString("\n", postfix = "\n")
        for (name in listOf("xdg-open", "termux-open-url")) {
            val target = File(bin, name)
            if (target.exists() && !runCatching { target.readText().contains("# amatch_ANDROID_URL_BRIDGE") }.getOrDefault(false)) continue
            target.writeText(script)
            target.setExecutable(true, false)
        }
    }
    private fun writeLauncher() {
        val script = buildString {
            appendLine("#!/system/bin/sh")
            appendLine(MARKER)
            appendLine("RUNTIME=\"${claudeBinary.absolutePath}\"")
            appendLine("CERTS=\"${File(runtimeRoot, "certs.pem").absolutePath}\"")
            appendLine("PREFIX=\"${File(runtimeRoot, "termux/usr").absolutePath}\"")
            appendLine("MUSL_LIB=\"${File(runtimeRoot, "loader").absolutePath}\"")
            appendLine("unset LD_PRELOAD")
            appendLine("export PREFIX")
            appendLine("export TERMUX_PREFIX=\"\$PREFIX\"")
            appendLine("export PATH=\"\$HOME/.npm-global/bin:\$PREFIX/bin:/system/bin:/system/xbin:\$PATH\"")
            appendLine("export SHELL=\"\$PREFIX/bin/bash\"")
            appendLine("export npm_config_prefix=\"\$HOME/.npm-global\"")
            appendLine("export npm_config_cache=\"\$HOME/.npm\"")
            appendLine("export BROWSER=\"\$PREFIX/bin/xdg-open\"")
            appendLine("export NO_PROXY=\"localhost,127.0.0.1,::1\"")
            appendLine("export no_proxy=\"\$NO_PROXY\"")
            appendLine("export NODE_EXTRA_CA_CERTS=\"\$CERTS\"")
            appendLine("export CURL_CA_BUNDLE=\"\$CERTS\"")
            appendLine("export GIT_SSL_CAINFO=\"\$CERTS\"")
            appendLine("export REQUESTS_CA_BUNDLE=\"\$CERTS\"")
            appendLine("if [ -n \"\$LD_LIBRARY_PATH\" ]; then export LD_LIBRARY_PATH=\"\$MUSL_LIB:\$PREFIX/lib:\$LD_LIBRARY_PATH\"; else export LD_LIBRARY_PATH=\"\$MUSL_LIB:\$PREFIX/lib\"; fi")
            appendLine("export DISABLE_AUTOUPDATER=1")
            appendLine("export SSL_CERT_FILE=\"\$CERTS\"")
            appendLine("exec \"\$RUNTIME\" \"\$@\"")
        }
        val temporary = File(agentBin, "claude.new")
        temporary.writeText(script)
        temporary.setExecutable(true, false)
        if (launcherFile.exists() && !launcherFile.delete()) {
            temporary.delete()
            throw IOException("Não foi possível substituir o launcher Claude Code anterior.")
        }
        if (!temporary.renameTo(launcherFile)) {
            temporary.delete()
            throw IOException("Não foi possível ativar o launcher Claude Code.")
        }
    }

    private fun exportAndroidCertificates(): File {
        val manager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        manager.init(null as java.security.KeyStore?)
        val certs = manager.trustManagers.filterIsInstance<X509TrustManager>()
            .flatMap { it.acceptedIssuers.asList() }
            .distinctBy { it.subjectX500Principal.name + it.serialNumber.toString(16) }
        if (certs.isEmpty()) throw IOException("O Android não disponibilizou certificados TLS de confiança.")
        val target = File(runtimeRoot, "certs.pem")
        target.writeText(certs.joinToString("\n") { cert ->
            val encoded = Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(cert.encoded)
            "-----BEGIN CERTIFICATE-----\n$encoded\n-----END CERTIFICATE-----"
        } + "\n")
        return target
    }

    private fun readText(url: String, maxBytes: Int): String {
        val connection = openConnection(url)
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Pedido HTTP falhou ($code).")
            val out = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > maxBytes) throw IOException("Resposta HTTP excedeu o limite.")
                    out.write(buffer, 0, count)
                }
            }
            return out.toString(Charsets.UTF_8.name())
        } finally {
            connection.disconnect()
        }
    }

    private fun download(url: String, destination: File, maxBytes: Long) {
        destination.parentFile?.mkdirs()
        val connection = openConnection(url)
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Download HTTP falhou ($code).")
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
        } catch (error: Exception) {
            destination.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(url: String): java.net.HttpURLConnection {
        val connection = URL(url).openConnection() as? java.net.HttpURLConnection
            ?: throw IOException("Protocolo de download inválido.")
        connection.connectTimeout = 20_000
        connection.readTimeout = 90_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "AMATCH STUDIO CODE-ClaudeRuntime/1.0")
        return connection
    }

    private fun requireOfficialNpmUrl(value: String) {
        val url = URL(value)
        require(url.protocol == "https" && url.host.equals("registry.npmjs.org", true)) {
            "O registry npm devolveu um URL fora do domínio oficial."
        }
    }

    private fun verifySha512(file: File, integrity: String) {
        val expected = runCatching { Base64.getDecoder().decode(integrity.removePrefix("sha512-")) }
            .getOrElse { throw IOException("Integridade SHA-512 inválida no registry npm.") }
        val digest = MessageDigest.getInstance("SHA-512")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        if (!MessageDigest.isEqual(expected, digest.digest())) {
            file.delete()
            throw IOException("A verificação SHA-512 do pacote oficial Claude Code falhou.")
        }
    }

    private fun extractClaudeBinary(tarball: File, output: File) {
        var found = false
        GzipCompressorInputStream(tarball.inputStream().buffered()).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                var entry = tar.nextEntry
                while (entry != null) {
                    val name = entry.name.removePrefix("./").trimStart('/')
                    if (name == "package/claude") {
                        require(entry.isFile && !entry.isSymbolicLink) { "O binário package/claude não é um ficheiro regular." }
                        output.outputStream().buffered().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val count = tar.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > MAX_NPM_PACKAGE) throw IOException("Binário Claude Code excedeu o limite.")
                                out.write(buffer, 0, count)
                            }
                        }
                        found = true
                        break
                    }
                    entry = tar.nextEntry
                }
            }
        }
        if (!found || !output.isFile || output.length() == 0L) throw IOException("O pacote npm não contém package/claude.")
    }

    private fun extractMuslLibraries(apk: File, loaderOutput: File, libcOutput: File) {
        var loaderFound = false
        var libcFound = false
        GzipCompressorInputStream(apk.inputStream().buffered(), true).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                var entry = tar.nextEntry
                while (entry != null) {
                    val name = entry.name.removePrefix("./").trimStart('/')
                    val isMuslLoader = name == "lib/ld-musl-aarch64.so.1"
                    val isMuslLibc = name == "lib/libc.musl-aarch64.so.1"
                    if ((isMuslLoader || isMuslLibc) && entry.isFile &&
                        !entry.isSymbolicLink && !entry.isLink
                    ) {
                        val output = if (isMuslLoader) loaderOutput else libcOutput
                        output.outputStream().buffered().use { target ->
                            val buffer = ByteArray(16 * 1024)
                            var total = 0L
                            while (true) {
                                val count = tar.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > MAX_ALPINE_PACKAGE) throw IOException("Ficheiro musl excedeu o limite.")
                                target.write(buffer, 0, count)
                            }
                        }
                        if (isMuslLoader) loaderFound = true else libcFound = true
                    }
                    entry = tar.nextEntry
                }
            }
        }
        // Some Alpine builds expose the loader and libc as hard links. If the
        // archive only yielded one regular payload, keep both SONAME paths present.
        if (!loaderFound && libcFound) libcOutput.copyTo(loaderOutput, overwrite = true)
        if (!libcFound && loaderFound) loaderOutput.copyTo(libcOutput, overwrite = true)
        if (!loaderOutput.isFile || loaderOutput.length() == 0L ||
            !libcOutput.isFile || libcOutput.length() == 0L
        ) {
            throw IOException("O pacote Alpine não contém os dois ficheiros musl ARM64 necessários.")
        }
    }

    private fun isAarch64Elf(file: File): Boolean {
        if (!file.isFile || file.length() < 20) return false
        val header = ByteArray(20)
        file.inputStream().use { if (it.read(header) != header.size) return false }
        if (header[0] != 0x7f.toByte() || header[1] != 'E'.code.toByte() ||
            header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte() ||
            header[4] != 2.toByte() || header[5] != 1.toByte()
        ) return false
        val machine = (header[18].toInt() and 255) or ((header[19].toInt() and 255) shl 8)
        return machine == 183
    }

    private fun runProcess(
        command: List<String>,
        workingDirectory: File,
        timeoutSeconds: Long,
        extraEnvironment: Map<String, String> = emptyMap(),
    ): String {
        val builder = ProcessBuilder(command).directory(workingDirectory).redirectErrorStream(true)
        builder.environment().remove("LD_PRELOAD")
        builder.environment().putAll(extraEnvironment)
        val process = builder.start()
        val output = ByteArrayOutputStream()
        val reader = Thread({
            runCatching { process.inputStream.use { it.copyTo(output) } }
        }, "amatch-claude-installer-output").apply { isDaemon = true; start() }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroy()
            if (!process.waitFor(500, TimeUnit.MILLISECONDS)) process.destroyForcibly()
            reader.join(500)
            throw IOException("O comando ${command.firstOrNull()} excedeu o tempo limite.")
        }
        reader.join(1_000)
        val result = output.toString(Charsets.UTF_8.name())
        if (process.exitValue() != 0) {
            throw IOException("O comando ${command.firstOrNull()} falhou (código ${process.exitValue()}): ${result.take(2_000)}")
        }
        return result
    }
}
