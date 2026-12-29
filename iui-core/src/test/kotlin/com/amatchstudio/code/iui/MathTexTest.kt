package com.amatchstudio.code.iui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MathTexTest {
    @Test
    fun `the quadratic formula keeps its structure`() {
        val row = assertIs<MathNode.Row>(MathTex.parse("x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}"))
        val fraction = assertIs<MathNode.Fraction>(row.items.last())
        val root = assertIs<MathNode.Root>((fraction.top as MathNode.Row).items.last())
        assertIs<MathNode.Scripts>((root.body as MathNode.Row).items.first())
    }

    @Test
    fun `sums stack their limits and integrals do not`() {
        fun first(tex: String) = MathTex.parse(tex).let { (it as? MathNode.Row)?.items?.first() ?: it } as MathNode.Scripts
        assertTrue(first("\\sum_{i=1}^{n} i").let { it.stacked && it.above != null && it.below != null })
        assertTrue(first("\\lim_{x \\to 0} f").stacked)
        assertEquals(false, first("\\int_0^1 x").stacked)
    }

    @Test
    fun `matrices and cases have rows and columns`() {
        val matrix = assertIs<MathNode.Fence>(MathTex.parse("\\begin{pmatrix} 1 & 2 \\\\ 3 & 4 \\end{pmatrix}"))
        assertEquals(listOf(2, 2), (matrix.body as MathNode.Grid).rows.map { it.size })
        val cases = assertIs<MathNode.Fence>(MathTex.parse("\\begin{cases} x & x > 0 \\\\ -x & \\text{senão} \\end{cases}"))
        assertEquals("{" to "", cases.left to cases.right)
    }

    @Test
    fun `any cut or broken formula is read without failing`() {
        val hard = "\\left[ \\frac{\\partial^2 f}{\\partial x^2} \\right]_{a}^{b} \\begin{bmatrix} 1 & \\hat{x} \\\\ \\mathbb{R} \\end{bmatrix} \\desconhecido{a} } & ^ _"
        for (end in 0..hard.length) MathTex.parse(hard.substring(0, end))
        MathTex.parse("{".repeat(5_000))
        // Uma pilha pequena, como a de um telemóvel, e formas de descer sem fim.
        var problem: Throwable? = null
        val work = Runnable {
            listOf("\\frac", "\\sqrt", "x^", "\\hat", "\\boxed{", "\\mathbf{\\alpha", "\\left(", "\\sqrt[", "\\begin{matrix}").forEach { MathTex.parse(it.repeat(5_000)) }
        }
        Thread(null, work, "formula", 256 * 1024L).apply { setUncaughtExceptionHandler { _, error -> problem = error }; start(); join() }
        assertEquals(null, problem)
    }
}
