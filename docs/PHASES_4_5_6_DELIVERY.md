# AMATCH STUDIO CODE — fases 4, 5 e 6

Este documento é o registo de implementação. Uma funcionalidade só passa a concluída depois de existir implementação utilizável e validação no Android; uma tela ou deteção de binário não contam como implementação completa.

## Fase 4 — Debugging, Logcat, Git, SDKs e ferramentas

### Implementado
- Painel de desenvolvimento integrado nas Configurações.
- Git local: estado/branch, histórico recente, resumo e diff, staging por ficheiro e global, unstage, commit e criação/mudança de branches.
- Push e Pull --ff-only para origin, com confirmação antes da operação, timeout e prompts interativos desativados.
- Proteções para caminhos fora do workspace e ficheiros tipicamente sensíveis (.env, local.properties, keystores, certificados, tokens e credenciais). É possível retirar um ficheiro sensível do staging para recuperar de uma adição acidental; o commit continua bloqueado.
- Redação de credenciais embutidas em URLs de remotos apresentados na UI.
- Logcat do próprio processo Android, com filtro de texto/nível, limpar, parar e exportar.
- Diagnóstico de SDKs/ferramentas instaladas, versões executáveis e caminhos reais: Clang, JDK, javac, Git, LLDB, lldb-server, CMake, AAPT2, D8, apksigner e android.jar.
- Sessão LLDB interativa em PTY para um binário dentro do workspace, após validar o caminho e o executável. O utilizador pode usar comandos LLDB para breakpoints, execução, stepping, variáveis e stack trace.

### Limites explícitos
- O Logcat está filtrado para o PID do próprio AMATCH STUDIO CODE. Android normalmente restringe a leitura de logs de outras aplicações.
- Attach a processos externos não é garantido: depende de debuggable, permissões e regras ptrace do Android. A sessão LLDB implementada é para binários do workspace, não um depurador universal de qualquer processo.
- A gestão instalada verifica a plataforma Android atualmente empacotada (API 36) e as toolchains privadas. Não há ainda um gestor multi-versão de plataformas Android, licenças SDK e side-by-side NDK.
- Git Merge/Rebase e um gestor próprio de credenciais/SSH ainda não foram implementados. Push/Pull usam os helpers e credenciais Git já configurados no aparelho.

## Fase 5 — Agentes e orquestração avançada

### Implementado
- Planeamento apresentado por etapas com estados pendente, em execução, concluída, falhada e à espera de aprovação.
- Ferramentas verify_file (existência, tamanho e SHA-256) e git_status/git diff --check (leitura).
- Delegação delegate_analysis e delegate_analyses: 2–3 subanálises independentes, concorrência máxima de duas chamadas, usando provedores API já configurados. Delegados recebem contexto de leitura limitado e não podem gravar ficheiros.
- Agente principal continua responsável pela síntese, alterações e validação.
- Fallback sequencial entre provedores API antes de receber output e entre CLIs externos autenticados quando são detetados limites/indisponibilidade recuperáveis.
- Continuidade e histórico de tarefas, checkpoints Git e eventos de delegação/execução.
- Escritas do agente continuam sujeitas a aprovação. Antes de substituir ficheiro existente é criada uma cópia de recuperação privada; após gravar é verificado o conteúdo ou reaberto o PDF, e calcula-se SHA-256. Falhas tentam restaurar a versão anterior.

### Limites explícitos
- A delegação paralela atual é para análise/revisão de leitura, não para múltiplos agentes alterarem ficheiros simultaneamente.
- Ainda não existe um DAG geral de tarefas com dependências arbitrárias, concorrência configurável por utilizador, rollback transacional de múltiplos ficheiros ou recuperação de toda e qualquer classe de falha.
- O build, git diff --check e hash de ficheiro são verificações reais, mas não substituem testes semânticos e critérios de aceitação específicos de cada projeto.
- Aprovações interrompem o ciclo da chamada atual; a continuação de uma tarefa multi-etapa depois de várias aprovações ainda necessita de um executor durável.

## Fase 6 — Voz, documentos, Intelligent UI e acabamento

