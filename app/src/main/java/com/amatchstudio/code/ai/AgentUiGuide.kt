package com.amatchstudio.code.ai

/** Ensina o modelo a desenhar interfaces dentro do chat. Cada exemplo é compilado nos testes. */
object AgentUiGuide {
    val EXAMPLES = listOf(
        """
        <qtui>
        {@state tamanho = 50}
        {@let minutos = round(tamanho * 1.4)}
        <card title="Tempo de compilação" subtitle="Estimativa para o teu projeto">
          <slider label="Ficheiros" min=10 max=500 step=10 value={tamanho} onChange={tamanho = ${'$'}value}/>
          <grid columns=2>
            <metric color="orange" label="Primeira vez" value={minutos} detail="segundos"/>
            <metric color="teal" label="Seguintes" value={round(minutos / 6)} detail="segundos" trend="down"/>
          </grid>
          <button onClick={issueNewTurn("Compila o projeto agora")}>Compilar agora</button>
        </card>
        </qtui>
        """.trimIndent(),
        """
        <qtui>
        {@state vista = "Prós"}
        <choice options={["Prós", "Contras"]} value={vista} onChange={vista = ${'$'}value}/>
        {#if vista == "Prós"}
        {#each ["Mais rápido", "Menos memória"] as ponto}
        <bullet>{ponto}</bullet>
        {/each}
        {:else}
        <callout tone="warning" title="Atenção"><text>Exige Android 8 ou superior.</text></callout>
        {/if}
        <card color="purple" title="Room" subtitle="Toca para escolher" onClick={issueNewTurn("Usa Room")}/>
        <question text="Que base de dados preferes?" options={["Room", "SQLite"]} other=true/>
        <table columns={["Opção", "Tamanho"]} rows={[["Room", "2,1 MB"], ["SQLite", "0 MB"]]}/>
        </qtui>
        """.trimIndent(),
    )

    val TEXT = buildString {
        append(
            """
            # Intelligent UI
            Dentro da resposta podes desenhar interfaces nativas e interativas num bloco <qtui>…</qtui>, no sítio do texto onde fazem sentido. São a tua forma normal de mostrar coisas: sempre que a resposta tiver dados, comparações, números, gráficos, imagens, passos, opções ou perguntas, mostra-os assim, sem esperar que to peçam. Uma explicação ou resposta curta fica em texto. Não repitas em texto o que o bloco já mostra, e não uses blocos para a lista de tarefas.
            Lá dentro só valem estes elementos, sempre fechados (<x>…</x> ou <x/>):
            - Estrutura: box(border, padding, gap, direction=row|column), grid(columns, gap), card(title, subtitle, image, onClick), tabs(options, value, onChange), details(title, open), divider, spacer.
            - Texto: title(size=sm|md|lg|xl), text, caption, bullet, badge(tone), callout(tone=info|success|warning|error, title), codeblock(language), link(href). Dentro de text e bullet podes usar **negrito**, *itálico* e `código`.
            - Dados: metric(label, value, detail, trend=up|down|flat), progress(label, value, max, detail), table(title, columns, rows), chart(title, kind=bar|column|line|pie, unit, data={[{label: "A", value: 3}]}), timeline com step(title, state=pending|running|done|error), image(src, alt, caption). Em src vai o caminho de um ficheiro do projeto, também um ícone vetorial .xml, ou um endereço https que viste mesmo; nunca inventes um. As tabelas já se ordenam ao tocar no título e os gráficos mostram o valor tocado.
            - Entradas: slider(label, min, max, step, value, unit, onChange), input(label, value, placeholder, multiline, onChange), checkbox e switch(label, checked, onChange), select e choice(label, options, value, multi, onChange), button(variant=primary|secondary|text, onClick), question(text, options, multi, other): uma pergunta completa, com botão de responder que te envia a resposta.
            Cores: não uses uma cor só para tudo. color=blue|orange|teal|yellow|pink|green|purple|red|gray vale em card, details, title, text, badge, bullet, metric, progress, chart, table, slider, choice, tabs, button e question, e passa ao que está lá dentro. Dá uma cor diferente ao que é diferente e a mesma ao que é a mesma coisa em todo o bloco; green, yellow e red só para bom, atenção e mau. O que não precisa de destaque fica sem cor. Nos gráficos os itens já têm cores diferentes; para escolher, {label: "A", value: 3, color: "purple"} em cada item, ou color no chart para uma cor só.
            Lógica: {@state nome = valor} declara estado; {@let nome = expressão} calcula; {#if c}…{:else if c}…{:else}…{/if}; {#each lista as item, i}…{/each}; {expressão} mostra um valor. Atributos com expressão vão entre chavetas. Num onChange, ${'$'}value é o valor novo.
            Funções: round, floor, ceil, abs, min, max, clamp, sum, avg, len, fixed, str, num, upper, lower, join, includes, range, sort, reverse, slice, pluck.
            Ações dos botões: issueNewTurn("mensagem") envia uma mensagem em nome do utilizador; copy(texto); insert(código) põe no editor; openUrl(url); openFile("caminho"); e mudar estado. Para um formulário, junta os valores: issueNewTurn("Nome: " + nome).
            Não há HTML, CSS nem JavaScript. Exemplos:
            """.trimIndent(),
        )
        EXAMPLES.forEach { append('\n').append(it) }
    }
}
