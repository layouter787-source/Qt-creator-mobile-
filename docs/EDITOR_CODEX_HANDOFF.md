# Handoff: editor próprio C++20

Atualizado em 2026-12-17. Repositório: `/data/data/com.termux/files/home/AMATCHStudioWork`.

## Objetivo e prioridades do usuário

Construir um editor móvel próprio, sem biblioteca de editor de terceiros. C++20/NDK deve ser dono do documento, histórico, tokenizer, completions, busca, layout, seleção e renderização; Kotlin deve manter tela, menus, IME, JNI e configurações. A solicitação mais recente colocou realce de sintaxe TextMate e autocomplete como prioridades máximas, pediu gramáticas permissivas com atribuições, sete temas de escopo e desempenho de autocomplete abaixo de 50 ms. O pedido anterior também especifica renderer próprio, IME completo, Unicode/encodings/EOL, folding, navegação e escala para arquivos grandes.

Não anunciar paridade com VS Code, editor completo ou compatibilidade TextMate nesta etapa. O usuário pediu tudo implementado, compilado e testado no aparelho, mas a instrução persistente desta sessão proíbe executar build/teste no Termux: testes C++ foram adicionados para CI, e o workflow executa os testes no runner. Ainda não há resultado de CI para este estado.

## Trabalho feito nesta continuação

- `app/src/main/cpp/document_core.*`: piece table persistente em implicit treap, transações undo/redo, agrupamento de digitação por classe de caracteres com janela de 750 ms, limites padrão de 4 Mi unidades UTF-16 e 10.000 transações por pilha, busca KMP sem criar snapshot e extração da faixa removida sem copiar o arquivo inteiro em cada edição. `lineCount()` percorre as peças e trata LF, CRLF e CR.
- `app/src/main/cpp/syntax_core.*` e `grammar_engine.*`: tokenizer lexical heurístico e 19 assets de grammar JSON para C, C++, Java, Kotlin, Python, CMake, Gradle Groovy, XML/HTML, JSON, YAML, TOML, Markdown, Properties/INI, Shell, Makefile, JavaScript, TypeScript, CSS/SCSS/Less e SQL. A seleção aceita extensões e o nome especial completo `CMakeLists.txt`; `.h` permanece associado a C++ por ambiguidade. Os assets são regras de highlighting comuns, não parsers completos. A engine suporta `match`, `begin/end`, captures e `#repository`/`$self`, com estado e cache de linhas. Usa `std::regex` ECMAScript: não oferece Oniguruma, includes de outros scopes, substituição de backreferences de `begin/end` ou paridade total TextMate. Os captures consideram o offset da busca atual e preservam o contexto anterior em limites de palavra; há casos host para duas capturas na mesma linha e limite de identificador. A tokenização ainda compara/snapshot o documento inteiro e devolve todos os intervalos em cada chamada.
- `SyntaxThemes.kt` carrega sete temas JSON em `app/src/main/assets/themes`, resolve seletores básicos por caminho de scopes e aplica cores/estilos também na prévia. Gramáticas JSON locais ficam em `app/src/main/assets/grammars`; os arquivos são regras próprias e não foram copiados de extensões de terceiros. O fallback lexical continua disponível para linguagens sem gramática.
- `app/src/main/cpp/completion_core.*`: completions nativas com prefixo/fuzzy, palavras do arquivo e keywords selecionadas, snippets de palavras-chave, pontuação por uso/proximidade e interface de providers semânticos. Ainda não há LSP/indexador, snippets com placeholders, membros/imports/contexto, detalhes/docs no popup ou persistência de frequência.
- `app/src/main/cpp/document_jni.cpp`, `NativeDocumentBridge.java`, `NativeTokenBatch.java`, `NativeCodeEditor.kt`: JNI devolve quadrúplas de intervalos, categoria lexical e índice de scope. O highlight pula documentos acima de 350.000 unidades e as sugestões acima de 500.000 antes de criar snapshot JNI; cada executor aceita um trabalho pendente além do trabalho em execução e descarta solicitações obsoletas. `EditText` ainda é o host de input/desenho, mantendo cópia do texto; renderização/layout ainda não migraram ao C++.
- `document_core_test.cpp`, `syntax_core_test.cpp`, `grammar_engine_test.cpp`, `completion_core_test.cpp` e `.github/workflows/release.yml`: cobertura host para documento, tokenizer, parser/estado de gramática e completions. O teste instrumentado carrega os assets, passa pelo JNI e confirma que scope e tema alteram a cor; também cobre os limites de highlight/completion. Nenhum build ou teste foi executado localmente nesta sessão, portanto a cobertura ainda aguarda CI.
- Probes de compatibilidade/autenticação de CLI: timeout/falhas encerram o subprocesso; `InterruptedException` termina o processo, restaura a flag da thread e é propagada. `AgentProbeProcessTest` cobre esses caminhos; revisão estática ainda sem CI.
- A criação de ficheiros agora corrige quebras de linha literais e oferece modelos básicos tipados Java/Kotlin e XML de `res/layout` e `res/values`; validação Android ainda pendente.
- Revisão do fluxo de criação: `createFile` agora valida o projeto e o modelo antes de criar o alvo, remove o ficheiro se a escrita do scaffold falhar e só oferece modelos XML em `src/<sourceSet>/res/layout` ou `res/values` dentro do projeto. Não foi executada validação Android.
- Após confirmação explícita do utilizador, o diff atual do `app/build.gradle.kts` gera e verifica por SHA-256 o ZIP oficial Kotlin 2.5.0 como asset do APK (~87,3 MB); `KotlinInstaller` extrai o asset, mantendo plugin Compose e bibliotecas via download. Aguarda CI para validar a tarefa, a extração e o tamanho do APK.
- `README.md` e `docs/ARCHITECTURE.md`: descrevem o subconjunto de gramáticas/temas e os limites atuais, sem prometer paridade de editor/TextMate.

