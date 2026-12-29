# Intelligent UI: relatório técnico

`I` = `iui-core/src/main/kotlin/com/amatchstudio/code/iui`, `A` = `app/src/main/java/com/amatchstudio/code/ai`.

O artigo da OpenAI sobre a Intelligent UI não pôde ser aberto a partir da rede onde isto foi feito; foram lidos só resumos públicos. Nada aqui é código ou formato interno da OpenAI: o que se seguiu foi o comportamento que se vê (a forma da resposta muda com o pedido).

## 1. Arquitetura inicial
Já existiam o QDL (`Parser.kt`, `Ast.kt`, `Expr.kt`, `Runtime.kt`), o leitor dos blocos `<qtui>` (`A/AgentIntelligentUi.kt`) e um renderer Compose (`A/AiQdlContent.kt`). O Markdown era lido por `ai-client/MarkdownBlocks.kt`, à parte. Tudo isto foi mantido e evoluído, exceto o `MarkdownBlocks.kt`, substituído.

## 2. Fluxo anterior
Modelo → texto → procura de `<qtui>` → árvore QDL → renderer. O texto fora do bloco era relido por inteiro a cada fragmento.

## 3. Problemas encontrados
- O Markdown não tinha listas dentro de listas, tarefas, citações, alinhamento de tabelas, fórmulas nem diagramas.
- A procura de blocos crescia com o quadrado do tamanho da resposta.
- Um bloco dentro de uma cerca de código aparecia como código; um bloco com erros ficava estragado sem aviso.
- Ordenar uma tabela, abrir uma secção ou responder a uma pergunta perdia-se ao fechar a conversa.
- As cores seguiam o tema da app. Os nomes de ficheiros não abriam nada.

## 4. Arquitetura implementada
| Módulo | Papel |
|---|---|
| `I/Markdown.kt` | `MarkdownStream`: blocos lidos à medida que chegam; os já fechados não são relidos |
| `I/MathTex.kt`, `I/Diagram.kt` | Fórmulas TeX e diagramas Mermaid (fluxo, estados, sequência) como árvores, sem Android |
| `I/Ast.kt`, `Parser.kt`, `Expr.kt`, `Runtime.kt` | QDL: catálogo de componentes, leitura tolerante, expressões com limites, estado e ações |
| `I/Fallback.kt` | A mesma resposta em Markdown simples, para copiar, partilhar ou quando não se desenha |
| `A/AgentIntelligentUi.kt` | Separa texto e blocos, deteta erros (`problems`) e aceita uma correção só se for melhor (`repaired`) |
| `A/AiQdlContent.kt`, `MarkdownView.kt`, `MathView.kt`, `DiagramView.kt`, `RichText.kt` | Renderer Compose |
| `A/UiInk.kt` | Cores próprias, independentes do tema da app |

`iui-core` é JVM puro: não conhece Android, e por isso é testado sem emulador.

## 5. Fluxo completo
Pedido → `AiViewModel` junta instruções, skills e contexto → fornecedor → fragmentos → `AiUiPayloadParser` separa texto e `<qtui>` → `MarkdownStream` ou `QdlSession.update` → `resolve()` aplica o estado → renderer → toque → `Runtime` muda o estado ou chama o anfitrião → nova mensagem, ficheiro aberto, texto copiado.

## 6. Como é decidida a forma
Quem decide é o modelo, na mesma geração, guiado pela secção "Forma da resposta" de `A/AgentUiGuide.kt`: texto simples para perguntas simples; tabela para comparar; gráfico só com três valores ou mais; formulário para configurar. Não há um segundo pedido só para planear, porque dobraria a espera. Do lado da app há uma verificação no fim: se um bloco tiver erros, o modelo corrige-o uma vez (`repairInterface` em `A/AiViewModel.kt`).

## 7. Protocolo
Markdown mais blocos `<qtui>` com QDL: etiquetas, `{@state}`, `{@let}`, `{#if}`, `{#each}` e ações. Viaja como texto. Não se executa código do modelo: as expressões têm limite de operações, profundidade e tamanho (`I/Expr.kt`), as propriedades são validadas contra o catálogo e `openUrl` só aceita http(s).

## 8. Componentes
- **Disposição**: `box`, `grid`, `divider`, `spacer`, `card`, `tabs`, `details`, `callout`, `carousel`, `gallery`.
- **Texto**: `title`, `text`, `caption`, `badge`, `quote`, `bullet`, `link`, `image`.
- **Dados**: `table`, `metric`, `progress`, `chart` (colunas, barras, linhas, área, circular; várias medidas).
- **Técnica**: `codeblock`, `diff`, `terminal`, `math`, `diagram`, `file`.
- **Entrada**: `button`, `input`, `slider`, `checkbox`, `switch`, `select`, `choice`, `date`, `question`.
- **Sequência**: `timeline`, `step`.

