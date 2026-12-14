# Agente, Skills, voz e Intelligent UI

## O que está implementado

### Ciclo do agente

O agente usa o modelo configurado pelo utilizador e executa um ciclo de respostas/ferramentas com limite de seis rondas de ferramentas por pedido. Para tarefas com várias etapas, pode devolver um plano estruturado através de `<qt_agent_plan>`; o aplicativo apresenta esse plano no ecrã e continua a execução quando o modelo devolve apenas o plano.

Ferramentas ligadas à aplicação:

| Ferramenta | Ação real | Proteções |
|---|---|---|
| `list_files` | Lista ficheiros do projeto | Exclui pastas de build, VCS, cache e ficheiros sensíveis |
| `read_file` | Lê um ficheiro de texto | Caminho relativo, dentro do projeto; bloqueia credenciais e binários |
| `search_files` | Procura texto no workspace | Limites de ficheiros e resultados; mascara possíveis segredos |
| `write_file` | Propõe criar/substituir um ficheiro | Exige aprovação humana; rejeita caminhos fora do projeto |
| `create_pdf` | Gera PDF A4 local | Exige aprovação humana; destino dentro do projeto |
| `build_project` | Chama o motor QBuild/ProjectBuilder Debug ou Release | Não instala automaticamente; Release exige keystore configurada |
| `web_search` | Pesquisa usando OpenAI Responses API + ferramenta `web_search` | Apenas API oficial OpenAI; não confia que gateways Chat Completions suportem Responses |

O agente recebe o resultado de cada ferramenta antes de continuar. O build devolve o resumo e log limitado ao modelo para que este possa explicar falhas ou propor uma correção. Não há execução de comandos arbitrários de shell, execução remota de scripts, acesso geral ao sistema de ficheiros ou instalação silenciosa de APKs.

### Skills

As skills ficam em `files/agent-skills/<nome>/SKILL.md`, com front matter YAML simples (`name` e `description`) e instruções Markdown. As seis skills integradas são:

- `web-research`
- `android-development`
- `code-review`
- `document-analysis`
- `pdf-creator`
- `skill-creator`

O agente carrega até três skills cujo nome/descrição correspondam ao texto da tarefa. O Skill Creator guarda skills locais novas. O formato é inspirado no padrão de skills em Markdown, mas o carregamento atual é local e por correspondência de palavras; ainda não implementa descoberta por rede, dependências, scripts executáveis, subagentes ou permissões específicas por skill.

### Intelligent UI

O modelo pode devolver um bloco `<qt_ui>{...}</qt_ui>`. O renderer nativo suporta:

- `callout`: aviso, informação ou estado de sucesso;
- `cards`: cartões com ação segura de copiar ou inserir texto;
- `table`: tabela com cabeçalhos e linhas;
- `checklist`: itens interativos com estado local;
- `chart`: gráfico horizontal simples com valores numéricos.

O texto Markdown e os blocos de código continuam a ser apresentados. O renderer valida e limita tamanhos/quantidades antes de criar os elementos. Isto é uma primeira camada de Intelligent UI adaptativa; ainda não é um clone da UI dinâmica do ChatGPT, nem inclui mapas, gráficos complexos, formulários arbitrários, execução de ações externas, estado persistido em todas as threads ou todos os componentes disponíveis no ChatGPT.

### Voz

A captura usa `MediaRecorder` dentro do próprio app, com permissão Android de microfone pedida em tempo de execução. Não abre `RecognizerIntent`, Google app nem popup de ditado externo. O ficheiro M4A temporário é enviado à API oficial OpenAI `/audio/transcriptions` com `gpt-transcribe`; após sucesso ou falha é apagado. O texto reconhecido regressa ao campo de mensagem para revisão e envio.

Este fluxo é **gravar → transcrever → rever → enviar**, não conversa de voz contínua. Não inclui ainda saída de áudio generativa própria, interrupções, deteção de fim de fala, streaming de voz bidirecional ou modo mãos-livres. Uma experiência próxima do ChatGPT Voice requer integração Realtime/WebRTC e um backend de confiança que emita credenciais efémeras; não se deve colocar uma chave API permanente no APK. O antigo botão de TextToSpeech Android foi removido da conversa para não simular essa experiência.

## Requisitos e limitações externas

- Pesquisa Web e transcrição de voz exigem uma conta/chave OpenAI e podem gerar custos conforme o uso do serviço.
- Pesquisa Web usa `https://api.openai.com/v1/responses`. A configuração do provedor deve usar um modelo que aceite a ferramenta `web_search`; os gateways apenas compatíveis com Chat Completions não ficam automaticamente habilitados.
- As outras operações de chat continuam a funcionar com provedores compatíveis já suportados pelo cliente atual.
- A análise de documentos é limitada ao conteúdo de texto que o aplicativo consegue ler. O extrator de PDF/OCR ainda não está implementado; não declarar PDF analisado se não houver texto extraído.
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
- Terminar comparação visual com CodeAssist em ecrãs reais, densidades e escalas de fonte diferentes.
