package com.amatchstudio.code.iui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordingHost : QdlHost {
    val turns = mutableListOf<String>()
    val copies = mutableListOf<String>()
    val inserts = mutableListOf<String>()
    val urls = mutableListOf<String>()
    override fun issueNewTurn(text: String) { turns += text }
    override fun copy(text: String) { copies += text }
    override fun insert(text: String) { inserts += text }
    override fun openUrl(url: String) { urls += url }
}

class QdlTest {

    private fun open(source: String, complete: Boolean = true, host: RecordingHost = RecordingHost()): Pair<QdlSession, RecordingHost> {
        val session = QdlSession(host)
        session.update(source, complete)
        return session to host
    }

    private fun resolve(source: String, complete: Boolean = true): ResolvedDocument = open(source, complete).first.resolve()

    private fun flatten(nodes: List<UiNode>): List<UiNode> = nodes.flatMap { listOf(it) + flatten(it.children) }

    private fun ResolvedDocument.all() = flatten(nodes)

    // ----------------------------------------------------------------- Markdown

    @Test
    fun `markdown vira titulo paragrafo e itens`() {
        val doc = resolve("# Titulo\n\nUm paragrafo\ncontinua.\n\n- a\n- b\n1. c\n")
        assertEquals(listOf("title", "text", "bullet", "bullet", "bullet"), doc.nodes.map { it.type })
        assertEquals(listOf("Titulo", "Um paragrafo continua.", "a", "b", "c"), doc.nodes.map { it.text })
        assertEquals("xl", doc.nodes[0].props["size"])
        assertEquals(true, doc.nodes[4].props["ordered"])
        assertEquals(1.0, doc.nodes[4].props["index"])
    }

    @Test
    fun `formatacao em linha vira marcadores markdown`() {
        val doc = resolve("Veja <bold>isto</bold> agora\n\n<text>Oi <bold>mundo</bold> e <code>x</code></text>")
        assertEquals("Veja **isto** agora", doc.nodes[0].text)
        assertEquals("Oi **mundo** e `x`", doc.nodes[1].text)
    }

    @Test
    fun `bloco de codigo preserva o conteudo e a linguagem`() {
        val doc = resolve("```kotlin\nval x = 1 < 2\n```\n")
        assertEquals(1, doc.nodes.size)
        assertEquals("codeblock", doc.nodes[0].type)
        assertEquals("kotlin", doc.nodes[0].props["language"])
        assertEquals("val x = 1 < 2", doc.nodes[0].text)
    }

    @Test
    fun `texto comum com sinais de menor nao vira tag`() {
        val doc = resolve("Use List<String> e <foo>x</foo> sempre.")
        assertEquals(1, doc.nodes.size)
        assertEquals("Use List<String> e <foo>x</foo> sempre.", doc.nodes[0].text)
    }

    // ----------------------------------------------------------------- estado local

    private val sliderProgram = """
        {@state seats = 8}
        {@let price = seats * 29}
        <box border padding=3 gap=2>
          <slider min=1 max=50 value={seats} onChange={seats = ${'$'}value}/>
          <title size="xl">${'$'}{price}/mes</title>
        </box>
    """.trimIndent()

    @Test
    fun `slider atualiza o preco localmente sem chamar o modelo`() {
        val (session, host) = open(sliderProgram)
        val first = session.resolve()
        val box = first.nodes.single()
        assertEquals(true, box.props["border"])
        assertEquals(3.0, box.props["padding"])
        val slider = box.children.first { it.type == "slider" }
        val title = box.children.first { it.type == "title" }
        assertEquals(8.0, slider.props["value"])
        assertEquals("\$232/mes", title.text)

        session.dispatch(assertNotNull(slider.handlers["onChange"]), 20.0)

        val second = session.resolve().nodes.single()
        assertEquals(20.0, second.children.first { it.type == "slider" }.props["value"])
        assertEquals("\$580/mes", second.children.first { it.type == "title" }.text)
        assertTrue(host.turns.isEmpty(), "mexer no controle não pode chamar o modelo")
    }

    @Test
    fun `o estado do usuario sobrevive quando o streaming traz mais texto`() {
        val (session, _) = open(sliderProgram, complete = false)
        val slider = session.resolve().all().first { it.type == "slider" }
        session.dispatch(slider.handlers.getValue("onChange"), 30.0)

        session.update(sliderProgram + "\n\nTexto que chegou depois.", complete = true)
        val doc = session.resolve()
        assertEquals(30.0, doc.all().first { it.type == "slider" }.props["value"])
        assertEquals("Texto que chegou depois.", doc.nodes.last().text)
    }