## Próximos passos sugeridos

1. Fazer revisão estática final; workflow inclui os testes host e a integração JNI no emulador. Não execute Gradle/compiladores/testes em Termux nesta sessão.
2. Melhorar a engine em etapas: validação estrita de JSON/unicode, suporte incremental por alterações de linha sem snapshot completo e compatibilidade adicional apenas com atribuição/licença claras. `std::regex` ECMAScript não é compatível com Oniguruma; não alegar compatibilidade nem adicionar Oniguruma sem aprovação/licença.
3. Revisar a qualidade das 19 gramáticas atuais e expandir seletor/style de tema apenas com cobertura de CI e limites de escopo documentados.
4. Completions ainda tiram snapshot e escaneiam o documento. Adicionar índice incremental e providers para membros/imports/contexto; medir o alvo de 50 ms na CI/aparelho antes de anunciá-lo.
5. Migrar a posse do texto para o núcleo sem manter duplicação completa em `EditText`; então implementar InputConnection/IME via adapter, seleção e desenho nativos (Canvas Android chamado do núcleo ou GLES), layout visível e cache de linhas.
6. Prosseguir com persistência/encoding/EOL, mmap/load assíncrono, save atômico, folding, multi-cursor e navegação restantes.
7. Depois de existir autenticação remota renovada e destino autorizado, observar a CI das alterações atuais e confirmar o tamanho do APK. Não fazer push nem copiar para `/storage` sem essa condição. O NDK continua importado de um download externo, conforme a explicação do utilizador.

## Estado do workspace e segurança

Há outras alterações do trabalho anterior no mesmo workspace (downloader, integração de agentes, toolchains Kotlin e documentação). Preserve-as; não faça `git reset`, limpeza geral ou commit abrangente sem revisar cada diff. Arquivos novos aparecem como não rastreados no `git status` até serem adicionados. O utilizador esclareceu que o OAuth foi exposto no output de diagnóstico da sessão anterior, não em `docs/CODEX_HANDOFF.md`; esse ficheiro contém somente um aviso. Não procure nem reutilize o token antigo. A autenticação remota renovada e o destino autorizado continuam por confirmar antes de push ou cópia para `/storage`.

## Continuação em 18/12/2026

- Adicionadas gramáticas próprias compactas para as linguagens listadas acima; a extensão `.c` agora usa a grammar C sem alterar o tratamento de `.h`. `grammarFor()` também reconhece nomes de ficheiro completos declarados nos assets, para carregar `CMakeLists.txt`.
- Os 19 assets JSON de gramática foram analisados estaticamente, com 55 fileTypes declarados sem colisões. Os ficheiros continuam abaixo do limite de tamanho e regex da engine; não houve compilação para validar as expressões ECMAScript em C++.
- README, arquitetura, auditoria de referência, handoff geral e este handoff atualizados com o novo alcance e os limites. `git diff --check` passou. Nenhum build ou teste foi executado localmente em Termux, conforme a instrução persistente.

## Verificações permitidas nesta etapa

Nesta revisão, `git diff --check` passou, os 19 JSONs de gramática foram analisados estaticamente e os 7 JSONs de tema permanecem no conjunto local. Todos os fontes listados pelo CMake existiam na revisão anterior. Não foi executado build ou teste localmente em Termux. O workflow GitHub deve compilar e executar os novos testes host e o teste JNI no emulador depois que as alterações chegarem ao remoto com credenciais seguras.

## Continuação em 19/12/2026

- `syntax_core.cpp` agora classifica constantes booleanas e nulas antes de consultar a tabela de palavras-chave. O teste Kotlin existente verifica que `true` resulta num literal.
- Corrigida a versão empacotada de `material-icons-core-android` para `1.7.8`, a mesma coordenada usada por `KotlinInstaller`; a sessão retomada reportou que a versão `1.12.0` falhava na integração Android.
- `git diff --check` passou; não foram executados builds ou testes locais.
- O utilizador confirmou a renovação da autenticação GitHub. Os commits foram publicados no remoto `github` (`layouter787-source/Qt-creator-mobile-`), branch `codex/claude-code-android-runtime`; não reutilizar a credencial antiga.
- A execução CI `50447464179` passou os testes C++, core modular e unitários do app, mas falhou no teste instrumentado: `gradle.tmLanguage.json` não foi registada. A interpolação Gradle foi dividida em regras `$nome` e `${nome}` com chaves escapadas; esta correção aguarda a próxima CI.
