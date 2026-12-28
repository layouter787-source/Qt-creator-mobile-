package com.amatchstudio.code.buildengine

/** Conservative Termux APT resolver. Missing requirements stop installation. */
class TermuxPackageIndexResolver(
    private val textFetcher: TextFetcher = HttpTextFetcher(),
) {
    // A Claude runtime installation resolves several root packages from the same
    // repository. Keep one verified index snapshot per repository/ABI instead of
    // downloading and parsing the complete Packages file for every package.
    private val indexCache = mutableMapOf<String, Map<String, AptPackage>>()
    fun resolveDownloadUrl(repoBaseUrl: String, packageName: String, arch: String = DeviceAbi.current.termuxArch): String {
        val index = fetchIndex(repoBaseUrl, arch)
        val pkg = index[packageName]?.takeIf { supportsArchitecture(it, arch) }
            ?: throw BuildEngineException("Pacote '$packageName' para ABI '$arch' não encontrado no índice de $repoBaseUrl.")
        return "$repoBaseUrl/${pkg.filename}"
    }

    fun resolveDependencyClosure(repoBaseUrl: String, packageName: String, arch: String = DeviceAbi.current.termuxArch): DependencyClosure {
        val index = fetchIndex(repoBaseUrl, arch)
        val ordered = mutableListOf<AptPackage>()
        val visited = mutableSetOf<String>()
        val visiting = linkedSetOf<String>()
        val unresolved = linkedSetOf<String>()

        fun visit(name: String) {
            if (name in visited) return
            if (name in visiting) throw BuildEngineException("Ciclo de dependências APT: ${(visiting + name).joinToString(" -> ")}")
            val pkg = index[name]
            if (pkg == null || !supportsArchitecture(pkg, arch)) {
                unresolved += name
                return
            }

            visiting += name
            for (group in pkg.preDepends + pkg.dependencyGroups) {
                val candidate = group.firstOrNull { dependency ->
                    dependency.appliesTo(arch) && index[dependency.name]?.let { possible ->
                        supportsArchitecture(possible, arch) && satisfiesVersion(possible, dependency)
                    } == true
                }
                if (candidate == null) {
                    val applicable = group.filter { it.appliesTo(arch) }
                    unresolved += applicable.joinToString(" | ") { it.describe() }
                        .ifBlank { group.joinToString(" | ") { it.describe() } }
                } else {
                    visit(candidate.name)
                }
            }
            visiting -= name
            visited += name
            ordered += pkg
        }

        visit(packageName)
        if (unresolved.isEmpty()) {
            val selected = ordered.associateBy { it.name }
            for (pkg in ordered) for (group in pkg.conflicts) {
                val conflict = group.firstOrNull { dep ->
                    dep.appliesTo(arch) && selected[dep.name]?.let { other ->
                        other.name != pkg.name && satisfiesVersion(other, dep)
                    } == true
                }
                if (conflict != null) throw BuildEngineException("Conflito APT: '${pkg.name}' conflita com '${conflict.describe()}'.")
            }
        }

        return DependencyClosure(
            packages = ordered.map { pkg ->
                ResolvedPackage(
                    name = pkg.name,
                    downloadUrl = "$repoBaseUrl/${pkg.filename}",
                    sha256 = pkg.sha256,
                    size = pkg.size,
                    version = pkg.version,
                    architecture = pkg.architecture ?: arch,
                )
            },
            unresolved = unresolved,
        )
    }

    private fun satisfiesVersion(pkg: AptPackage, dependency: AptDependency): Boolean {
        val op = dependency.versionOperator ?: return true
        val required = dependency.version ?: return false
        val actual = pkg.version ?: return false
        val order = DebianVersionComparator.compare(actual, required)
        return when (op) {
            "<<" -> order < 0
            "<=" -> order <= 0
            "=" -> order == 0
            ">=" -> order >= 0
            ">>" -> order > 0
            else -> false
        }
    }

    private fun supportsArchitecture(pkg: AptPackage, requested: String): Boolean {
        val actual = pkg.architecture ?: return true
        return actual.equals("all", true) || normalizeArchitecture(actual) == normalizeArchitecture(requested)
    }

    private fun normalizeArchitecture(value: String) = when (value.lowercase()) {
        "arm64" -> "aarch64"
        else -> value.lowercase()
    }

    @Synchronized
    private fun fetchIndex(repoBaseUrl: String, arch: String): Map<String, AptPackage> {
        val normalizedArch = normalizeArchitecture(arch)
        require(normalizedArch in setOf("aarch64", "arm", "x86_64")) { "ABI APT não suportada: '$arch'." }
        val cacheKey = "$repoBaseUrl|$normalizedArch"
        indexCache[cacheKey]?.let { return it }
        val index = AptIndexParser.parse(textFetcher.fetch("$repoBaseUrl/dists/stable/main/binary-$normalizedArch/Packages"))
        if (index.isEmpty()) throw BuildEngineException("O índice APT de '$normalizedArch' veio vazio ou inválido.")
        indexCache[cacheKey] = index
        return index
    }
}
