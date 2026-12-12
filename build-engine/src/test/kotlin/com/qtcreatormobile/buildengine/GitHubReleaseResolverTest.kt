package com.qtcreatormobile.buildengine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GitHubReleaseResolverTest {

    private val fakeReleaseJson = """
        {
          "tag_name": "01-01-2022",
          "assets": [
            { "name": "openjdk-17-aarch64.tar.xz", "browser_download_url": "https://example.com/openjdk-17-aarch64.tar.xz" },
            { "name": "openjdk-17-armv7.tar.xz", "browser_download_url": "https://example.com/openjdk-17-armv7.tar.xz" }
          ]
        }
    """.trimIndent()

    @Test
    fun `resolves the asset url matching the requested name fragment`() {
        val resolver = GitHubReleaseResolver(TextFetcher { fakeReleaseJson })

        val url = resolver.resolveLatestAssetUrl("itsaky", "openjdk-17-android", "aarch64")

        assertEquals("https://example.com/openjdk-17-aarch64.tar.xz", url)
    }

    @Test
    fun `fails clearly when no asset matches`() {
        val resolver = GitHubReleaseResolver(TextFetcher { fakeReleaseJson })

        assertFailsWith<BuildEngineException> {
            resolver.resolveLatestAssetUrl("itsaky", "openjdk-17-android", "windows-x86_64")
        }
    }

    @Test
    fun `falls back to the next candidate fragment when the first has no match`() {
        val resolver = GitHubReleaseResolver(TextFetcher { fakeReleaseJson })

        val url = resolver.resolveLatestAssetUrlAny("itsaky", "openjdk-17-android", listOf("arm64", "armv7"))

        assertEquals("https://example.com/openjdk-17-armv7.tar.xz", url)
    }

    @Test
    fun `resolves an exact asset from a pinned release tag`() {
        var requestedUrl: String? = null
        val resolver = GitHubReleaseResolver(TextFetcher { url ->
            requestedUrl = url
            """
                { "tag_name": "v2.5.0", "assets": [
                    { "name": "kotlin-compiler-2.5.0.zip", "browser_download_url": "https://example.com/kotlin-compiler-2.5.0.zip" }
                ] }
            """.trimIndent()
        })

        val asset = resolver.resolveReleaseAssetUrl("JetBrains", "kotlin", "v2.5.0", "kotlin-compiler-2.5.0.zip")

        assertEquals("https://api.github.com/repos/JetBrains/kotlin/releases/tags/v2.5.0", requestedUrl)
        assertEquals("https://example.com/kotlin-compiler-2.5.0.zip", asset)
    }

    @Test
    fun `rejects an unsafe release tag before making a request`() {
        val resolver = GitHubReleaseResolver(TextFetcher { error("Unexpected network request") })
        assertFailsWith<IllegalArgumentException> {
            resolver.resolveReleaseAssetUrl("JetBrains", "kotlin", "../latest", "kotlin-compiler.zip")
        }
    }

    @Test
    fun `prefers the earlier candidate when several would match`() {
        val resolver = GitHubReleaseResolver(TextFetcher { fakeReleaseJson })

        val url = resolver.resolveLatestAssetUrlAny("itsaky", "openjdk-17-android", listOf("aarch64", "armv7"))

        assertEquals("https://example.com/openjdk-17-aarch64.tar.xz", url)
    }
}