    @Test
    fun `each e if renderizam listas e ramos`() {
        val doc = resolve(
            """
            {@state items = ['a', 'b', 'c']}
            {@state n = 2}
            {#each items as it, i}
            <bullet>{i + 1}. {it}</bullet>
            {/each}
            {#if n > 5}
            <badge tone="error">alto</badge>
            {:else if n > 1}
            <badge tone="warning">medio</badge>
            {:else}
            <badge>baixo</badge>
            {/if}
            """.trimIndent(),
        )
        assertEquals(listOf("1. a", "2. b", "3. c"), doc.nodes.filter { it.type == "bullet" }.map { it.text })
        val badges = doc.nodes.filter { it.type == "badge" }
        assertEquals(listOf("medio"), badges.map { it.text })
        assertEquals("warning", badges.single().props["tone"])
    }

    @Test
    fun `tabela e grafico recebem dados calculados`() {
        val doc = resolve(
            "{@state base = 10}\n<table columns={['a', 'b']} rows={[[1, base], [3, base * 2]]}/>\n" +
                "<chart kind=\"bar\" data={[{label: 'x', value: base}]}/>",
        )
        val table = doc.nodes.first { it.type == "table" }
        assertEquals(listOf(listOf(1.0, 10.0), listOf(3.0, 20.0)), table.props["rows"])
        val chart = doc.nodes.first { it.type == "chart" }
        assertEquals("bar", chart.props["kind"])
    }

    // ----------------------------------------------------------------- acoes

    @Test
    fun `botao envia uma nova mensagem so quando clicado e com o estado atual`() {
        val (session, host) = open(
            "{@state level = 'avancado'}\n<button onClick={issueNewTurn('Explique em nivel ' + level)}>Pedir</button>",
        )
        val button = session.resolve().nodes.single()
        assertEquals("Pedir", button.text)
        assertTrue(host.turns.isEmpty())
        session.dispatch(button.handlers.getValue("onClick"), null)
        assertEquals(listOf("Explique em nivel avancado"), host.turns)
    }

    @Test
    fun `toggle push e removeAt mudam o estado`() {
        val (session, _) = open(
            "{@state open = false}\n{@state tags = []}\n" +
                "<button onClick={toggle('open')}>a</button>\n" +
                "<button onClick={push('tags', 'x'); push('tags', 'y'); removeAt('tags', 0)}>b</button>\n" +
                "{#if open}<badge>aberto</badge>{/if}",
        )
        val doc = session.resolve()
        assertTrue(doc.nodes.none { it.type == "badge" })
        session.dispatch(doc.nodes[0].handlers.getValue("onClick"), null)
        session.dispatch(doc.nodes[1].handlers.getValue("onClick"), null)
        assertEquals(true, session.stateSnapshot()["open"])
        assertEquals(listOf<Any?>("y"), session.stateSnapshot()["tags"])
        assertTrue(session.resolve().nodes.any { it.type == "badge" })
    }

    @Test
    fun `openUrl recusa esquemas que nao sao http e atribuicao exige estado declarado`() {
        val (session, host) = open(
            "<button onClick={openUrl('file:///etc/passwd')}>a</button>\n<button onClick={naoDeclarado = 1}>b</button>",
        )
        val doc = session.resolve()
        session.dispatch(doc.nodes[0].handlers.getValue("onClick"), null)
        session.dispatch(doc.nodes[1].handlers.getValue("onClick"), null)
        assertTrue(host.urls.isEmpty())
        assertFalse(session.stateSnapshot().containsKey("naoDeclarado"))
        val diagnostics = session.resolve().diagnostics
        assertTrue(diagnostics.count { it.code == "handler_error" } >= 2, diagnostics.toString())
    }

    // ----------------------------------------------------------------- erros isolados

    @Test
    fun `expressao que falha nao derruba o resto da tela`() {
        val doc = resolve("<text>{1 / 0}</text>\n<text>ok</text>")
        assertEquals(listOf("", "ok"), doc.nodes.map { it.text })
        assertTrue(doc.diagnostics.any { it.code == "expression_error" })
    }

    @Test
    fun `propriedades desconhecidas ou invalidas sao descartadas com diagnostico`() {
        val doc = resolve("<slider foo=1 min=1/>\n<title size=\"huge\">x</title>\n<slider max=abc/>")
        val slider = doc.nodes[0]
        assertNull(slider.props["foo"])
        assertEquals(1.0, slider.props["min"])
        assertNull(doc.nodes[1].props["size"])
        assertNull(doc.nodes[2].props["max"])
        val codes = doc.diagnostics.map { it.code }
        assertTrue("unknown_prop" in codes)
        assertTrue("invalid_literal" in codes)
    }

