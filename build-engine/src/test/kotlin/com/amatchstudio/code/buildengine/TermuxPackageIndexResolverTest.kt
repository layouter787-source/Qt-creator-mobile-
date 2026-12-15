package com.amatchstudio.code.buildengine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TermuxPackageIndexResolverTest {

    // Formato real do arquivo Packages de um repositorio apt (Termux inclusive), com Depends.
    private val fakePackagesIndex = """
        Package: bash
        Version: 5.2.21
        Filename: pool/main/b/bash/bash_5.2.21_aarch64.deb

        Package: libc++
        Version: 21.1.8
        Filename: pool/main/libc/libc++/libc++_21.1.8_aarch64.deb

        Package: libllvm
        Version: 21.1.8-3
        Depends: libc++
        Filename: pool/main/libl/libllvm/libllvm_21.1.8-3_aarch64.deb

        Package: clang
        Version: 21.1.8-3
        Depends: libllvm (= 21.1.8-3), libc++, libandroid-glob | libandroid-support
        Filename: pool/main/c/clang/clang_21.1.8-3_aarch64.deb
    """.trimIndent()

    private fun resolver() = TermuxPackageIndexResolver(TextFetcher { fakePackagesIndex })

    @Test
    fun `resolves the download url from the package's Filename field`() {
        val url = resolver().resolveDownloadUrl("https://packages.termux.dev/apt/termux-main", "clang")

        assertEquals(
            "https://packages.termux.dev/apt/termux-main/pool/main/c/clang/clang_21.1.8-3_aarch64.deb",
            url,
        )
    }

    @Test
    fun `fails clearly when the package is not in the index`() {
        assertFailsWith<BuildEngineException> {
            resolver().resolveDownloadUrl("https://packages.termux.dev/apt/termux-main", "nonexistent-package")
        }
    }

    @Test
    fun `resolves the full dependency closure with dependencies before dependents`() {
        val closure = resolver().resolveDependencyClosure("https://packages.termux.dev/apt/termux-main", "clang")

        val names = closure.packages.map { it.name }
        assertTrue(names.indexOf("libc++") < names.indexOf("libllvm"))
        assertTrue(names.indexOf("libllvm") < names.indexOf("clang"))
        assertEquals(listOf("libc++", "libllvm", "clang"), names)
    }

    @Test
    fun `reports an unresolved alternative dependency that is not in the index`() {
        val closure = resolver().resolveDependencyClosure("https://packages.termux.dev/apt/termux-main", "clang")

        // Nem libandroid-glob nem libandroid-support estao no indice de teste.
        assertTrue(closure.unresolved.any { it.contains("libandroid-glob") })
    }

    @Test
    fun `dependency closure urls point to the right filenames`() {
        val closure = resolver().resolveDependencyClosure("https://packages.termux.dev/apt/termux-main", "libllvm")

        val libcxx = closure.packages.first { it.name == "libc++" }
        assertEquals(
            "https://packages.termux.dev/apt/termux-main/pool/main/libc/libc++/libc++_21.1.8_aarch64.deb",
            libcxx.downloadUrl,
        )
    }
    @Test
    fun `parses folded Depends and preserves version constraints`() {
        val parsed = AptIndexParser.parse(
            """
                Package: app
                Version: 1.0
                Architecture: aarch64
                Filename: pool/app.deb
                Depends: libfoo (>= 1.2),
                 libbar | libbaz
            """.trimIndent()
        )
        val groups = parsed.getValue("app").dependencyGroups
        assertEquals(listOf("libfoo"), groups[0].map { it.name })
        assertEquals(">=", groups[0].single().versionOperator)
        assertEquals("1.2", groups[0].single().version)
        assertEquals(listOf("libbar", "libbaz"), groups[1].map { it.name })
    }

    @Test
    fun `parses Termux package names containing underscores in relation fields`() {
        val index = """
            Package: clang
            Version: 1.0
            Architecture: aarch64
            Depends: libc++
            Filename: pool/clang.deb

            Package: libc++
            Version: 1.0
            Architecture: aarch64
            Filename: pool/libcxx.deb

            Package: qemu-system-x86-64-headless
            Version: 1.0
            Architecture: aarch64
            Conflicts: qemu-system-x86_64-headless
            Filename: pool/qemu.deb
        """.trimIndent()

        val parsed = AptIndexParser.parse(index)
        val conflict = parsed.getValue("qemu-system-x86-64-headless").conflicts.single().single()
        assertEquals("qemu-system-x86_64-headless", conflict.name)

        val closure = TermuxPackageIndexResolver(TextFetcher { index })
            .resolveDependencyClosure("https://repo.test", "clang")
        assertEquals(listOf("libc++", "clang"), closure.packages.map { it.name })
        assertTrue(closure.unresolved.isEmpty())
    }

    @Test
    fun `compares Debian epochs revisions and tilde prereleases`() {
        assertTrue(DebianVersionComparator.compare("1.0~rc1", "1.0") < 0)
        assertTrue(DebianVersionComparator.compare("2:1.0-1", "1:99.0-1") > 0)
        assertEquals(0, DebianVersionComparator.compare("1.2-3", "1.2-3"))
        assertTrue(DebianVersionComparator.compare("1.2-10", "1.2-2") > 0)
    }

    @Test
    fun `does not choose a dependency below its declared minimum version`() {
        val index = """
            Package: libfoo
            Version: 1.2
            Architecture: aarch64
            Filename: pool/libfoo.deb

            Package: app
            Version: 1.0
            Architecture: aarch64
            Depends: libfoo (>= 1.3)
            Filename: pool/app.deb
        """.trimIndent()
        val closure = TermuxPackageIndexResolver(TextFetcher { index })
            .resolveDependencyClosure("https://repo.test", "app")
        assertTrue(closure.unresolved.any { it.contains("libfoo (>= 1.3)") })
    }

    @Test
    fun `chooses an alternative compatible with the requested architecture`() {
        val index = """
            Package: libwrong
            Version: 1.0
            Architecture: arm
            Filename: pool/libwrong.deb

            Package: libright
            Version: 1.0
            Architecture: aarch64
            Filename: pool/libright.deb

            Package: app
            Version: 1.0
            Architecture: aarch64
            Depends: libwrong | libright
            Filename: pool/app.deb
        """.trimIndent()
        val closure = TermuxPackageIndexResolver(TextFetcher { index })
            .resolveDependencyClosure("https://repo.test", "app")
        assertTrue(closure.unresolved.isEmpty())
        assertEquals(listOf("libright", "app"), closure.packages.map { it.name })
    }

    @Test
    fun `fails on cyclic package dependencies`() {
        val index = """
            Package: a
            Version: 1.0
            Depends: b
            Filename: pool/a.deb

            Package: b
            Version: 1.0
            Depends: a
            Filename: pool/b.deb
        """.trimIndent()
        val resolver = TermuxPackageIndexResolver(TextFetcher { index })
        assertFailsWith<BuildEngineException> { resolver.resolveDependencyClosure("https://repo.test", "a") }
    }

}
