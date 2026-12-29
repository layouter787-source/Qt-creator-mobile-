package com.amatchstudio.code.ai

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import com.amatchstudio.code.iui.MarkdownStream
import com.amatchstudio.code.iui.MdBlock
import com.amatchstudio.code.iui.QdlHost
import com.amatchstudio.code.iui.QdlSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uma resposta inteira, da forma como o modelo a escreve até ao que o ecrã recebe. */
class ResponseCompositionTest {
    private val answer = """
        ## O JNI

        Liga o **Kotlin** ao C++ em `app/Main.kt:12`.

        ```mermaid
        graph TD
        A[Kotlin] --> B[C++]
        ```

        <qtui>
        {@state n = 2}
        <slider min=1 max=9 value={n} onChange={n = ${'$'}value}/>
        <chart kind="column" series={["a", "b"]} data={[{label: "x", values: [n, 4]}]}/>
        <button onClick={submit("Medir", {Vezes: n})}>Medir</button>
        </qtui>

        | a | b |
        |---|---|
        | 1 | 2 |

        Fim ${'$'}x^2${'$'}.
    """.trimIndent()

    private val turns = mutableListOf<String>()
    private val host = object : QdlHost {
        override fun issueNewTurn(text: String) { turns += text }
        override fun copy(text: String) = Unit
        override fun insert(text: String) = Unit
        override fun openUrl(url: String) = Unit
    }

    @Test
    fun `text and interfaces keep the order they were written in`() {
        val segments = AiUiPayloadParser.segments(answer)
        assertEquals(2, segments.size)
        assertEquals(listOf("Heading", "Paragraph", "Code"), MarkdownStream().update(segments[0].text, true).map { it::class.simpleName })
        assertEquals(listOf("Table", "Paragraph"), MarkdownStream().update(segments[1].text, true).map { it::class.simpleName })
        assertTrue(AiUiPayloadParser.problems(answer).isEmpty())
    }

    @Test
    fun `an answer arriving letter by letter never shows its protocol and keeps what was touched`() {
        val session = QdlSession(host)
        var moved = false
        for (end in 1..answer.length) {
            val segments = AiUiPayloadParser.segments(answer.substring(0, end))
            segments.forEach { segment ->
                MarkdownStream().update(segment.text, false).filterIsInstance<MdBlock.Paragraph>().forEach { assertTrue(it.text, "qtui" !in it.text && "@state" !in it.text && "|" !in it.text) }
            }
            val block = segments.firstOrNull { it.qdlContent.isNotEmpty() }?.qdlContent?.single() ?: continue
            session.update(block.source, block.complete)
            val slider = session.resolve().nodes.firstOrNull { it.type == "slider" } ?: continue
            if (!moved) { session.dispatch(slider.handlers.getValue("onChange"), 7.0); moved = true }
        }
        val nodes = session.resolve().nodes
        assertEquals(7.0, nodes.first { it.type == "slider" }.props["value"])
        session.dispatch(nodes.first { it.type == "button" }.handlers.getValue("onClick"), null)
        assertEquals(listOf("Medir\n- Vezes: 7"), turns)
    }

    @Test
    fun `a block wrapped in a code fence is still an interface`() {
        val segments = AiUiPayloadParser.segments("Vê:\n```xml\n<qtui><text>olá</text></qtui>\n```\nFim")
        assertEquals(listOf("Vê:", "Fim"), segments.map { it.text })
        assertEquals("<text>olá</text>", segments[0].qdlContent.single().source)
    }

    @Test
    fun `a broken block is noticed and only a better one replaces it`() {
        val broken = "Antes\n<qtui><metric label=\"a\" value={1 +}/></qtui>\nDepois"
        assertEquals(1, AiUiPayloadParser.problems(broken).size)
        assertEquals("Antes\n<qtui><metric label=\"a\" value={1 + 1}/></qtui>\nDepois", AiUiPayloadParser.repaired(broken, "Aqui:\n<qtui><metric label=\"a\" value={1 + 1}/></qtui>"))
        assertNull(AiUiPayloadParser.repaired(broken, "não consigo"))
        assertNull(AiUiPayloadParser.repaired(broken, broken))
    }

    @Test
    fun `a copied answer has no protocol in it`() {
        val plain = AiUiPayloadParser.plain(answer, "{\"0\":{\"n\":5}}")
        assertTrue(plain, "qtui" !in plain && "{@state" !in plain && "- x: 5, 4" in plain && plain.endsWith("Fim ${'$'}x^2${'$'}."))
    }

    private fun inline(text: String, formulas: MutableList<String> = mutableListOf()): AnnotatedString =
        InlineMarkdown(Color.Blue, Color.Gray, FileLinks({ it.startsWith("app/") }, {}), formulas).read(text)

    @Test
    fun `formatting inside a line`() {
        val formulas = mutableListOf<String>()
        assertEquals("a b c d", inline("**a** *b* `c` ~~d~~").text)
        assertEquals("2 * 3 * 4 e nome_de_coisa e *x", inline("2 * 3 * 4 e nome_de_coisa e \\*x").text)
        assertEquals("Custa $5 ou $6, com \$HOME e \$PATH", inline("Custa $5 ou $6, com \$HOME e \$PATH", formulas).text)
        assertTrue(formulas.isEmpty())
        inline("Se \$x^2\$ e \\(y\\).", formulas)
        assertEquals(listOf("x^2", "y"), formulas)
    }

    @Test
    fun `project files and addresses become links and nothing else does`() {
        fun links(text: String) = inline(text).let { it.getLinkAnnotations(0, it.length).map { link -> link.item } }
        assertEquals(1, links("Vê `app/Main.kt:12`").size)
        assertEquals(0, links("Vê `outro/Main.kt` e `val x = 1`").size)
        assertEquals("https://a.pt/x", (links("[a](https://a.pt/x)").single() as LinkAnnotation.Url).url)
        assertEquals("https://a.pt/x", (links("Em https://a.pt/x.").single() as LinkAnnotation.Url).url)
        assertEquals(0, links("[a](javascript:alert)").size)
        assertEquals(listOf(12, 12, null), listOf("a.kt:12", "a.kt:12-20", "a.kt").map(AgentTools::lineIn))
    }

    @Test
    fun `chart measures are read from lists or names and gaps stay gaps`() {
        val byList = SeriesData.of(listOf(mapOf("label" to "x", "values" to listOf(1.0, -2.0))), listOf("a", "b"), 10)
        assertEquals(listOf("x" to listOf<Double?>(1.0, -2.0)), byList.rows)
        assertEquals(1.0 to -2.0, byList.top(false) to byList.low())
        val byName = SeriesData.of(listOf(mapOf("label" to "x", "a" to 3.0), mapOf("label" to "y")), listOf("a", "b"), 10)
        assertEquals(listOf("x" to listOf(3.0, null)), byName.rows)
    }
}
