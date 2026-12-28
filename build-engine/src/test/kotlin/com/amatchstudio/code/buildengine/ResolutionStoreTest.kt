package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ResolutionStoreTest {
    private val root = Files.createTempDirectory("resolution-store").toFile()
    private val library = File(root, "lib.aar").apply { writeText("aar") }
    private val result = MavenResolutionResult(
        listOf(MavenResolvedArtifact(MavenCoordinate("a.b", "lib", "1.0"), "aar", library, 0, null, "compile")),
        listOf(MavenVersionConflict("a.b", "lib", "1.0", "0.9")),
        mapOf("a.b:lib" to "1.0"),
    )

    @Test
    fun `restores the same result and the archive hash`() {
        val store = ResolutionStore(File(root, "store"))
        assertNull(store.load("key"))
        store.save("key", result)
        val loaded = store.load("key")!!
        assertEquals(result, loaded.result)
        assertEquals(sha256Of(library), loaded.hashes[library])
    }

    @Test
    fun `resolves again when a file is gone or changed`() {
        val store = ResolutionStore(File(root, "store"))
        store.save("key", result)
        library.writeText("another archive")
        assertNull(store.load("key"))
        library.delete()
        assertNull(store.load("key"))
    }
}
