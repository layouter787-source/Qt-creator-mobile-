# Continuação da reconstrução AMATCH STUDIO CODE

Atualizado em 2026-12-15. Leia antes de editar.

## Estado publicado e APK

- Repositório: `layouter787-source/Qt-creator-mobile-`
- Branch: `codex/claude-code-android-runtime`
- Último commit enviado e validado: `0c6b667` (`fix(ui): restore workspace layout compilation`)
- GitHub Actions: execução `49615185326` terminou com sucesso. Passaram os testes unitários Gradle, instrumentação PTY/JNI no emulador, builds Debug/Release/AAB e as verificações de assinatura.
- APK Release assinado desta execução: `/storage/emulated/0/codex/app-release.apk` (25.278.739 bytes; SHA-256 `e88a14a030fa05ea2cece214aab16ca4a73d3d2e198594a4ddcac8482067631f`). Foi copiado ao lado do PDF. Este APK corresponde ao commit `0c6b667`.
- O utilizador pediu para nunca executar testes/builds no Termux. Execute validação e compilação somente no GitHub Actions. No diretório do PDF deve ficar somente o APK Release assinado como artefacto novo; não copiar Debug/AAB.

## Alterações preparadas nesta continuação

No clone local em `/data/data/com.termux/files/home/AMATCHStudioWork`, sobre o commit `0c6b667`:

- Histórico persistente por projeto em JSON privado, escrita atómica, metadados dos anexos e ordenação; a UI abre chats guardados explicitamente e começa um chat vazio ao mudar de projeto. A geração da conversa bloqueia respostas/ações atrasadas. Incluídos testes de isolamento, round-trip, remoção, concorrência e recuperação de ficheiro corrompido.
- Download interno do Clang ponderado pelos bytes de `.deb` declarados no APT. O progresso usa os bytes retomados do arquivo e validação/SHA/extração agora aparecem como etapa indeterminada. Kotlin/Maven reporta progresso cumulativo e extração dos AAR; incluídos testes de regressão.
- Workflow passa a executar `:ai-client:test` e publicar o ZIP do código-fonte junto com os artefactos de release.
- O NDK oficial completo continua a ser baixado pelo navegador e importado pelo app; a correção de progresso incide nas toolchains e dependências baixadas dentro do app.

As mudanças ainda **não foram compiladas nem testadas**. Por instrução do utilizador, não executar builds/testes no Termux; validar somente no GitHub Actions. O APK atual em `/storage/emulated/0/codex/app-release.apk` ainda corresponde ao commit `0c6b667` e não contém essas mudanças.

## Próxima sequência

1. Fazer revisão final manual e `git diff --check`; não executar Gradle no Termux.
2. Antes de usar GitHub, o utilizador precisa revogar/renovar a credencial OAuth do GitHub CLI que foi exposta numa saída de diagnóstico anterior. Não mostrar, ler ou reutilizar o token antigo.
3. Commitar as mudanças de produto/CI em commits organizados e enviar sem force push apenas para `codex/claude-code-android-runtime`.
4. Esperar Actions verde e assinatura confirmada; resolver eventuais falhas pela CI.
5. Baixar somente `amatch-studio-code-release-apk`, substituir `/storage/emulated/0/codex/app-release.apk` após obter autorização para escrever nesse caminho externo, e conferir SHA/tamanho.
6. Auditar os demais itens do PDF e registrar limites; validação em aparelho real continua pendente.

## Escopo do PDF que ainda precisa de auditoria/implementação

O PDF descreve uma reconstrução integral, portanto CI verde e o APK atual não significam que tudo está concluído. O workspace agora inclui um núcleo documental C++20, ponte JNI, 19 gramáticas JSON locais limitadas e sete temas por scope; conferir os limites em `EDITOR_CODEX_HANDOFF.md`, pois isso não representa paridade TextMate. Confirmar também: blocos de código com as ações pedidas; histórico de conversa; robustez de Maven/Kotlin/Compose; tratamento/cancelamento do transporte de IA; diagnóstico e tutorial honesto para executáveis externos Android; testes de concorrência/recuperação; ZIP de fonte no Actions; validação num aparelho real. Não declarar recursos completos sem confirmação no código e validação.

Consultar `docs/PHASES_4_5_6_DELIVERY.md`, `docs/AI_AGENT_AND_INTELLIGENT_UI.md`, `docs/AGENT_INTEGRATION_ARCHITECTURE.md` e `docs/MIGRATION_MATRIX.md`; os documentos já registam limites e trabalho pendente. O projeto usa `applicationId = com.amatch` para caber no alias ELF do runtime Termux; o nome visível é `AMATCH STUDIO CODE` e a configuração C++ está em C++20.

## Segurança da sessão Git

Um comando de diagnóstico de processo exibiu inadvertidamente o token OAuth ativo do GitHub CLI na saída da ferramenta. Não repetir nem registar o token. Antes de continuar a usar GitHub, revogar/renovar a credencial com segurança e voltar a autenticar `gh` se necessário. Nenhum token foi escrito neste repositório ou nesta nota.
