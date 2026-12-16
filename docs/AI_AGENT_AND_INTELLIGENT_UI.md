# Agente, Skills, voz e Intelligent UI

## O que está implementado

### Ciclo do agente

O agente usa o modelo configurado pelo utilizador e executa um ciclo de respostas/ferramentas com limite de seis rondas de ferramentas por pedido. Para tarefas com várias etapas, pode devolver um plano estruturado através de `<qt_agent_plan>`; o aplicativo apresenta esse plano no ecrã e continua a execução quando o modelo devolve apenas o plano.

Ferramentas ligadas à aplicação:

| Ferramenta | Ação real | Proteções |
|---|---|---|
| `list_files` | Lista ficheiros do projeto | Exclui pastas de build, VCS, cache e ficheiros sensíveis |
| `read_file` | Lê um ficheiro de texto | Caminho relativo, dentro do projeto; bloqueia credenciais e binários |
| `open_file` | Abre um ficheiro de texto no editor da IDE | Só dentro do projeto; bloqueia credenciais, binários e ficheiros grandes |
| `search_files` | Procura texto no workspace | Limites de ficheiros e resultados; mascara possíveis segredos |
| `write_file` | Propõe criar/substituir um ficheiro | Exige aprovação humana; rejeita caminhos fora do projeto |
| `create_directory` | Cria pastas, incluindo caminhos aninhados | Exige aprovação humana; atualiza a árvore após sucesso |
| `rename_path`, `move_path`, `copy_path` | Renomeia, move ou copia ficheiros e pastas | Exige aprovação; valida toda a árvore, rejeita links simbólicos e destinos existentes |
| `delete_path` | Remove um item da árvore | Exige aprovação; move para recuperação privada em vez de apagar definitivamente |
| `create_pdf` | Gera PDF A4 local | Exige aprovação humana; destino dentro do projeto |
| `build_project` | Chama o motor QBuild/ProjectBuilder Debug ou Release | Não instala automaticamente; Release exige keystore configurada |
| `run_terminal_command` | Executa um comando no diretório do projeto | Mostra comando e pasta; exige aprovação explícita; timeout de 30 s e saída limitada; sem root |
| `create_project` | Cria projeto na biblioteca global com um dos modelos incluídos | Só na raiz global Projects; não cria um projeto dentro de outro |
| `verify_file`, `git_status` | Confirma existência/hash e estado Git | Somente leitura; não afirma que hash prova correção |
| `delegate_analysis`, `delegate_analyses` | Envia análise independente a outros modelos configurados | Somente leitura; Auto ativo; no máximo duas chamadas em simultâneo |
| `web_search` | Pesquisa nativa OpenAI Responses, pesquisa nativa Anthropic ou Brave Search como adaptador independente | OpenAI e Anthropic usam os respetivos endpoints oficiais; os outros modelos compatíveis podem usar Brave quando uma chave própria está configurada. As fontes devolvidas são preservadas como citações |

O agente recebe o resultado de cada ferramenta antes de continuar. Por padrão, o contexto do projeto contém um mapa limitado de caminhos, não o conteúdo integral dos ficheiros; o agente usa `list_files`, `search_files` e `read_file` conforme a tarefa. O utilizador pode anexar documentos ou ativar explicitamente o contexto do ficheiro atual. Escritas, criação de pastas, renomeação, movimentação, cópia e remoção exigem aprovação. Remoções vão para uma área privada de recuperação, não são destruição imediata. O build devolve resumo e log limitado para análise. Um comando de terminal só é executado depois da pessoa rever e aprovar o comando e a pasta de trabalho. O processo corre com permissões normais da app, sem root; não há execução remota nem instalação silenciosa de APKs.

### Skills

As skills ficam em `files/agent-skills/<nome>/SKILL.md`, com front matter YAML simples (`name` e `description`) e instruções Markdown. As seis skills integradas são:

- `web-research`
- `android-development`
- `code-review`
- `document-analysis`
- `pdf-creator`
- `skill-creator`

O agente carrega até três skills cujo nome/descrição correspondam ao texto da tarefa. O Skill Creator guarda skills locais novas. O formato é inspirado no padrão de skills em Markdown, mas o carregamento atual é local e por correspondência de palavras; ainda não implementa descoberta por rede, dependências, scripts executáveis, subagentes ou permissões específicas por skill.

### Conversa e Intelligent UI

O chat ocupa o ecrã completo dentro do workspace, adapta-se ao tema selecionado na IDE e preserva a navegação de retorno. O campo aceita Enter para enviar e Shift+Enter para uma nova linha. Os blocos de código mantêm linguagem, numeração, realce, cópia, seleção, expansão, scroll horizontal e inserção/substituição no editor mediante confirmação.