O catálogo, com as propriedades de cada um, está em `I/Ast.kt`.

As cores não vêm do tema da app: gráficos, ligações, botões e controlos usam as de `A/UiInk.kt`. Só o fundo e o texto acompanham o claro ou escuro.

As linhas dos gráficos são onduladas, com interpolação monótona (`wave` em `A/AiQdlContent.kt`): passam por todos os valores e não criam picos que os dados não têm.

## 9. Streaming
Um elemento por acabar espera ou fecha-se sozinho; marcas a meio nunca aparecem; diagramas e fórmulas só surgem inteiros. O que já foi escrito num campo mantém-se quando chega mais texto. Uma resposta interrompida mostra o que chegou.

## 10. Estado
Cada bloco tem a sua `QdlSession`. O estado declarado e o próprio dos componentes (ordem da tabela, secção aberta, resposta dada) é guardado com a mensagem e volta ao reabrir a conversa.

## 11. Agente
Os passos mostrados vêm das ferramentas que correram mesmo, nunca do texto do modelo. `submit` devolve os valores de um formulário como mensagem. Ficheiros em `caminho:linha` abrem no editor.

- **Skills**: `assets/skills`, abertas com `load_skill` (`A/AgentSkillStore.kt`); ao modelo vai sempre a lista e só depois o conteúdo.
- **Navegador**: ferramenta `browser` (`A/AgentBrowser.kt`), visível em `A/BrowserPanel.kt`.
- **Agentes do terminal**: comando `amatch`, instruções globais e skills partilhadas (`ide/AgentBridge.kt`).

## 12. Fornecedores
Como a interface é texto, funciona com qualquer fornecedor que devolva texto. Um modelo que não siga o guia responde em Markdown e a resposta continua legível.

## 13. Testes
| Caso | Onde |
|---|---|
| Texto simples, Markdown, títulos, listas, tabelas, código | `MarkdownTest`, `QdlTest` |
| Fórmulas, diagramas | `MathTexTest`, `DiagramTest` |
| Gráficos | `ResponseCompositionTest`, `UiInkTest`, `AgentSkillsAndBrowserTest` (curva) |
| Formulários, interações, estado guardado | `QdlTest` |
| Streaming parcial, interrompido, componentes incompletos | `MarkdownTest`, `QdlTest` (qualquer corte), `ResponseCompositionTest` (letra a letra) |
| Conteúdo inválido e reparação | `QdlTest`, `ResponseCompositionTest` |
| Respostas longas | `MarkdownTest` |
| Vários componentes, cadeia do texto do modelo até à árvore desenhável | `ResponseCompositionTest` |
| Exemplos dados ao modelo compilam | `AgentToolsTest` |
| Skills legíveis, navegador fora da rede local, nomes de ficheiros transferidos | `AgentSkillsAndBrowserTest` |

## 14. Resultados
Os testes automáticos dos módulos `iui-core`, `ai-client`, `project-model` e `app` passam. Num emulador com Android 10 foram vistos: Markdown, código, diff, terminal, fórmulas, diagramas de fluxo e de sequência, métricas, todos os tipos de gráfico, formulário, carrossel e cronologia; o comando `amatch` a compilar e instalar uma app pelo instalador do Android; o navegador num site público e numa página de teste com campos, lista, palavra-passe e envio.

## 15. Compilação
`./gradlew :iui-core:test :ai-client:test :project-model:test :app:testDebugUnitTest` e, à parte, `./gradlew :app:assembleRelease`.

## 16. Limitações
- A qualidade da escolha da forma depende do modelo. A app corrige blocos com erros, não más escolhas.
- Do Mermaid só há fluxo, estados e sequência, até 60 caixas. Do TeX, o que é comum em respostas; o resto aparece como texto.
- Os componentes não têm edição de imagem, mapas nem vídeo.
- O navegador é o WebView do telemóvel: alguns sites pedem captcha ou recusam-no, e esses passos ficam para a pessoa.
- O texto dentro de molduras (iframes) de outros sites não é lido.
- As skills foram escritas para agentes de terminal: as que têm scripts precisam do Ubuntu instalado e, às vezes, de bibliotecas que o agente tem de instalar.
