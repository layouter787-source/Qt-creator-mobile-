package com.amatchstudio.code.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AiUiPayloadParserTest {
    @Test
    fun parsesMetricsTimelineAndStatusComponents() {
        val source = """
            Texto antes.
            <qt_ui>{"type":"metrics","title":"Resumo","items":[
              {"label":"Build","value":"OK","detail":"Debug e Release"},
              {"label":"Testes","value":"24","detail":"Todos passaram"}
            ]}</qt_ui>
            <qt_ui>{"type":"timeline","title":"Execução","entries":[
              {"title":"Inspeção","description":"Workspace analisado","state":"done"},
              {"title":"Build","description":"Compilação em curso","state":"running"}
            ]}</qt_ui>
            <qt_ui>{"type":"status","title":"CI","label":"Build #927","state":"warning","detail":"À espera da conclusão"}</qt_ui>
        """.trimIndent()

        val parsed = AiUiPayloadParser.parse(source)

        assertTrue(parsed.text.contains("Texto antes."))
        assertEquals(3, parsed.components.size)

        val metrics = assertIs<AiUiComponent.Metrics>(parsed.components[0])
        assertEquals("Resumo", metrics.title)
        assertEquals("OK", metrics.items.first().value)

        val timeline = assertIs<AiUiComponent.Timeline>(parsed.components[1])
        assertEquals(2, timeline.entries.size)
        assertEquals("running", timeline.entries[1].state)

        val status = assertIs<AiUiComponent.Status>(parsed.components[2])
        assertEquals("warning", status.state)
        assertEquals("Build #927", status.label)
    }

    @Test
    fun rejectsEmptyOrMalformedStructuredPayloadsWithoutBreakingText() {
        val parsed = AiUiPayloadParser.parse(
            "Mensagem útil. <qt_ui>{\"type\":\"metrics\",\"items\":[]}</qt_ui> " +
                "<qt_ui>{não é JSON}</qt_ui>",
        )

        assertEquals("Mensagem útil.", parsed.text)
        assertTrue(parsed.components.isEmpty())
    }

    @Test
    fun boundsProgressAndTimelinePayloadSizes() {
        val source = """
            <qt_ui>{"type":"progress","title":"Build","label":"Concluído","value":140,"detail":"ok"}</qt_ui>
            <qt_ui>{"type":"timeline","entries":[
              {"title":"A"},{"title":"B"},{"title":"C"},{"title":"D"},{"title":"E"},
              {"title":"F"},{"title":"G"},{"title":"H"},{"title":"I"},{"title":"J"},{"title":"K"}
            ]}</qt_ui>
        """.trimIndent()

        val parsed = AiUiPayloadParser.parse(source)
        val progress = assertIs<AiUiComponent.Progress>(parsed.components[0])
        val timeline = assertIs<AiUiComponent.Timeline>(parsed.components[1])

        assertEquals(100f, progress.value)
        assertEquals(10, timeline.entries.size)
    }

    @Test
    fun parsesCompactUiTagAlias() {
        val parsed = AiUiPayloadParser.parse(
            "Antes <qtui>{\"type\":\"callout\",\"body\":\"Pronto\"}</qtui> Depois",
        )

        assertFalse(parsed.text.contains("<qtui>"))
        assertEquals(1, parsed.components.size)
        assertIs<AiUiComponent.Callout>(parsed.components.single())
    }

    @Test
    fun withholdsIncompleteInternalTagFragmentsWhileStreaming() {
        val parsed = AiUiPayloadParser.parse("A pesquisar <qt_agent")

        assertEquals("A pesquisar", parsed.text)
    }

    @Test
    fun extractsQdlContentWithoutLeakingProtocolTags() {
        val parsed = AiUiPayloadParser.parse("Antes <qtui><text>Olá</text></qtui> depois")

        assertTrue(parsed.text.contains("Antes"))
        assertTrue(parsed.text.endsWith("depois"))
        assertFalse(parsed.text.contains("<qtui>"))
        assertEquals("<text>Olá</text>", parsed.qdlContent.single().source)
        assertTrue(parsed.qdlContent.single().complete)
    }

    @Test
    fun retainsOnlyQdlPayloadWhileStreaming() {
        val parsed = AiUiPayloadParser.parse("A resposta <qtui><text>parcial")

        assertEquals("A resposta", parsed.text)
        assertEquals("<text>parcial", parsed.qdlContent.single().source)
        assertFalse(parsed.qdlContent.single().complete)
    }

    @Test
    fun hidesCompactAgentPlanAndWorkspaceToolBlocks() {
        val parsed = AiUiPayloadParser.parse(
            "Feito <qtagentplan>{\"steps\":[\"Ler\"]}</qtagentplan> " +
                "<qtworkspacetool>{\"name\":\"read_file\"}</qtworkspacetool>",
        )

        assertEquals("Feito", parsed.text)
    }

}