O modelo pode devolver QDL nativo dentro de `<qtui>...</qtui>`; o formato JSON anterior `<qt_ui>{...}</qt_ui>` continua compatível. Os protocolos internos de plano e ferramenta são removidos do texto visível, inclusive quando chegam em fragmentos durante o streaming.

O renderer nativo suporta:

- conteúdo e headings, cartões, callouts, tabelas e blocos de código;
- checklist, métricas, progresso, timeline e passos;
- gráficos horizontais e controlos de formulário como botão, campo, slider, checkbox, switch e select;
- ações de copiar, inserir no editor mediante confirmação e iniciar um novo turno do chat.

O texto Markdown e os blocos de código continuam a ser apresentados. O renderer valida e limita tamanhos/quantidades antes de criar elementos e adapta cores ao tema atual da IDE. É uma implementação local baseada no catálogo QDL do projeto; não usa nem reproduz um protocolo privado do ChatGPT. Mapas, gráficos complexos, formulários arbitrários e o estado de cada controlo não são persistidos em todas as conversas.

### Voz

A entrada usa o `SpeechRecognizer` do Android e não uma API de transcrição exclusiva do fornecedor do chat. Quando o serviço de voz disponibiliza resultados parciais, o texto aparece e pode ser editado no próprio campo; o controlo à direita passa de microfone para enviar assim que existe texto. O botão `+` concentra anexos e ações/contexto do chat. O utilizador pode parar o ditado e rever o texto antes de enviar.

Não há modo Live, leitura automática da resposta ou resposta falada. O reconhecimento pode depender do serviço de voz configurado no Android e da rede; `EXTRA_PREFER_OFFLINE` é apenas uma preferência, não uma garantia de funcionamento offline. A qualidade e os idiomas dependem do serviço do dispositivo. Não há um backend Realtime/WebRTC com credenciais efémeras.

## Requisitos e limitações externas

- A pesquisa nativa OpenAI usa `https://api.openai.com/v1/responses`; a pesquisa nativa Anthropic usa a ferramenta server-side `web_search` da Messages API.
- Para provedores OpenAI-compatible que não tenham pesquisa nativa integrada, o Brave Search é opcional e exige uma chave separada. A chave é cifrada no Android Keystore e não é enviada ao fornecedor do modelo. A ativação do plano Brave exige método de pagamento; os créditos incluídos e preços podem mudar. Consulta as condições atuais antes de ativar.
- O reconhecimento de voz é delegado ao serviço de voz Android e não depende do fornecedor do modelo de chat. A disponibilidade de resultados parciais e offline varia por dispositivo.
- Não existe ainda adaptador nativo Gemini/Google Search Grounding nem xAI; esses provedores podem usar o adaptador Brave se o utilizador o configurar.
- As outras operações de chat continuam a funcionar com provedores compatíveis já suportados pelo cliente atual.
- PDF com texto embutido e os formatos listados acima são extraídos localmente; OCR para páginas digitalizadas e imagens ainda não está integrado.
- A geração de PDF é uma saída A4 simples a partir do texto estruturado; não é ainda um motor de publicação com paginação tipográfica avançada, tabelas complexas, imagens ou cabeçalhos/rodapés personalizados.
- A voz atual depende de rede/API para transcrição. Não é offline.

## Princípios de segurança

1. A chave do fornecedor continua cifrada no Android Keystore.
2. Paths das ferramentas de workspace são relativos à raiz, passam por canonicalização e rejeitam links simbólicos; árvores com credenciais sensíveis são bloqueadas.
3. Ficheiros de credenciais, keystores, chaves privadas, `.env` e `local.properties` são excluídos ou protegidos.
4. Escritas, PDFs, pastas e operações de árvore são propostas até aprovação explícita; remoções são recuperáveis.
5. O build solicitado pelo agente não inicia instalação do APK.
6. Pesquisa Web é restrita ao host oficial para não enviar a chave da OpenAI a hosts personalizados.
7. Conteúdo retornado por uma skill ou por uma página Web não pode sobrepor estas regras.

## Próximos passos para paridade maior

- Backend de sessão efémera + WebRTC para voz contínua bidirecional.
- Extração segura de texto PDF/DOCX/XLSX e análise com referências a páginas/linhas.
- Importar/exportar skills, validação de metadados mais completa e seleção manual de skills.
- Aprovação por categoria, histórico de ações, undo/checkpoints e recuperação depois de falhas.
- Mais ferramentas do projeto (testes disponíveis, inspeção de build, procura de símbolos) e integração com diagnósticos.
- Renderers adicionais e melhores ações para Intelligent UI, com persistência da interação.
- Aprovação agrupada, histórico navegável das ações e retomada automática do ciclo do modelo depois de cada aprovação.
- Terminar comparação visual com CodeAssist em ecrãs reais, densidades e escalas de fonte diferentes.
