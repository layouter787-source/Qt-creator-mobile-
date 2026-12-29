# Agente, Skills, voz e Intelligent UI

## O que está implementado

### Ciclo do agente

O agente usa a chamada de ferramentas nativa do fornecedor. Se um modelo a recusar, a mesma conversa continua com um protocolo por texto. Cada pedido pode ir até 60 rondas; as ferramentas que só leem correm em paralelo (no máximo seis) e as que alteram correm uma de cada vez.

Modos, escolhidos na caixa de mensagem:

- **Perguntar**: cada alteração espera pela aprovação.
- **Aceitar edições**: cria e edita ficheiros sozinho; comandos, mudanças de lugar e remoções continuam a perguntar.
- **Só planear**: as ferramentas que alteram não são oferecidas ao modelo.

| Ferramenta | O que faz |
|---|---|
| `update_tasks` | Lista de tarefas ao vivo. Só o modelo marca uma tarefa como feita |
| `ask_user` | Pergunta com opções; a pessoa pode responder outra coisa por escrito |
| `list_files`, `find_files`, `search_files`, `read_file` | Leitura do projeto. Credenciais, binários e pastas de build ficam de fora |
| `web_search`, `web_fetch` | Pesquisa e leitura de páginas https |
| `browser` | Navegador verdadeiro: pesquisar, abrir, ler, tocar, escrever, transferir. A pessoa vê a página no ícone do globo. Palavras-passe e pagamentos são só dela; envios e transferências pedem autorização |
| `load_skill` | Abre uma skill ou um dos seus ficheiros |
| `git_status`, `git_diff` | Estado e alterações do Git, só leitura |
| `edit_file`, `write_file`, `create_directory`, `move_path`, `copy_path`, `delete_path`, `create_pdf` | Alterações, com o diff à vista. Um ficheiro existente tem de ser lido antes de ser substituído; o que é removido fica recuperável |
| `run_terminal_command` | Corre no Ubuntu se estiver instalado, senão no Android. Mostra a saída ao vivo; limite de 10 minutos; pede sempre aprovação, salvo se a pessoa permitir aquele comando nesta conversa |
| `build_project`, `open_file`, `create_project` | Compilar, abrir no editor, criar projeto |
| `github_api` | API do GitHub com a conta ligada; escrever pede aprovação |
| `run_subagent` | Ajudante só de leitura, até três ao mesmo tempo |

Mensagens enviadas enquanto o agente trabalha ficam em fila e são lidas a seguir à ação em curso. Se ele parar antes, o texto volta à caixa de mensagem.

### Skills

As skills que vêm com a app estão em `app/src/main/assets/skills/<nome>/SKILL.md`; as da pessoa em `files/agent-skills/<nome>/SKILL.md`. O formato é o mesmo dos agentes CLI: front matter com `name` e `description`, instruções em Markdown e, se fizer falta, scripts e referências ao lado.

O modelo recebe sempre a lista de nomes e descrições e abre a que precisa com `load_skill`. Escrever `/nome` no chat abre-a logo. Ao abrir o terminal, todas são copiadas para `~/.agents/skills`, com ligações nas pastas próprias do Claude Code, Codex, OpenCode, Gemini, Qwen, Copilot, Factory e Cursor. Uma skill com o mesmo nome posta lá pela pessoa não é tocada.

Umas são próprias (`amatch-android`, `code-review`, `simplify`, `security-review`, `deep-research`, `web-browser`, `data-visualization`, `github-workflow`, `project-guide`, `document-analysis`); as outras vêm de coleções abertas, com a licença ao lado, e estão listadas em `THIRD_PARTY_NOTICES.md`. Os scripts correm no Ubuntu do terminal; bibliotecas em falta instalam-se lá.

### Conversa e Intelligent UI

Relatório completo em [INTELLIGENT_UI.md](INTELLIGENT_UI.md).

O chat ocupa o ecrã completo dentro do workspace, adapta-se ao tema selecionado na IDE e preserva a navegação de retorno. O campo aceita Enter para enviar e Shift+Enter para uma nova linha. Os blocos de código mantêm linguagem, numeração, realce, cópia, seleção, expansão, scroll horizontal e inserção/substituição no editor mediante confirmação.