### Implementado
- Anexar documentos no chat. Extração local de PDF, DOCX, XLSX, PPTX, TXT, MD, CSV, JSON, XML, HTML e ficheiros de código suportados. O ficheiro original é lido localmente; o texto extraído é incluído no contexto quando a mensagem é enviada ao provedor escolhido.
- Limites de recursos: entrada até 15 MB, PDF até 80 páginas, texto até 72.000 caracteres, ZIP Office até 24 MB descomprimidos e 500 entradas. Os parsers XML desativam processamento de document type declarations. PDF mantém marcadores de página; PPTX mantém marcadores de slide.
- Ditado em português com resultados parciais do serviço de reconhecimento Android; modo offline é preferência, se o serviço instalado suportar. Se não houver recognizer, existe fallback para gravação local e transcrição pelo provedor configurado.
- Modo de conversa por voz com envio automático do turno reconhecido, leitura da resposta e reabertura do microfone após a síntese. Existe controlo para terminar o modo.
- Leitura individual de respostas com TextToSpeech.
- Intelligent UI: callout, cards, table, checklist, chart, progress, métricas, timeline e estado. Payloads são limitados e as ações de cards só permitem inserir ou copiar.
- Testes unitários para parsing de métricas/timeline/status/progresso e testes Git para staging, commits, branches, path traversal e proteção de segredos.

### Limites explícitos
- O modo de voz atual é turn-taking (reconhecer → enviar → ouvir resposta → reconhecer). Não é full-duplex com streaming contínuo de áudio em simultâneo.
- OCR para PDFs digitalizados/imagens ainda não está integrado. PDFs com texto embutido funcionam; PDF protegido por palavra-passe é recusado.
- XLSX/PPTX/DOCX são extraídos como texto. Não se preservam integralmente fórmulas, gráficos, layout, tabelas complexas, imagens, notas do apresentador ou formatação.
- O reconhecimento e a síntese de voz dependem dos serviços/idiomas instalados no Android e precisam de validação no dispositivo físico.
- Acessibilidade e polimento visual abrangentes ainda precisam de uma ronda de testes em ecrãs e configurações Android diferentes.

## Critérios de aceitação globais
1. Compilar Debug, Release assinado e AAB.
2. Executar testes unitários e instrumentados relevantes.
3. Validar no Android real; CI não substitui teste de dispositivo.
4. Não apresentar como concluída uma função que apenas tenha interface, deteção ou placeholder.
5. O applicationId atual é `com.amatch`; mantê-lo estável após publicar, pois uma mudança futura exige migração de dados e assinatura.

## Revisão estática do workspace de 17/12/2026

- Foi corrigido o ciclo de vida dos subprocessos de autenticação e compatibilidade (`--version`) dos CLIs: timeout/falhas encerram-nos e interrupções são propagadas com a flag da thread restaurada. Ainda aguarda CI.
- A criação de tipos Java/Kotlin e XML básico em `res/layout`/`res/values` está no diff atual. Não foi validada por build Android.
- O diff atual inclui o ZIP oficial do compilador Kotlin 2.5.0 no APK via asset gerado e checksum fixo (~87,3 MB de asset); plugin Compose e bibliotecas continuam baixados no setup opcional. CI ainda precisa confirmar a tarefa, extração e tamanho final.
- O diff atual inclui o núcleo documental C++20, tokenização, completions e uma engine limitada de gramáticas/temas por escopo. O workflow contém testes host e um teste instrumentado JNI que verifica scope e cor de tema, mas ainda não foi executado. O conjunto de assets agora cobre regras comuns para C, C++, Java, Kotlin, Python, CMake, Gradle Groovy, JSON, XML/HTML, YAML, TOML, Markdown, Properties/INI, Shell, Makefile, JavaScript, TypeScript, CSS/SCSS/Less e SQL. A engine usa `std::regex` ECMAScript e não oferece compatibilidade completa com TextMate/Oniguruma. `EditText` ainda executa desenho, layout, seleção e IME; não há validação CI/aparelho para esta revisão.
- Em 18/12/2026 foram adicionadas gramáticas locais para as linguagens acima, removida a colisão da extensão `.c` com C++, e habilitada a seleção por nome completo para `CMakeLists.txt`. Os 19 JSONs de gramática foram analisados estaticamente e as extensões declaradas não têm colisões; `git diff --check` passou. Não houve build/teste no Termux, CI observada, push ou cópia para `/storage`.
