package com.amatchstudio.code.ai

import androidx.compose.ui.geometry.Offset
import java.io.File
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSkillsAndBrowserTest {
    @Test
    fun `every skill in the app can be read and names files that exist`() {
        val folders = File("src/main/assets/skills").listFiles()!!.sorted()
        assertTrue(folders.size >= 30)
        folders.forEach { folder ->
            val skill = AgentSkillStore.parse(File(folder, "SKILL.md").readText(), folder.name, null)!!
            assertEquals(folder.name, skill.name)
            assertTrue(skill.name, skill.description.length in 20..1_100 && '\n' !in skill.description)
            assertTrue(skill.name, skill.builtIn && skill.instructions.length > 300)
        }
        val external = folders.filter { File(it, "LICENSE.txt").isFile }
        assertTrue("as de terceiros levam a licença", external.size >= 20)
    }

    @Test
    fun `the browser keeps out of the home network`() {
        fun check(address: String, ip: String) = AgentBrowser.allowed(address) { listOf(InetAddress.getByName(ip)) }
        assertTrue(check("https://kotlinlang.org/docs", "104.16.1.1"))
        assertTrue(check("http://localhost:8080", "127.0.0.1"))
        assertFalse(check("http://router.local", "192.168.1.1"))
        assertFalse(check("http://x.pt", "10.0.0.5"))
        assertFalse(check("http://x.pt", "169.254.169.254"))
        assertFalse(check("file:///data/data", "104.16.1.1"))
        assertFalse(check("intent://x", "104.16.1.1"))
        assertFalse(AgentBrowser.allowed("https://misto.pt") { listOf(InetAddress.getByName("104.16.1.1"), InetAddress.getByName("127.0.0.1")) })
    }

    @Test
    fun `a downloaded file cannot choose its folder`() {
        assertEquals("passwd", AgentBrowser.fileName("attachment; filename=\"../../etc/passwd\"", "https://a.pt/x"))
        assertEquals("guia final.pdf", AgentBrowser.fileName(null, "https://a.pt/docs/guia%20final.pdf?x=1"))
        assertEquals("relatório.pdf", AgentBrowser.fileName("attachment; filename*=UTF-8''relat%C3%B3rio.pdf", "https://a.pt/"))
        assertEquals("ficheiro", AgentBrowser.fileName(null, "https://a.pt/"))
    }

    @Test
    fun `a wavy line never goes beyond its values`() {
        val points = listOf(0f, 40f, 38f, 90f, 90f, 10f, 12f).mapIndexed { index, y -> Offset(index * 50f, y) }
        val slope = waveSlopes(points)
        for (i in 0 until points.lastIndex) for (step in 0..20) {
            val t = step / 20f; val a = points[i]; val b = points[i + 1]; val third = (b.x - a.x) / 3
            val y = (1 - t) * (1 - t) * (1 - t) * a.y + 3 * (1 - t) * (1 - t) * t * (a.y + slope[i] * third) + 3 * (1 - t) * t * t * (b.y - slope[i + 1] * third) + t * t * t * b.y
            assertTrue("$i $t $y", y in minOf(a.y, b.y) - 0.01f..maxOf(a.y, b.y) + 0.01f)
        }
    }

    @Test
    fun `a search engine asking for proof is not taken for results`() {
        assertTrue(AgentBrowser.refused("Unfortunately, bots use DuckDuckGo too.\nPlease complete the following challenge"))
        assertFalse(AgentBrowser.refused("[4] ligação \"Kotlin Programming Language\"\nModern programming language"))
    }
}
