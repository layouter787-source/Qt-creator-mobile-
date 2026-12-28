package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Constantes reais do layout de instalacao do Termux, usadas para o patch de prefixo. */
object TermuxConstants {
    const val PREFIX = "/data/data/com.termux/files/usr"
    const val REPO_BASE_URL = "https://packages.termux.dev/apt/termux-main"
}

/**
 * Cria (ou substitui) o link simbolico curto que faz o caminho gravado nos
 * binarios ([TermuxToolchainInstaller.prefixAlias]) apontar para a pasta real
 * onde o `usr` do Termux foi extraido.
 */
object PrefixAliasLinker {
    fun link(alias: File, target: File) {
        alias.parentFile?.mkdirs()
        // Se ja houver um link (de uma instalacao anterior), remove so o link, nao o alvo.
        Files.deleteIfExists(alias.toPath())
        Files.createSymbolicLink(alias.toPath(), target.toPath())
    }
}

/**
 * [ToolchainInstaller] real para C/C++: resolve a arvore de dependencias
 * COMPLETA do `clang` no repositorio do Termux (nao so o pacote `clang` -
 * ele depende de `libllvm`, `libc++`, etc.), baixa e extrai cada `.deb`, corrige
 * links simbolicos e o prefixo `/data/data/com.termux/files/usr` gravado nos
 * binarios/bibliotecas.
 *
 * O prefixo e trocado no proprio arquivo por um caminho de EXATAMENTE o mesmo
 * tamanho (ver [ElfPrefixPatcher]), entao o caminho novo precisa ter no maximo
 * 31 caracteres. O caminho real do app no aparelho tem ~60, por isso se usa um
 * ALIAS curto ([prefixAlias], ex.: `/data/data/com.amatch/files/usr`) que e um link
 * simbolico para a pasta real. Isso exige um nome de pacote (applicationId)
 * curto, de ate 10 caracteres.
 *
 * @param prefixAlias caminho que sera gravado nos binarios. Se nulo, usa o proprio
 *   `<installRootDir>/usr` (so funciona se esse caminho for curto o bastante - tipico de testes).
 * @param linkAlias quando true e [prefixAlias] foi informado, cria o link simbolico
 *   alias -> `<installRootDir>/usr`.
 */
