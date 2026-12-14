# AMATCH Studio Code — fases 4, 5 e 6

Este documento é o registo de implementação. Uma funcionalidade só passa a concluída depois de existir implementação utilizável e validação no Android; uma tela ou uma deteção de binário não contam como implementação completa.

## Fase 4 — Ferramentas de desenvolvimento

### Entregue nesta iteração
- Novo ecrã Ferramentas de desenvolvimento ligado às Configurações.
- Painel Git inicial: deteta o executável Git nas localizações privadas conhecidas e consulta `git status --short --branch` no projeto aberto.
- Painel Logcat ligado ao fluxo já existente da IDE. O filtro atual limita-se ao PID do próprio AMATCH Studio Code, conforme as restrições normais do Android.
- Diagnóstico inicial de LLDB e acesso direto ao gestor de SDKs/toolchains já existente.
- Operações Git mutáveis não são executadas automaticamente; commits, reset e checkout exigem uma implementação explícita e confirmação do utilizador.

### Ainda por concluir
- Instalação/atualização do Git e gestão de credenciais.
- Histórico, diff por ficheiro, staging, commit, branches, merge, push e pull.
- Logcat com filtros configuráveis, níveis, tags e exportação.
- Debugger funcional com LLDB, breakpoints, stepping, variáveis, símbolos e attach.
- Gestão de SDKs por versão, licenças, componentes e validação de integridade.

## Fase 5 — Agentes e orquestração avançada

### Base existente
- Orquestrador local heurístico, sem serviço externo de routing.
- Integração com agentes externos e continuidade de tarefas entre sessões.
- Histórico de tarefas e eventos operacionais.

### Ainda por concluir
- Plano estruturado com tarefas e dependências.
- Execução por etapas com checkpoints e aprovações para ações destrutivas.
- Delegação paralela quando as tarefas forem independentes.
- Validação automática por testes, build, análise de diffs e critérios de aceitação.
- Recuperação de falhas com diagnóstico, retry limitado e rollback seguro.
- Relatório final que distinga alterações aplicadas, verificadas e pendentes.

## Fase 6 — Experiência completa

### Base existente
- Gravador de voz nativo.
- Geração local de PDF.
- Componentes Intelligent UI e renderização de respostas estruturadas.

### Ainda por concluir
- Voz em tempo real bidirecional, com streaming, cancelamento e tratamento de interrupções.
- Pipeline robusto de análise de PDF/DOCX/XLSX/PPTX, com extração local e limites de tamanho.
- Intelligent UI com estados de carregamento/erro, acessibilidade, ações reais e fallback textual.
- Polimento de navegação, estados vazios, adaptação a ecrãs pequenos e testes de acessibilidade.

## Critérios de aceitação globais
1. Compilar Debug, Release assinado e AAB.
2. Executar testes unitários e instrumentados relevantes.
3. Validar no Android real; CI não substitui teste de dispositivo.
4. Não apresentar como concluída uma função que apenas tenha interface, deteção ou placeholder.
5. Preservar `applicationId=com.qtcm` até existir um plano de migração de dados e assinatura.
