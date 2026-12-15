# Agentes de IA e TUI — AMATCH STUDIO CODE

Estado: primeira camada de integração local e arquitetura de produção. A disponibilidade real de cada CLI depende do sistema operativo, da ABI, da autenticação e das políticas do fornecedor.

## 1. Decisão de produto

O Chat da IDE e o Terminal não têm de usar o mesmo agente:

- Chat da IDE: agente integrado na aplicação através do cliente/API configurado em Definições. Usa as ferramentas de workspace e build disponibilizadas pelo AMATCH STUDIO CODE.
- Terminal/TUI: interface própria para iniciar agentes oficiais externos, como Codex CLI, Claude Code e Antigravity CLI, quando os executáveis estiverem instalados num ambiente compatível.
- Shell: terminal tradicional, independente da TUI.
- Workspace: Chat, Terminal e agentes externos trabalham nos mesmos ficheiros e projetos.

Uma chamada direta à API Anthropic não é o Claude Code. Usar um modelo OpenAI por API não é o Codex CLI. O produto/agente, o modelo e a interface são conceitos diferentes.

## 2. TUI móvel

A TUI do AMATCH STUDIO CODE é uma interface própria. Apresenta:
- seleção de agente;
- deteção do executável;
- projeto/diretório de trabalho;
- sessão de tarefa;
- fluxo de stdout/stderr;
- estado e código de saída;
- envio de instruções e cancelamento;
- registo persistente para transferência de contexto.

A TUI não imita nem substitui o motor de cada fornecedor. O modo headless do amatch recolhe eventos e apresenta a saída do processo. O modo TUI nativo abre o CLI original dentro do PTY/emulador VT do amatch, preservando o fluxo interativo, os atalhos e os diálogos do fornecedor sempre que a implementação do terminal for compatível.

## 3. Adaptadores

| Agente | Entrada implementada | Evolução recomendada |
|---|---|---|
| Codex CLI | codex exec --json e TUI via codex | Codex App Server |
| Claude Code | claude -p --output-format stream-json e TUI via claude | Agent SDK / transporte stream-json bidirecional |
| Antigravity CLI | agy -p e TUI via agy | agy acp / Agent Client Protocol |

Cada fornecedor mantém o seu motor, autenticação, modelo, ferramentas, permissões e histórico. O AMATCH STUDIO CODE deteta os executáveis e invoca os modos oficiais documentados; não tenta reimplementar os agentes.

O adaptador deve conservar os mecanismos de segurança do fornecedor. Não usar flags que desativem sandbox ou aprovações. A existência do executável não prova que está autenticado nem que a ABI é compatível.

## 4. Android local e execução remota

Um binário Linux ARM64 não é automaticamente compatível com Android/Bionic. O Android aplica sandbox, permissões, ABI e limitações próprias. Por isso, a primeira versão só tenta executar um CLI quando encontra o executável no diretório privado files/agents/bin ou no PATH.

Para produção, devem existir dois backends:
1. Local: apenas para CLIs oficialmente compatíveis e comprovados no dispositivo.
2. Remoto: ambiente Linux controlado pelo utilizador, conectado por protocolo autenticado, com diretório de trabalho explícito, streaming, cancelamento, aprovações e isolamento por projeto.

O backend remoto ainda não está implementado. Requer serviço, autenticação, TLS, isolamento, limites de recursos, política de retenção e proteção de credenciais. Não deve ser apresentado como disponível até ser testado.

## 5. Continuidade entre fornecedores

As sessões privadas de Codex, Claude Code e Antigravity não são intercambiáveis. O amatch conserva um registo neutro com:
- objetivo e instruções do utilizador;
- agente anterior e IDs de sessão conhecidos;
- eventos e ferramentas reportadas;
- resumo e código de saída;
- estado da tarefa.

No mesmo fornecedor, o adaptador tenta retomar a sessão nativa quando tem o respetivo ID ou comando de continuação. Entre fornecedores, envia um pacote de continuidade. O agente seguinte deve inspecionar o workspace e o Git antes de continuar.

O pacote não recupera a memória privada nem chain-of-thought do agente anterior. O conteúdo dos ficheiros e o diff atual são a fonte de verdade.

## 6. Chat da IDE

O Chat continua ligado ao provedor/API configurado em Definições. O AiViewModel regista objetivo, resultados de ferramentas e resumo no mesmo armazenamento de continuidade. Se o utilizador passar do Chat para um CLI externo, o novo agente recebe esse contexto operacional. Ao regressar ao Chat, este pode receber o resumo deixado pelo agente externo.

O contexto não é uma fusão de sessões privadas. É um checkpoint operacional que permite retomar o trabalho com verificação do estado real do projeto.

## 7. Segurança

- Não executar comandos destrutivos silenciosamente.
- Não desativar sandbox nem ignorar aprovações.
- Não enviar passwords, tokens, ficheiros .env, credenciais ou keystores ao contexto.
- Mostrar claramente o agente, executável e diretório de trabalho.
- Respeitar as permissões do ambiente onde o CLI está instalado.
- Cancelar e terminar o processo quando o utilizador interrompe a tarefa.
- Limitar a saída guardada e o histórico.
- A autenticação pertence ao fluxo oficial do fornecedor; a UI amatch não recolhe passwords dos agentes.

## 8. Limitações atuais

Implementado nesta alteração:
- catálogo Codex / Claude Code / Antigravity;
- deteção de executáveis locais;
- TUI amatch no Terminal global e no Terminal de projeto;
- invocação headless dos CLIs;
- lançamento das TUIs originais Codex, Claude Code e Antigravity dentro de uma sessão PTY Android;
- recolha de stdout/stderr no modo headless;
- cancelamento do processo;
- armazenamento persistente de continuidade por diretório;
- retomada nativa Codex/Claude quando se consegue obter o ID de sessão;
- continuação da conversa Antigravity com a opção oficial de continuar;
- ligação do Chat API ao mesmo registo.

Ainda não concluído:
- validação visual/funcional da TUI de cada fornecedor em dispositivos Android reais (a PTY e o emulador estão integrados, mas compatibilidade de cada CLI/ABI não é presumida);
- UI de aprovação unificada para todos os protocolos;
- integração Codex App Server;
- transporte bidirecional de controlo do Claude Code;
- cliente ACP completo para Antigravity;
- execução remota Linux;
- instalação/gestão segura de CLIs;
- confirmação da ABI e autenticação em dispositivos Android reais;
- testes de CI e instrumentados após estas alterações.

O Terminal abre os TUIs originais dos fornecedores numa PTY Android independente; o modo headless continua disponível para tarefas não interativas. A compatibilidade de cada CLI, ABI, autenticação e ciclo de vida precisa de validação no dispositivo, e os protocolos de controlo específicos dos fornecedores continuam limitados ao suporte de cada CLI.

## 9. Critérios de aceitação

1. Chat API e TUI externa permanecem interfaces distintas.
2. O Terminal oferece shell e agentes no workspace global e em projetos abertos.
3. Só apresenta um CLI como disponível quando encontra um executável.
4. Um executável encontrado não é apresentado como autenticado.
5. O mesmo agente pode retomar a sessão nativa quando existe um identificador suportado.
6. Outro fornecedor recebe um checkpoint e inspeciona os ficheiros reais antes de prosseguir.
7. Cancelar termina o processo sempre que o sistema permitir.
8. O histórico de continuidade sobrevive ao reinício da aplicação.
9. Nenhuma etapa é marcada como verificada sem resultado observado.
