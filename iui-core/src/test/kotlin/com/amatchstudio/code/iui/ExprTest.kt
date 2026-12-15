package com.amatchstudio.code.iui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ExprTest {

    private fun eval(source: String, vars: Map<String, Any?> = emptyMap()): Any? {
        val env = Env(null, LinkedHashMap(vars))
        return Evaluator().eval(ExprParser.parseExpression(source), env)
    }

    @Test
    fun `aritmetica respeita precedencia e parenteses`() {
        assertEquals(14.0, eval("2 + 3 * 4"))
        assertEquals(20.0, eval("(2 + 3) * 4"))
        assertEquals(1.0, eval("7 % 3"))
        assertEquals(-3.0, eval("-3"))
    }

    @Test
    fun `ternario comparacao e logica`() {
        assertEquals("alto", eval("x > 10 ? 'alto' : 'baixo'", mapOf("x" to 20.0)))
        assertEquals("baixo", eval("x > 10 ? 'alto' : 'baixo'", mapOf("x" to 3.0)))
        assertEquals("x", eval("0 || 'x'"))
        assertEquals(5.0, eval("null ?? 5"))
        assertEquals(true, eval("1 == 1 && 'a' != 'b'"))
    }

    @Test
    fun `concatenacao de texto com numeros`() {
        assertEquals("a1b", eval("'a' + 1 + 'b'"))
        assertEquals("total: 6", eval("'total: ' + (2 * 3)"))
    }

    @Test
    fun `funcoes do catalogo`() {
        assertEquals(2.46, eval("round(2.456, 2)"))
        assertEquals("3.00", eval("fixed(3, 2)"))
        assertEquals(6.0, eval("sum([1, 2, 3])"))
        assertEquals("a-b", eval("join(['a', 'b'], '-')"))
        assertEquals(9.0, eval("max(3, 9, 2)"))
        assertEquals(3.0, eval("len('abc')"))
        assertEquals(listOf(1.0, 2.0), eval("pluck([{v: 1}, {v: 2}], 'v')"))
        assertEquals(5.0, eval("clamp(9, 0, 5)"))
    }

    @Test
    fun `listas objetos e indices`() {
        assertEquals(20.0, eval("[10, 20, 30][1]"))
        assertEquals(1.0, eval("{a: 1, 'b': 2}.a"))
        assertEquals(3.0, eval("[1, 2, 3].length"))
    }

    @Test
    fun `erros viram ExprException e nunca outra excecao`() {
        assertFailsWith<ExprException> { eval("1 / 0") }
        assertFailsWith<ExprException> { eval("naoExiste + 1") }
        assertFailsWith<ExprException> { eval("apagarTudo()") }
        assertFailsWith<ExprException> { eval("1 +") }
        assertFailsWith<ExprException> { eval("'sem fechar") }
        assertFailsWith<ExprException> { eval("a = 1") }
        assertFailsWith<ExprException> { eval("range(100000)") }
    }

    @Test
    fun `limite de operacoes impede expressoes gigantes`() {
        val expr = ExprParser.parseExpression("1 + 1 + 1 + 1 + 1 + 1 + 1 + 1")
        assertFailsWith<ExprException> { Evaluator(budget = 5).eval(expr, Env()) }
    }

    @Test
    fun `aninhamento excessivo e recusado`() {
        val deep = "(".repeat(100) + "1" + ")".repeat(100)
        assertFailsWith<ExprException> { ExprParser.parseExpression(deep) }
    }

    @Test
    fun `formatacao de numeros`() {
        assertEquals("5", Evaluator.display(5.0))
        assertEquals("2.5", Evaluator.display(2.5))
        assertEquals("0.00001", Evaluator.display(0.00001))
        assertEquals("", Evaluator.display(null))
    }

    @Test
    fun `instrucoes de handler`() {
        val statements = ExprParser.parseStatements("a = 1; b += 2; copy('x')")
        assertEquals(3, statements.size)
        assertEquals(true, statements[0] is Stmt.Assign)
        assertEquals(true, statements[2] is Stmt.Eval)
    }
}
