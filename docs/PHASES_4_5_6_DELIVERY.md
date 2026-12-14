# AMATCH Studio Code — fases 4, 5 e 6

Este documento é o registo de implementação. Uma funcionalidade só passa a concluída depois de existir implementação utilizável e validação no Android; uma tela ou deteção de binário não contam como implementação completa.

## Fase 4 — Ferramentas de desenvolvimento

### Entregue nesta iteração
- Novo ecrã Ferramentas de desenvolvimento ligado às Configurações.
- Painel Git inicial: deteta o executável Git nas localizações privadas conhecidas e consulta `git status --short --branch` no projeto aberto.
- Painel Logcat ligado ao fluxo já existente da IDE. O filtro atual limita-se ao PID do próprio AMATCH Studio Code, conforme as restrições normais do Android.
- Diagnóstico inicial de LLDB e acesso direto ao gestor de SDKs/toolchains já existente.
- Operações Git mutáveis não são executadas automaticamente; commits, reset e checkout exigem implementação explícita e confirmação do utilizador.

### Ainda por concluir
- Instalação/atualização do Git e gestão de credenciais.
- Histórico, diff por ficheiro, staging, commit, branches, merge, push e pull.
- Logcat com filtros configuráveis, níveis, tags e exportação.
- Debugger funcional com LLDB, breakpoints, stepping, variáveis, símbolos e attach.
- Gestão de SDKs por versão, licenças, componentes e validação de integridade.

## Fase 5 — Agentes e orquestração avançada

### Entregue nesta iteração
- O plano do agente apresenta estados por etapa: pendente, em execução, executada, falhada ou à espera de aprovação.
- Nova ferramenta `verify_file`: valida existência, tamanho e SHA-256 de um caminho do workspace, recusando ficheiros protegidos.
- Nova ferramenta `git_status`: consulta estado do repositório e `git diff --check`, sem executar alterações Git.
- Delegação opcional `delegate_analysis` para outro provedor/modelo já configurado, disponível apenas com Auto ativo. A subtarefa é estritamente de leitura/análise e devolve resultados ao agente principal; não altera ficheiros.
- O agente principal continua responsável por implementar, rever e validar as conclusões da subanálise.
- A continuidade de tarefas, histórico, fallback sequencial de agentes CLI e fallback de provedores API antes de receber output já existiam; foram ligados a checkpoints e indicadores de etapa.

### Ainda por concluir
- Distribuição paralela de múltiplas subtarefas com dependências explícitas. A delegação adicionada nesta iteração é uma subanálise individual, não um executor paralelo geral.
- DAG de tarefas, limites de concorrência, cancelamento por subtarefa e agregação de resultados.
- Validação automática pós-alteração por testes, build, diff e critérios de aceitação.
- Recuperação de falhas com retry por classe de erro, checkpoints restauráveis e rollback seguro.
- Relatório final estruturado que distinga alterações aplicadas, verificadas e pendentes.

## Fase 6 — Experiência completa

### Entregue nesta iteração
- Anexos de documentos diretamente no chat por seletor Android.
- Extração local de PDF, DOCX, XLSX, PPTX, TXT, MD, CSV, JSON, XML, HTML e ficheiros de código suportados. O documento original não é enviado a um serviço de extração; o texto extraído é incluído no contexto do pedido quando o utilizador envia a mensagem.
- Limites de segurança/recursos: documento de entrada até 15 MB; PDF até 80 páginas; texto extraído até 72.000 caracteres; extração ZIP Office até 24 MB descomprimidos.
- Entrada de voz por reconhecimento Android com resultados parciais em português (pt-PT), preferindo modo offline quando o serviço do dispositivo o suporta. Se o reconhecimento Android não estiver disponível, mantém-se o gravador local e a transcrição pelo provedor configurado.
- Leitura em voz alta das respostas com TextToSpeech do dispositivo, com ação para iniciar/parar.
- Novo componente Intelligent UI `progress`, com valor limitado entre 0 e 100; permanecem disponíveis callout, cards, table, checklist e chart.

### Ainda por concluir
- Conversa full-duplex em tempo real, com streaming contínuo de áudio de entrada/saída, deteção de fim de fala, interrupções e cancelamento coordenado. A entrada parcial e o TTS atual são componentes separados, não uma sessão de voz em tempo real completa.
- OCR para PDFs digitalizados e imagens; extração de tabelas/layouts complexos e conteúdos incorporados em documentos.
- Análise estruturada de documentos com referências a página/slide/folha e preservação de tabelas/formatação.
- Intelligent UI com mais tipos de componentes, acessibilidade completa, ações mais ricas e fallback consistente.
- Polimento de navegação, estados vazios, adaptação a ecrãs pequenos e testes de acessibilidade.

## Critérios de aceitação globais
1. Compilar Debug, Release assinado e AAB.
2. Executar testes unitários e instrumentados relevantes.
3. Validar no Android real; CI não substitui teste de dispositivo.
4. Não apresentar como concluída uma função que apenas tenha interface, deteção ou placeholder.
5. Preservar `applicationId=com.qtcm` até existir um plano de migração de dados e assinatura.