class TermuxToolchainInstaller(
    private val rootPackage: String = "clang",
    private val repoBaseUrl: String = TermuxConstants.REPO_BASE_URL,
    private val indexResolver: TermuxPackageIndexResolver = TermuxPackageIndexResolver(),
    private val downloader: Downloader = HttpDownloader(),
    private val prefixAlias: String? = null,
    private val linkAlias: Boolean = true,
    private val progressListener: DownloadProgressListener = DownloadProgressListener {},
    private val stageListener: ToolchainStageListener = ToolchainStageListener {},
) : ToolchainInstaller {
    private companion object {
        const val PARALLEL_DOWNLOADS = 3
    }

    override fun install(installRootDir: File) {
        val usrDir = File(installRootDir, "usr")
        val patchPrefix = prefixAlias ?: usrDir.absolutePath

        // Valida ANTES de baixar qualquer coisa: falhar depois de centenas de MB seria um desperdicio.
        requirePrefixFits(patchPrefix)

        // O instalador precisa funcionar sozinho, sem depender de quem o chamou ter criado a
        // pasta (os .deb sao baixados para dentro dela antes de qualquer extracao).
        installRootDir.mkdirs()

        var currentStage = ToolchainStage.DOWNLOADING
        stageListener.onStageChanged(currentStage)
        val closure = indexResolver.resolveDependencyClosure(repoBaseUrl, rootPackage)
        if (closure.unresolved.isNotEmpty()) {
            throw BuildEngineException(
                "Não foi possível resolver todas as dependências de '$rootPackage' para a ABI Android: " +
                    closure.unresolved.sorted().joinToString(", ") +
                    ". A instalação foi interrompida antes de descarregar ou ativar pacotes."
            )
        }
        if (closure.packages.isEmpty()) throw BuildEngineException("O índice APT não devolveu pacotes para '$rootPackage'.")

        // Alvos absolutos de links simbolicos apontam para o diretorio REAL (qualquer tamanho serve).
        val symlinkRewrite = TermuxConstants.PREFIX to usrDir.absolutePath

        val completedPackages = File(installRootDir, ".completed-packages").apply { mkdirs() }
        // Existe entre a primeira extração e o fim da correção do prefixo: se a app for encerrada a
        // meio, a execução seguinte sabe que ainda tem de corrigir os binários.
        val patchPending = File(installRootDir, ".patch-pending")
        val pending = closure.packages.filterNot { isCompleted(completedPackages, it) }
        if (pending.isNotEmpty()) {
            val progress = AggregateProgress(closure.packages, pending, progressListener)
            val downloads = Executors.newFixedThreadPool(PARALLEL_DOWNLOADS)
            try {
                val files = pending.map { pkg ->
                    val file = File(installRootDir, "download-${pkg.name}.deb")
                    downloads.submit<File> {
                        downloader.download(pkg.downloadUrl, file) { progress.update(pkg, it) }
                        file
                    }
                }
                pending.zip(files).forEach { (pkg, future) ->
                    if (!future.isDone && currentStage != ToolchainStage.DOWNLOADING) {
                        currentStage = ToolchainStage.DOWNLOADING
                        stageListener.onStageChanged(currentStage)
                    }
                    val debFile = try {
                        future.get()
                    } catch (failure: ExecutionException) {
                        throw failure.cause ?: failure
                    }
                    if (currentStage != ToolchainStage.EXTRACTING) {
                        currentStage = ToolchainStage.EXTRACTING
                        stageListener.onStageChanged(currentStage)
                    }
                    verifyPackage(debFile, pkg.size, pkg.sha256)
                    patchPending.writeText("")
                    DebPackageExtractor.extract(debFile, installRootDir, symlinkPrefixRewrite = symlinkRewrite)
                    marker(completedPackages, pkg).writeText(identity(pkg))
                    debFile.delete()
                    File(debFile.parentFile, debFile.name + ".source").delete()
                    progress.complete(pkg)
                }
            } finally {
                downloads.shutdownNow()
                // Nenhuma transferência pode continuar a escrever nesta pasta depois de sairmos.
                downloads.awaitTermination(90, TimeUnit.SECONDS)
            }
        }

        if (prefixAlias != null && linkAlias) {
            PrefixAliasLinker.link(File(prefixAlias), usrDir)
        }

        if (pending.isEmpty() && !patchPending.exists()) return
        if (currentStage != ToolchainStage.EXTRACTING) stageListener.onStageChanged(ToolchainStage.EXTRACTING)
        patchAllBinaries(installRootDir, patchPrefix)
        patchPending.delete()
    }

    private fun identity(pkg: ResolvedPackage): String = listOf(
        pkg.name,
        pkg.version.orEmpty(),
        pkg.architecture.orEmpty(),
        pkg.sha256.orEmpty(),
        pkg.size?.toString().orEmpty(),
        pkg.downloadUrl,
    ).joinToString("\n")

    private fun marker(folder: File, pkg: ResolvedPackage): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(identity(pkg).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(folder, "${pkg.name}-${hash.take(20)}.complete")
    }

    private fun isCompleted(folder: File, pkg: ResolvedPackage): Boolean {
        val marker = marker(folder, pkg)
        return marker.isFile && runCatching { marker.readText() == identity(pkg) }.getOrDefault(false)
    }

    /** Soma as transferências paralelas, cada pacote com o peso do seu tamanho real. */
    private inner class AggregateProgress(
        packages: List<ResolvedPackage>,
        pending: List<ResolvedPackage>,
        private val listener: DownloadProgressListener,
    ) {
        private val weights = packages.zip(packageWeights(packages)).toMap()
        private val total = weights.values.sum()
        private val done = HashMap(weights.mapValues { (pkg, weight) -> if (pkg in pending) 0L else weight })

        fun update(pkg: ResolvedPackage, progress: DownloadProgress) {
            val weight = weights.getValue(pkg)
            report(pkg, if (pkg.size != null && pkg.size > 0) progress.bytesDownloaded.coerceIn(0L, weight)
                else (weight * progress.fraction.coerceIn(0f, 1f)).toLong())
        }

        fun complete(pkg: ResolvedPackage) = report(pkg, weights.getValue(pkg))

        @Synchronized
        private fun report(pkg: ResolvedPackage, value: Long) {
            done[pkg] = maxOf(value, done.getValue(pkg))
            listener.onProgress(DownloadProgress(done.values.sum(), total))
        }
    }

    private fun packageWeights(packages: List<ResolvedPackage>): List<Long> {
        val knownSizes = packages.mapNotNull { it.size?.takeIf { size -> size > 0 } }
        val fallback = if (knownSizes.isEmpty()) {
            1L
        } else {
            (knownSizes.sum() / knownSizes.size).coerceAtLeast(1L)
        }
        return packages.map { it.size?.takeIf { size -> size > 0 } ?: fallback }
    }

    private fun requirePrefixFits(patchPrefix: String) {
        if (patchPrefix.length > TermuxConstants.PREFIX.length) {
            throw BuildEngineException(
                "O caminho de instalacao ('$patchPrefix', ${patchPrefix.length} caracteres) nao cabe no espaco do " +
                    "prefixo do Termux (${TermuxConstants.PREFIX.length} caracteres) - o patch de binario so e seguro " +
                    "se o caminho novo couber. Use um nome de pacote (applicationId) curto, de ate 10 caracteres, " +
                    "e instale em /data/data/<pacote>/files/usr."
            )
        }
    }

    /** O prefixo pode aparecer em binarios, bibliotecas e arquivos de configuracao do clang. */
    private fun patchAllBinaries(installRootDir: File, patchPrefix: String) {
        listOf("usr/bin", "usr/lib", "usr/libexec", "usr/etc")
            .map { File(installRootDir, it) }
            .filter { it.exists() }
            .flatMap { it.walkTopDown().filter { f -> f.isFile && !Files.isSymbolicLink(f.toPath()) } }
            .forEach { file -> ElfPrefixPatcher.patch(file, TermuxConstants.PREFIX, patchPrefix) }
    }

    private fun verifyPackage(file: File, expectedSize: Long?, expectedSha256: String?) {
        if (expectedSize != null && file.length() != expectedSize) {
            val actualSize = file.length()
            file.delete()
            File(file.parentFile, file.name + ".source").delete()
            throw BuildEngineException("O download de ${file.name} veio incompleto ($actualSize de $expectedSize bytes). Toque em Tentar novamente.")
        }
        if (expectedSha256 != null) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                file.delete()
                File(file.parentFile, file.name + ".source").delete()
                throw BuildEngineException("A verificação SHA-256 falhou para ${file.name}; o arquivo será baixado novamente ao tentar de novo.")
            }
        }
    }

}