    @Test
    fun `limite de elementos corta a tela com diagnostico`() {
        val doc = resolve("<divider/>".repeat(1000))
        assertTrue(doc.nodes.size <= Qdl.MAX_NODES)
        assertTrue(doc.diagnostics.any { it.code == "too_many_nodes" })
    }

    // ----------------------------------------------------------------- streaming

    @Test
    fun `tag incompleta no fim do stream e descartada sem erro`() {
        val doc = resolve("Ola <slider min=1 ma", complete = false)
        assertEquals(listOf("text"), doc.nodes.map { it.type })
        assertEquals("Ola", doc.nodes[0].text)
    }

    @Test
    fun `nome de componente pela metade espera em vez de aparecer como texto`() {
        val doc = resolve("Ola <sli", complete = false)
        assertEquals("Ola", doc.nodes.single().text)
    }

    @Test
    fun `elemento aberto com conteudo e fechado sozinho e vazio e descartado`() {
        val withContent = resolve("<box>\n  <title>Oi", complete = false)
        val box = withContent.nodes.single()
        assertEquals("box", box.type)
        assertEquals("Oi", box.children.single().text)

        val empty = resolve("<box>", complete = false)
        assertTrue(empty.nodes.isEmpty())
    }

    @Test
    fun `chave incompleta e bloco de codigo parcial durante o stream`() {
        val doc = resolve("Total: {pri", complete = false)
        assertEquals("Total:", doc.nodes.single().text)

        val code = resolve("```kotlin\nval x", complete = false)
        assertEquals("val x", code.nodes.single().text)
    }

    @Test
    fun `texto completo com tag sem fechar registra diagnostico`() {
        val doc = resolve("<box><text>oi</text>", complete = true)
        assertTrue(doc.diagnostics.any { it.code == "unclosed_tag" })
    }

    @Test
    fun `qualquer prefixo de um texto valido pode ser compilado sem excecao`() {
        val source = sliderProgram + "\n\n## Fim\n- item {1 + 1}\n```kotlin\nval a = 1\n```\n<button onClick={copy('x')}>ok</button>"
        for (end in 0..source.length) {
            val session = QdlSession(RecordingHost())
            session.update(source.substring(0, end), complete = false)
            session.resolve() // nao pode lancar
        }
    }

    // ----------------------------------------------------------------- fallback

    @Test
    fun `fallback em markdown mantem texto dados e tabela`() {
        val doc = resolve("## T\n<table columns={['a', 'b']} rows={[[1, 2]]}/>\n<metric label=\"Total\" value={5}/>")
        val markdown = FallbackMarkdown.render(doc)
        assertTrue(markdown.contains("## T"), markdown)
        assertTrue(markdown.contains("| a | b |"), markdown)
        assertTrue(markdown.contains("| 1 | 2 |"), markdown)
        assertTrue(markdown.contains("**Total:** 5"), markdown)
    }

    // ----------------------------------------------------------------- composicao

    @Test
    fun `codigo com chavetas e etiquetas fica tal e qual`() {
        val code = "fun <T> a(x: List<T>) {\n    println(\"\${x.size} <box>\")\n}"
        val doc = resolve("<codeblock language=\"kotlin\">\n$code\n</codeblock>\n<text>depois</text>")
        assertEquals(listOf("codeblock", "text"), doc.nodes.map { it.type })
        assertEquals(code, doc.nodes[0].text)
        val follows = resolve("{@state nome = 'App'}\n<codeblock>val n = {nome} {outro}</codeblock>")
        assertEquals("val n = App {outro}", follows.nodes.single().text)
    }

    @Test
    fun `tabela lista aninhada tarefa e citacao em markdown dentro de um bloco`() {
        val doc = resolve("{@state n = 2}\n| a | b |\n|---|---|\n| x | {n} |\n\n- um\n  - dentro\n- [x] feito\n> nota")
        assertEquals(listOf("table", "bullet", "bullet", "bullet", "quote"), doc.nodes.map { it.type })
        assertEquals(listOf(listOf<Any?>("x", 2.0)), doc.nodes[0].props["rows"])
        assertEquals(listOf(0.0, 1.0, 0.0), doc.nodes.subList(1, 4).map { it.props["level"] })
        assertEquals("feito" to true, doc.nodes[3].let { it.text to it.props["checked"] })
    }

