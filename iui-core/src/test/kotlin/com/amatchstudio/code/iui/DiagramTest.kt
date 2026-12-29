package com.amatchstudio.code.iui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiagramTest {
    private val flow = """
        flowchart TD
            A[Utilizador] --> B(Agente)
            B -->|pede| C{Precisa de ferramenta?}
            C -- Sim --> D[("Projeto (local)")]
            C -. Não .-> E([Resposta])
            D --> B
            A & B --> F["Uma<br/>caixa"]
            style A fill:#fff
    """.trimIndent()

    @Test
    fun `mermaid flowcharts are understood`() {
        val diagram = assertNotNull(Diagram.mermaid(flow))
        assertEquals(listOf("A", "B", "C", "D", "E", "F"), diagram.nodes.map { it.id })
        assertEquals("Projeto (local)", diagram.nodes[3].label)
        assertEquals("Uma\ncaixa", diagram.nodes[5].label)
        assertEquals(listOf(DiagramShape.BOX, DiagramShape.ROUND, DiagramShape.DECISION, DiagramShape.STORE, DiagramShape.START, DiagramShape.BOX), diagram.nodes.map { it.shape })
        assertEquals(listOf("", "pede", "Sim", "Não", "", "", ""), diagram.edges.map { it.label })
        assertTrue(diagram.edges[3].dashed && !diagram.edges[2].dashed)
    }

    @Test
    fun `chains sequences and states are understood`() {
        assertEquals(listOf("a" to "b", "b" to "c"), Diagram.mermaid("graph LR; a-->b-->c;")!!.edges.map { it.from to it.to })
        val calls = assertNotNull(Diagram.mermaid("sequenceDiagram\nparticipant K as Kotlin\nK->>+JNI: chama\nJNI-->>-K: devolve\nNote over K: fim"))
        assertTrue(calls.sequence)
        assertEquals(listOf("Kotlin", "JNI"), calls.nodes.map { it.label })
        assertEquals(listOf("chama", "devolve"), calls.edges.map { it.label })
        assertEquals(3, Diagram.mermaid("stateDiagram-v2\n[*] --> Parado\nParado --> [*] : acaba")!!.nodes.size)
        assertNull(Diagram.mermaid("gantt\ntitle X"))
        assertNull(Diagram.mermaid(""))
    }

    @Test
    fun `boxes never overlap and every link joins its boxes`() {
        val many = Diagram(List(24) { DiagramNode("n$it", "n$it") }, List(40) { DiagramEdge("n${it * 7 % 24}", "n${(it * 5 + 3) % 24}") })
        for (diagram in listOf(Diagram.mermaid(flow)!!, many, Diagram(listOf(DiagramNode("só", "só")), listOf(DiagramEdge("só", "só")))))
            for (sideways in listOf(false, true)) {
                val plan = DiagramLayout.flow(diagram, sideways, 16f, 40f) { DiagramSize(40f + it.label.length * 6, 36f) }
                val boxes = plan.boxes.values.toList()
                boxes.forEachIndexed { i, a ->
                    assertTrue(a.x >= -0.01f && a.y >= -0.01f && a.x + a.width <= plan.width + 0.01f && a.y + a.height <= plan.height + 0.01f)
                    boxes.drop(i + 1).forEach { b -> assertTrue(a.x + a.width <= b.x + 0.01f || b.x + b.width <= a.x + 0.01f || a.y + a.height <= b.y + 0.01f || b.y + b.height <= a.y + 0.01f, "$a $b") }
                }
                assertEquals(diagram.edges.size, plan.links.size)
                plan.links.forEach { link ->
                    listOf(link.edge.from to link.points.first(), link.edge.to to link.points.last()).forEach { (id, point) ->
                        val box = plan.boxes.getValue(id)
                        assertTrue(point.first in box.x - 1..box.x + box.width + 1 && point.second in box.y - 1..box.y + box.height + 1, "${link.edge} $point $box")
                    }
                }
            }
    }
}
