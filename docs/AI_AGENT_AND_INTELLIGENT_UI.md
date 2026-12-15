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
| `create_pdf` | Gera PDF A4 local | Exige aprovação humana; destino dentro do projeto |
| `build_project` | Chama o motor QBuild/ProjectBuilder Debug ou Release | Não instala automaticamente; Release exige keystore configurada |
| `run_terminal_command` | Executa um comando no diretório do projeto | Mostra comando e pasta; exige aprovação explícita; timeout de 30 s e saída limitada; sem root |
| `create_project` | Cria projeto na biblioteca global com um dos modelos incluídos | Só na raiz global Projects; não cria um projeto dentro de outro |
| `verify_file`, `git_status` | Confirma existência/hash e estado Git | Somente leitura; não afirma que hash prova correção |
| `delegate_analysis`, `delegate_analyses` | Envia análise independente a outros modelos configurados | Somente leitura; Auto ativo; no máximo duas chamadas em simultâneo |
| `web_search` | Pesquisa usando OpenAI Responses API + ferramenta `web_search` | Apenas API oficial OpenAI; não confia que gateways Chat Completions suportem Responses |

O agente recebe o resultado de cada ferramenta antes de continuar. O build devolve o resumo e log limitado ao modelo para que este possa explicar falhas ou propor uma correção. Um comando de terminal só é executado depois de a pessoa rever e aprovar o comando e a pasta de trabalho. O processo corre com as permissões normais da app, sem root; não há execução remota nem instalação silenciosa de APKs.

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

O ditado usa reconhecimento Android com resultados parciais quando está disponível; se faltar um serviço de reconhecimento, o app oferece gravação local e transcrição pelo provedor configurado. A conversa por voz envia o turno reconhecido, lê a resposta e pode reabrir o microfone até a pessoa terminar o modo. A leitura individual de respostas também está disponível.

O fluxo atual é turn-taking, não áudio full-duplex em tempo real. A qualidade, os idiomas e a disponibilidade offline dependem dos serviços instalados no Android e exigem validação em aparelho. Não há um backend Realtime/WebRTC com credenciais efémeras.

## Requisitos e limitações externas

- Pesquisa Web e transcrição de voz exigem uma conta/chave OpenAI e podem gerar custos conforme o uso do serviço.
- Pesquisa Web usa `https://api.openai.com/v1/responses`. A configuração do provedor deve usar um modelo que aceite a ferramenta `web_search`; os gateways apenas compatíveis com Chat Completions não ficam automaticamente habilitados.
- As outras operações de chat continuam a funcionar com provedores compatíveis já suportados pelo cliente atual.
- PDF com texto embutido e os formatos listados acima são extraídos localmente; OCR para páginas digitalizadas e imagens ainda não está integrado.
- A geração de PDF é uma saída A4 simples a partir do texto estruturado; não é ainda um motor de publicação com paginação tipográfica avançada, tabelas complexas, imagens ou cabeçalhos/rodapés personalizados.
- A voz atual depende de rede/API para transcrição. Não é offline.

## Princípios de segurança

1. A chave do fornecedor continua cifrada no Android Keystore.
2. Paths das ferramentas de workspace são relativos à raiz e passam por canonicalização.
3. Ficheiros de credenciais, keystores, chaves privadas, `.env` e `local.properties` são excluídos ou protegidos.
4. Escritas e PDFs são propostas até aprovação explícita.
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
