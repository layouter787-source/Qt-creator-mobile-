package com.amatchstudio.code.iui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MarkdownTest {
    private val everything = """
        # Arquitetura **geral**

        Um parágrafo com `código`, *itálico* e [ligação](https://exemplo.pt/a).
        Segunda linha.

        - um
          - dentro
            - mais dentro

          texto do primeiro
        - dois

          ```kotlin
          fun a() { }
          ```
        - [x] feito
        - [ ] por fazer

        3. três
        4. quatro

        > citação
        > - com lista

        | Nome | Valor |
        |:-----|------:|
        | a \| b | 1 |
        | `x|y` | 2 |

        ```cpp
        int main() { return 0; }

        // fim
        ```

        $$
        \frac{a}{b}
        $$

        ---
        Fim.
    """.trimIndent()

    @Test
    fun `every kind of block is recognised in order`() {
        val blocks = Markdown.parse(everything)
        assertEquals(
            listOf("Heading", "Paragraph", "Items", "Items", "Quote", "Table", "Code", "Math", "Rule", "Paragraph"),
            blocks.map { it::class.simpleName },
        )
        val list = blocks[2] as MdBlock.Items
        assertEquals(4, list.items.size)
        assertEquals(listOf("Paragraph", "Items", "Paragraph"), list.items[0].blocks.map { it::class.simpleName })
        assertIs<MdBlock.Items>((list.items[0].blocks[1] as MdBlock.Items).items[0].blocks[1])
        assertEquals("fun a() { }", (list.items[1].blocks[1] as MdBlock.Code).code)
        assertEquals(listOf(null, null, true, false), list.items.map { it.checked })
        assertEquals(3, (blocks[3] as MdBlock.Items).start)
        val table = blocks[5] as MdBlock.Table
        assertEquals(listOf(MdAlign.START, MdAlign.END), table.align)
        assertEquals(listOf(listOf("a | b", "1"), listOf("`x|y`", "2")), table.rows)
        assertEquals("int main() { return 0; }\n\n// fim", (blocks[6] as MdBlock.Code).code)
        assertEquals("\\frac{a}{b}", (blocks[7] as MdBlock.Math).tex)
    }

    @Test
    fun `reading as it arrives gives the same as reading it whole at every letter`() {
        val stream = MarkdownStream()
        for (end in 0..everything.length) {
            val text = everything.substring(0, end)
            assertEquals(Markdown.parse(text, complete = false), stream.update(text, complete = false), "na letra $end")
        }
        assertEquals(Markdown.parse(everything), stream.update(everything, complete = true))
    }

    @Test
    fun `finished blocks stay the same objects while more text arrives`() {
        val stream = MarkdownStream()
        val before = stream.update("# A\n\nUm.\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\nDois.\n\nTrês", complete = false)
        val after = stream.update("# A\n\nUm.\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\nDois.\n\nTrês e quatro.\n\nCinco", complete = false)
        for (index in 0..3) assertSame(before[index], after[index])
    }

    @Test
    fun `half written pieces never show their marks`() {
        fun partial(text: String) = Markdown.parse(text, complete = false)
        assertEquals(listOf(MdBlock.Paragraph("Isto é **impor**")), partial("Isto é **impor"))
        assertEquals(listOf(MdBlock.Paragraph("Isto é **importante**")), partial("Isto é **importante*"))
        assertEquals(listOf(MdBlock.Paragraph("Vê o guia")), partial("Vê [o guia](https://exe"))
        assertEquals(listOf(MdBlock.Paragraph("Usa `val x`")), partial("Usa `val x"))
        assertTrue(partial("| Nome | Val").isEmpty())
        assertTrue(partial("| Nome | Valor |\n|---|--").isEmpty())
        assertTrue(partial("$$\n\\frac{a}").isEmpty())
        assertTrue(partial("##").isEmpty())
        assertEquals(MdBlock.Code("kotlin", "val a = 1", closed = false), partial("```kotlin\nval a = 1\n``").single())
    }

    @Test
    fun `ordinary text is not mistaken for structure`() {
        assertEquals(listOf(MdBlock.Paragraph("a | b sem tabela")), Markdown.parse("a | b sem tabela"))
        assertEquals(listOf(MdBlock.Paragraph("2 * 3 * 4 = 24")), Markdown.parse("2 * 3 * 4 = 24"))
        assertEquals(MdBlock.Code("", "por fechar", closed = true), Markdown.parse("```\npor fechar").single())
        assertEquals(2, Markdown.parse("Título\n\n    código recuado\n").size)
    }

    @Test
    fun `a very long answer is read quickly as it arrives`() {
        val text = buildString { repeat(400) { append("## Secção $it\n\nTexto com **negrito** e `código`.\n\n- a\n- b\n\n```kotlin\nval x = $it\n```\n\n") } }
        val stream = MarkdownStream()
        val started = System.nanoTime()
        var end = 0
        while (end < text.length) { end = minOf(end + 60, text.length); stream.update(text.substring(0, end), complete = false) }
        val millis = (System.nanoTime() - started) / 1_000_000
        assertTrue(millis < 3_000, "$millis ms para ${text.length} letras")
    }
}