O modelo pode devolver QDL nativo dentro de `<qtui>...</qtui>`; o formato JSON anterior `<qt_ui>{...}</qt_ui>` continua compatível. Os protocolos internos de plano e ferramenta são removidos do texto visível, inclusive quando chegam em fragmentos durante o streaming.

O renderer nativo suporta cartões, grelhas, separadores, secções recolhíveis, avisos, tabelas, código, métricas, progresso, passos, gráficos de barras, linhas e circulares, e controlos (botão, campo, slider, caixa, interruptor, lista e escolha única ou múltipla). As ações possíveis são mudar o estado local, copiar, inserir no editor, abrir um ficheiro do projeto, abrir um endereço http(s) e enviar uma mensagem no chat.

Cada bloco aparece no sítio do texto onde o modelo o escreveu. O que a pessoa muda nos controlos é guardado com a mensagem e volta quando a conversa é reaberta. O guia dado ao modelo está em `AgentUiGuide.kt`, e os seus exemplos são compilados nos testes.

### Protocolos e arquitetura da Intelligent UI

O nome **Intelligent UI** no AMATCH STUDIO CODE designa a combinação do protocolo de ferramentas do agente, dos estados de execução e do renderer declarativo QDL. Não é uma implementação do protocolo interno DIL do ChatGPT: esse protocolo não é uma especificação pública que possamos prometer reproduzir exatamente.

O QDL é o formato declarativo local e independente do fornecedor do modelo. A implementação atual inclui:

- Parser para árvore de nós, expressões, declarações de estado, variáveis locais, condicionais e listas repetidas.
- Parser progressivo para conteúdo que chega em streaming, limites de profundidade e quantidade de nós.
- Runtime com estado local por mensagem, handlers de eventos e ações permitidas pelo host.
- Renderer Android nativo para contentores, cartões, callouts, tabelas, código, listas, gráficos simples, progresso, timeline, botões, campos, sliders, checkboxes, switches e seletores.
- Protocolo interno separado para planos do agente e chamadas de ferramentas. As tags de controlo não aparecem como texto normal.

A execução é deliberadamente limitada: não avalia JavaScript, não monta HTML arbitrário, não cria Composables a partir de código enviado pelo modelo e não permite que uma resposta altere o workspace sem passar pelas aprovações da IDE.

**Referências abertas consideradas na auditoria:**