    @Test
    fun `nomes de outras bibliotecas sao aceites`() {
        val doc = resolve("<row><badge>a</badge></row>\n<textarea label=\"Notas\"/>\n<segmented options={['a']}/>\n<blockquote>x</blockquote>")
        assertEquals(listOf("box", "input", "tabs", "quote"), doc.nodes.map { it.type })
        assertEquals("row", doc.nodes[0].props["direction"])
        assertEquals(true, doc.nodes[1].props["multiline"])
    }

    @Test
    fun `um formulario segue com os valores escolhidos`() {
        val (session, host) = open("{@state nome = 'App'}\n{@state min = 26}\n<button onClick={submit('Configuração')}>a</button>\n<button onClick={submit('Só isto', {Nome: nome, Extra: ''})}>b</button>")
        val buttons = session.resolve().nodes
        session.setLocal("n.1.aberto", true)
        buttons.forEach { session.dispatch(it.handlers.getValue("onClick"), null) }
        assertEquals(listOf("Configuração\n- nome: App\n- min: 26", "Só isto\n- Nome: App\n- Extra: —"), host.turns)
    }

    @Test
    fun `o estado proprio de um componente volta com a conversa`() {
        val (first, _) = open("<question text='Qual?' options={['a']}/>")
        val key = first.resolve().nodes.single().key
        first.setLocal("$key.sent", true)
        val (second, _) = open("<question text='Qual?' options={['a']}/>")
        second.restore(first.stateSnapshot())
        assertEquals(true, second.local("$key.sent"))
    }

    @Test
    fun `diagrama e formula so aparecem inteiros`() {
        assertTrue(resolve("<diagram>graph TD\nA[x]-->B", complete = false).nodes.isEmpty())
        val doc = resolve("<diagram title='Fluxo'>\ngraph TD\nA{x}-->B\n</diagram>\n<diagram nodes={['a']} edges={[['a','b']]}/>\n<math>\\frac{a}{b}</math>")
        assertEquals(listOf("diagram", "diagram", "math"), doc.nodes.map { it.type })
        assertEquals("graph TD\nA{x}-->B", doc.nodes[0].text)
        assertEquals("\\frac{a}{b}", doc.nodes[2].text)
        val plain = FallbackMarkdown.render(doc)
        assertTrue("- x → B" in plain && "- a → b" in plain, plain)
    }

    @Test
    fun `os componentes novos aguentam qualquer corte`() {
        val source = "{@state d = '2026-01-01'}\n<row><file path=\"a/b.kt\" line=3/></row>\n| a | b |\n|---|---|\n| 1 | {d} |\n<diff path='x'>\n- a {\n+ b\n</diff>\n<diagram>\ngraph TD\nA-->B\n</diagram>\n<date value={d} onChange={d = \$value}/>\n<math>x^2</math>\n> fim"
        for (end in 0..source.length) resolve(source.substring(0, end), complete = false)
        assertEquals(listOf("box", "table", "diff", "diagram", "date", "math", "quote"), resolve(source).nodes.map { it.type })
    }

    @Test
    fun `braces that are code stay as they were written`() {
        val nodes = resolve("{@state n = 3}<text>O bloco `{}` e `{nome}` com {n} e `{n}`.</text>")
        assertEquals("O bloco `{}` e `{nome}` com 3 e `3`.", nodes.nodes.single().text)
    }

    @Test
    fun `a property written as an element goes to the one that holds it`() {
        val source = "<table title=\"T\">\n  <table.columns value={[\"A\", \"B\"]} />\n  <rows>{[[\"x\", 1], [\"y\", 2]]}</rows>\n</table>\n<text>fim</text>"
        val written = resolve("<table title=\"T\" columns={[\"A\", \"B\"]} rows={[[\"x\", 1], [\"y\", 2]]}></table>\n<text>fim</text>")
        assertEquals(written.nodes.map { it.props to it.text }, resolve(source).nodes.map { it.props to it.text })
        for (cut in source.indices) {
            val shown = open(source.take(cut), complete = false).first.resolve().all().joinToString(" ") { it.text }
            assertTrue("columns" !in shown && "rows" !in shown, "$cut $shown")
        }
    }

    @Test
    fun `an element that does not exist is reported and never shown as text`() {
        val doc = resolve("<text>a</text>\n<sparkle data={[1]}/>\n<text>Usa `<foo x={1}/>` aqui</text>")
        assertTrue(doc.diagnostics.any { it.code == "unknown_element" })
        assertEquals(listOf("a", "Usa `<foo x={1}/>` aqui"), doc.nodes.map { it.text })
    }
}