- [A2UI 1.0](https://github.com/a2ui-project/a2ui/blob/main/specification/v1_0/docs/a2ui_protocol.md) é uma especificação JSON para descrever interfaces por mensagens incrementais, separando estrutura visual e dados.
- [AG-UI 1.0](https://github.com/ag-ui-protocol/ag-ui) é um protocolo de eventos para ligar agentes a aplicações, cobrindo ciclo de execução, texto, chamadas de ferramentas, estado, atividade, subagentes e aprovações.
- [MCP](https://modelcontextprotocol.io/specification/2026-07-28/server/tools) normaliza ferramentas e contexto disponíveis para modelos; não define por si só a aparência do renderer.

A2UI descreve a interface que o agente quer apresentar; AG-UI transporta eventos da execução do agente; MCP fornece ferramentas e contexto. São conceitos complementares, não três nomes para o mesmo protocolo. O AMATCH usa atualmente QDL e eventos internos. Ainda não anuncia compatibilidade A2UI/AG-UI. Um adaptador futuro deve converter apenas componentes suportados pelo catálogo nativo e manter a mesma política de permissões.

### Voz

O botão do microfone dita para a caixa de texto. Quem transcreve escolhe-se em + > Microfone:

- **Pela internet**: frase a frase, na API `/audio/transcriptions` da OpenAI (`gpt-4o-mini-transcribe`) ou da Groq (`whisper-large-v3-turbo`), com a chave que já está em Provedores de IA. A voz não é enviada a mais nenhum serviço, e o ecrã diz para qual vai.
- **Voz do Android**: o reconhecimento que vem com o telemóvel. Recomeça sozinho depois de cada pausa.
- **Sem internet**: motor sherpa-onnx e modelo FastConformer português, cerca de 117 MB descarregados à parte e conferidos por SHA-256. Só existe para português.

Sem escolha, usa a primeira que estiver pronta: internet, modelo descarregado, Android. Uma escolha feita nunca é trocada por outra.

Erros de palavras em 18 gravações sintéticas curtas em português, metade com ruído (196 palavras, num computador): Parakeet v3 de 488 MB, 5 %; FastConformer português, 17 % (4 % sem termos de programação); Nemotron 3 Nano Omni pelo chat da NVIDIA, cerca de 36 %, por isso não é usado. A OpenAI, a Groq e a voz do Android não foram medidas, nem vozes reais.

O Parakeet das versões anteriores já não se descarrega, mas quem o tem continua a usá-lo.

## Requisitos e limitações externas

- A pesquisa nativa OpenAI usa `https://api.openai.com/v1/responses`; Anthropic usa a ferramenta server-side `web_search` da Messages API; xAI usa `https://api.x.ai/v1/responses` com o tool `web_search`.
- Para provedores OpenAI-compatible que não tenham pesquisa nativa integrada, o Brave Search é opcional e exige uma chave separada. A chave é cifrada no Android Keystore e não é enviada ao fornecedor do modelo. A ativação do plano Brave exige método de pagamento; os créditos incluídos e preços podem mudar. Consulta as condições atuais antes de ativar.
- Não existe ainda adaptador nativo Gemini/Google Search Grounding. Outros gateways OpenAI-compatible podem usar o adaptador Brave se o utilizador o configurar.
- As outras operações de chat continuam a funcionar com provedores compatíveis já suportados pelo cliente atual.
- PDF com texto embutido e os formatos listados acima são extraídos localmente; OCR para páginas digitalizadas e imagens ainda não está integrado.
- A geração de PDF é uma saída A4 simples a partir do texto estruturado; não é ainda um motor de publicação com paginação tipográfica avançada, tabelas complexas, imagens ou cabeçalhos/rodapés personalizados.

## Princípios de segurança

1. A chave do fornecedor continua cifrada no Android Keystore.
2. Paths das ferramentas de workspace são relativos à raiz, passam por canonicalização e rejeitam links simbólicos; árvores com credenciais sensíveis são bloqueadas.
3. Ficheiros de credenciais, keystores, chaves privadas, `.env` e `local.properties` são excluídos ou protegidos.
4. Escritas, PDFs, pastas e operações de árvore são propostas até aprovação explícita; remoções são recuperáveis.
5. O build solicitado pelo agente não inicia instalação do APK.
6. As chaves OpenAI, Anthropic e xAI só são enviadas aos respetivos hosts oficiais. A chave Brave só é enviada a `api.search.brave.com`; gateways personalizados não recebem as chaves de pesquisa nativa.
7. Conteúdo retornado por uma skill ou por uma página Web não pode sobrepor estas regras.

## Próximos passos para paridade maior

- Referências mais precisas a páginas/linhas na análise de documentos Office e trechos; o PDF com texto embutido já é extraído por página e recebe marcadores `[PDF page N]`, sem OCR.
- Importar/exportar skills, validação de metadados mais completa e seleção manual de skills.
- Mais ferramentas do projeto (testes disponíveis, inspeção de build, procura de símbolos) e integração com diagnósticos.
- Terminar comparação visual com CodeAssist em ecrãs reais, densidades e escalas de fonte diferentes.

## Prévia da app

O botão **Prévia** corre a app do projeto dentro da IDE, sem a instalar (`app/.../preview/`). O APK Debug é carregado
num processo à parte (`:previa`) com as suas classes, bibliotecas C++ e recursos; as janelas dele aparecem numa moldura
com vários tamanhos de ecrã, rotação, tema escuro e letra grande. Uma falha da app fecha a prévia e o erro aparece na IDE.

Limites: não é um Android completo. Serviços, `ContentProvider`, permissões que a IDE não tenha e apps só em C++
(`NativeActivity`) precisam da app instalada. O código corre com o acesso da IDE, tal como o terminal: só abrir projetos de confiança.

Num ficheiro XML com cores ou um ícone vetorial, a Prévia mostra logo o recurso, sem compilar. As imagens abrem ao tocar nelas.
