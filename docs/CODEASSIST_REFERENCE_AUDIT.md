# Auditoria de referência: CodeAssist

**Referência consultada:** [tyron12233/CodeAssist](https://github.com/tyron12233/CodeAssist), branch `main`, revisão consultada em 13/12/2026.  
**Objetivo:** usar os fluxos e padrões de IDE móvel como referência para o AMATCH STUDIO CODE, sem copiar identidade visual, nome, ícones proprietários ou arquitetura inteira.

> O CodeAssist é uma IDE mais ampla do que o nosso motor atual. Esta auditoria distingue o que já foi adaptado, o que está em implementação e o que depende de capacidades que ainda não existem no nosso build engine.

## 1. Áreas de referência analisadas

| Área | Código de referência | Padrões observados |
|---|---|---|
| Home e navegação | `app/ide-ui-screens/.../HomeScreen.kt` | Home adaptativa; navegação inferior no telefone e painel lateral em ecrãs largos; estado por separador. |
| Galeria e criação | `app/ide-ui-screens/.../CreateProjectScreen.kt` | Galeria de modelos, pesquisa, categorias, formulário declarativo por modelo e botão de criação persistente. |
| Explorador | `app/ide-ui-components/.../FileNavigator.kt` | Vistas Project/All Files, estado de expansão por projeto/vista, menu global, ordenação e menu contextual por tipo de nó. |
| Novo ficheiro/pasta | `app/ide-ui-components/.../NewFileDialog.kt` | Um fluxo de criação; caminhos aninhados; seleção do pacote de destino; scaffolding por extensão e modelos de classe/ficheiro. |
| Painéis do editor | `app/ide-ui-screens/.../EditorLayouts.kt` | Painéis acopláveis, gaveta no Android, divisores redimensionáveis e adaptação para áreas estreitas. |
| SDK | `app/ide-ui-screens/.../SdkManagerScreen.kt` e `app/ide-core/.../SdkManagerService.kt` | Pacotes, estados de download, progresso, pausa/cancelamento, reintento, cache e fontes do SDK/JDK. |
| Ficheiros | `app/ide-core/.../FileBackend.kt` | Árvore de projeto e árvore bruta; criação segura; ficheiros inteligentes; operações de ficheiros; invalidação da árvore após alterações. |
| Ícones | `app/ide-ui-components/.../FileNavigator.kt` e registo `TreeIcons` | Ícones por tipo de nó extensíveis por módulos e plugins. |

## 2. Fluxos do CodeAssist que orientam o nosso editor

### Home e criação de projetos

O CodeAssist separa a escolha do modelo da configuração. A galeria permite pesquisar por nome/descrição e filtrar por categoria. O formulário de configuração começa com nome e pacote e mostra os parâmetros específicos do modelo, incluindo escolhas de SDK que respeitam as plataformas disponíveis.

**Adaptação no AMATCH STUDIO CODE:** a Home já apresenta os projetos locais com o ícone real do projeto, e o assistente apresenta modelos C/C++, Java e Kotlin. Agora grava `minSdk`, `targetSdk` e `compileSdk` separadamente. O `compileSdk` é mostrado como API 34 fixa, porque o pipeline atual só disponibiliza um `android.jar` dessa plataforma.

### Árvore de ficheiros

O CodeAssist fornece duas vistas:

- **Project:** estrutura interpretada como projeto, com módulos, raízes de código, recursos e dependências.
- **All Files:** sistema de ficheiros do workspace sem a organização semântica de módulos.

A expansão é guardada por projeto e por vista. O cabeçalho oferece atualização, criação na raiz, expandir/recolher tudo e ordenação por nome/tipo. Os menus contextuais variam conforme o nó: módulo, raiz de código, pacote, diretório, recurso ou ficheiro.

**Adaptação no AMATCH STUDIO CODE:** já há vistas Projeto/Todos os ficheiros, persistência por projeto e vista, expandir/recolher tudo, ordenação por nome/tipo, pesquisa da árvore e criação contextual. A nossa estrutura atual continua a ser um projeto simples com um target `app`; ainda não tem o grafo de módulos, content roots e facetas Android do CodeAssist.

### Criação de ficheiros e diretórios

O CodeAssist permite criar ficheiros e diretórios no nó selecionado. O nome pode conter subpastas. Em raízes Java/Kotlin, disponibiliza modelos de classes/ficheiros e resolve o pacote a partir da pasta. Em `res/`, apresenta modelos de recursos XML e de imagem.

**Adaptação no AMATCH STUDIO CODE:** a criação suporta caminhos aninhados e validação do destino dentro do projeto. Ficheiros `.java`, `.kt`, `.c`, `.cpp`, `.h/.hpp` e `.xml` recebem conteúdo inicial por extensão, com quebras de linha reais. O diff atual oferece classe/interface/enum Java, class/interface/enum/data class/object Kotlin e XML básico apenas em `src/<sourceSet>/res/layout` ou `res/values`. O criador valida projeto/modelo antes de criar e apaga o alvo se a escrita inicial falhar; aguarda validação de CI. Ainda faltam escolha de pacote intermédio, mais modelos de recursos Android (drawables, menus, navigation, strings e dimensões) e gestor de imagens de `res/`.

### Editor e painéis

O CodeAssist separa o editor central das tool windows. Em ecrãs largos pode acoplar painéis laterais/inferiores e redimensioná-los; em telefones usa gavetas e painéis sobrepostos. A árvore, pesquisa, estrutura, consola, problemas e extensões são painéis independentes.

**Adaptação no AMATCH STUDIO CODE:** existem editor com múltiplas abas, guardar automático, desfazer/refazer, pesquisa, árvore, build, logs, Logcat e painel de IA. Foi acrescentado um painel de Estrutura local que reconhece declarações comuns no ficheiro ativo e permite navegar para a linha; o reconhecimento é feito por padrões/regex, não por AST, compilador ou LSP, pelo que não deve ser apresentado como análise semântica. A lista de problemas com navegação para linha, painéis acopláveis com divisores completos, múltiplos grupos de abas e ações de código semânticas continuam pendentes.

### SDK e toolchains

O CodeAssist gere várias plataformas e ferramentas SDK lado a lado, incluindo plataformas Android, fontes Android/JDK e utilitários compatíveis. Os downloads têm estados, progresso, pausa/cancelamento e reintento.

**Adaptação no AMATCH STUDIO CODE:** a nova página SDK e Toolchains mostra o ambiente real que o nosso app instala: Clang/NDK sysroot, OpenJDK 25, AAPT2, D8, APK Signer e Kotlin/Compose opcional. A instalação já retoma downloads e trata pausas de rede/segundo plano. Ainda não existe um gestor de múltiplos `platforms/android-XX`, Android Sources, platform-tools ou várias versões de JDK/NDK. Por isso não apresentamos a página atual como um SDK Manager completo.

## 3. Limites de API Android

O `targetSdk = 28` do próprio AMATCH STUDIO CODE é uma restrição do ambiente de execução atual: os compiladores e ferramentas descarregados ficam no armazenamento privado do aplicativo e precisam de poder ser executados nesse ambiente. Isso **não** é o target SDK dos APKs que o usuário cria.

Para os projetos gerados:
- `minSdk`: API 26 a 34.
- `targetSdk`: API entre `minSdk` e `compileSdk`.
- `compileSdk`: API 34, fixa enquanto só existir um `android.jar` instalado.

Não aumentar o `compileSdk` mostrado no formulário sem instalar/validar o `android.jar` correspondente e adaptar AAPT2/D8/build pipeline.

## 4. Auditoria dimensional e visual da UI original

**Fonte:** `tyron12233/CodeAssist`, branch `main`, árvore consultada em 13/12/2026 (`4fea7ee1557ce2305b7b4214ff944e6f821afa2c`). Os valores abaixo foram lidos nas chamadas Compose indicadas, não estimados a partir de screenshots.

### Navegação e Home

| Elemento original | Medida confirmada | Fonte |
|---|---:|---|
| Breakpoint para Home com painel lateral | 840 dp | `HomeScreen.kt`: `HomeSidebarBreakpoint` |
| Largura do painel lateral Home | 220 dp | `HomeScreen.kt`: `HomeSidebarWidth` |
| Item da navegação lateral | 40 dp de altura; raio 12 dp | `HomeScreen.kt`: `HomeSidebarItem` |
| Ícone da navegação lateral | 20 dp | `HomeScreen.kt`: `HomeSidebarItem` |
| Separação entre itens laterais | 2 dp | `HomeScreen.kt`: `HomeSidebar` |
| Divisor da sidebar | 1 dp | `HomeScreen.kt`: `HomeSidebar` |
| Barra inferior móvel | 82 dp de altura; padding horizontal 8 dp | `BottomNav.kt`: `SeasonalAppNavBar` |
| Cápsula do ícone inferior | 76 dp selecionado / 52 dp não selecionado; 34 dp de altura | `BottomNav.kt` |
| Ícone na navegação inferior | 24 dp | `BottomNav.kt` |
| Distância entre ícone e texto inferior | 5 dp | `BottomNav.kt` |
| Tile de modelo na galeria | 44 dp; glifo de 24 dp | `CreateProjectScreen.kt` |

O Home do CodeAssist troca a barra inferior por uma sidebar a partir de 840 dp; não há uma largura única de painel aplicável a todos os painéis do editor.

### Árvore de ficheiros

| Elemento original | Medida confirmada | Fonte |
|---|---:|---|
| Linha da árvore em toque | 40 dp | `FileNavigator.kt`: `rowHeight` |
| Linha da árvore com rato/desktop | 30 dp | `FileNavigator.kt`: `rowHeight` |
| Recuo externo da linha | 6 dp | `TREE_ROW_INSET` e `TREE_PILL_INSET` |
| Indentação por nível | 12 dp em toque / 16 dp com rato | `treeIndentStep()` |
| Área do caret | 18 dp de largura | `FileNavigator.kt`: slot do disclosure |
| Glifo do caret | 14 dp | `FileNavigator.kt` |
| Espaço entre ícone do nó e texto | 8 dp | `FileNavigator.kt` |
| Texto do nó | `bodyMedium` da tipografia do IDE | `FileNavigator.kt` |
| Tile do projeto no cabeçalho da árvore | 32 dp | `FileNavigator.kt` |

A seleção usa uma cápsula arredondada com `secondaryContainer`; o foco de teclado e o destino de arrastar usam contorno, e os itens gerados/excluídos ficam visualmente mais discretos. A hierarquia mantém guias de indentação em vez de depender apenas de espaços vazios.

### Painéis, divisores e diálogos

| Elemento original | Medida confirmada | Fonte |
|---|---:|---|
| Cabeçalho de Tool Window | 40 dp | `ToolWindowHeader.kt`: `ToolWindowHeaderHeight` |
| Linha secundária do cabeçalho | mínimo 36 dp | `ToolWindowHeader.kt` |
| Padding horizontal do cabeçalho | 12 dp à esquerda / 6 dp à direita | `ToolWindowHeader.kt` |
| Ícones compactos de controlo de painel | 16 dp | `ToolWindowHeader.kt` |
| Divisor visual entre painéis | 1 dp | `EditorPaneArea.kt` |
| Diálogo de criação: largura máxima | 520 dp | `NewFileDialog.kt` |
| Margem horizontal externa do diálogo | 12 dp | `NewFileDialog.kt` |
| Padding interno do diálogo | 20 dp | `NewFileDialog.kt` |
| Campo de entrada compacto | 40 dp | `NewFileDialog.kt` |
| Espaço entre botões de ação | 10 dp | `NewFileDialog.kt` |

Não foi encontrada uma largura fixa universal para as tool windows do editor: o código permite painéis e divisores adaptáveis ao layout disponível. Por isso, não atribuo larguras constantes aos painéis laterais ou inferiores.

### Tipografia e formas

Os estilos de texto vêm de `ExpressiveType.kt` e usam `sp`, respeitando a escala de acessibilidade do Android. Os valores definidos são:

| Estilo | Tamanho / entrelinha | Peso |
|---|---:|---|
| displayLarge | 57 / 64 sp | Light |
| displayMedium | 45 / 52 sp | Light |
| displaySmall | 34 / 40 sp | Light |
| headlineLarge | 30 / 36 sp | Normal |
| headlineMedium | 26 / 32 sp | Normal |
| headlineSmall | 22 / 28 sp | Normal |
| titleLarge | 24 / 29 sp | Medium |
| titleMedium | 17 / 22 sp | Medium |
| titleSmall | 16 / 21 sp | Medium |
| bodyLarge | 14,5 / 23 sp | Normal |
| bodyMedium | 14 / 22 sp | Normal |
| bodySmall | 12,5 / 18 sp | Normal |
| labelLarge | 14 / 20 sp | Medium |
| labelMedium | 13 / 18 sp | Medium |
| labelSmall | 12 / 16 sp | Medium |

`ExpressiveShapes.kt` define raios de 8, 10, 20, 26 e 32 dp (extraSmall → extraLarge). Os componentes também podem usar raios específicos por contexto.

### Ícones e cores

- `CaIcons.kt` define vetores próprios numa grelha de 24 × 24 dp, traço de 1,7 dp e terminais/junções arredondados.
- A UI também usa **Material Symbols Rounded**, com variantes outline e filled. O componente `Symbol` usa 24 dp por omissão e evita que a escala de texto aumente o tamanho físico do ícone.
- A árvore usa um registo de ícones por tipo de ficheiro/módulo. As cores são resolvidas semanticamente no tema: accent, primary, secondary, tertiary, success, warning, error, info ou uma cor fixa da linguagem.
- Exemplos de cores de linguagem confirmadas em `TreeIcons.kt`: Android `#3DDC84`, Kotlin `#CD7EE0`, Java `#D9A066`, XML `#61AFEF`, JSON `#C9A227`, Gradle `#6BA84F` e Git `#DE6E43`.
- O CodeAssist não tem uma única cor de destaque global: usa esquemas M3 com diferentes sementes/temas e cores dinâmicas quando disponíveis. O esquema escuro neutro consultado tem fundo/superfície `#131316`, texto `#E4E1E9` e níveis de superfície `#0E0E11`, `#1B1B1F`, `#1F1F23`, `#2A2A2D` e `#353438`.

### Aplicação no AMATCH STUDIO CODE

| Token / componente AMATCH STUDIO CODE | Antes desta revisão | Agora |
|---|---:|---:|
| Raio extraSmall / small / medium / large / extraLarge | 6 / 9 / 14 / 18 / 24 dp | 8 / 10 / 20 / 26 / 32 dp |
| Cabeçalho de painel | 38 dp | 40 dp |
| Breakpoint Home largo | — | 840 dp |
| Largura da sidebar Home | — | 220 dp |
| Item da sidebar Home | — | 40 dp; raio 12 dp; ícone 20 dp |
| Tile de projeto | 38 dp | 46 dp |
| Linha mínima da árvore | 34 dp | 40 dp |
| Barra inferior Home | 58 dp | 82 dp |
| Alvo de toque | 44 dp | 44 dp |
| Botão compacto (token) | 40 dp | 40 dp |
| Ícone inline / toolbar / padrão / navegação | 14 / 18 / 20 / 24 dp | mantidos |
| Indentação por nível na árvore | 14 dp | 12 dp |

A tipografia global do AMATCH STUDIO CODE passou a usar a escala verificada de `ExpressiveType.kt`, com a fonte de sistema e sem importar a tipografia/branding do CodeAssist. A navegação inferior adotou o padrão de cápsula selecionada 76/52 × 34 dp e ícones de 24 dp. Os cartões de projetos/modelos foram compactados para reduzir o excesso de espaço.

**Identidade preservada:** o AMATCH STUDIO CODE mantém o seu fundo azul-escuro, acento verde-água, cores de estado e vetores `IdeIcons` próprios. A referência orienta escala, ergonomia, estados e hierarquia; não copiamos o conjunto gráfico nem a paleta global do CodeAssist.

**Adaptação larga aplicada:** o Home do AMATCH STUDIO CODE agora troca a navegação inferior por uma sidebar de 220 dp a partir de 840 dp, com itens de 40 dp, ícones de 20 dp e divisor de 1 dp. Em ecrãs abaixo desse breakpoint mantém a barra inferior móvel de 82 dp. O fluxo de criação de projetos ocupa a área inteira e esconde ambas as navegações enquanto está ativo.

## 5. Estado de paridade e trabalho restante

| Capacidade | Estado no AMATCH STUDIO CODE |
|---|---|
| Ícone real do projeto na Home; importar imagem | Implementado |
| Galeria de modelos com pesquisa/categorias | Implementado |
| Nome, pacote e min/target SDK | Implementado |
| compileSdk explícito e validado | Implementado como API 34 fixa |
| Vistas Projeto/Todos os ficheiros | Implementado |
| Persistir expansão e vista por projeto | Implementado |
| Expandir/recolher tudo; ordenar por nome/tipo | Implementado |
| Criar ficheiro/pasta com caminhos aninhados | Implementado |
| Scaffolding básico por extensão | Implementado |
| Modelos Java/Kotlin tipados e recursos Android | No diff atual, parcial: class/interface/enum Java; class/interface/enum/data class/object Kotlin; layout e values XML. Aguarda CI; sem seletor de pacote nem os restantes tipos de recurso |
| Árvore semântica de módulos/source roots/facetas | Pendente; requer ampliar o modelo de projeto |
| Mover/copiar/colar, importação/exportação e seleção múltipla na árvore | Pendente |
| SDK e Toolchains atuais com estado/progresso/reintento | Implementado |
| Gestor multi-plataforma Android SDK e fontes | Pendente |
| Painel de estrutura/outline | Parcialmente implementado: outline local por padrões/regex no ficheiro ativo, com salto para linha; sem AST/LSP |
| Painel Problems com navegação para ficheiro/linha | Pendente |
| Painéis acopláveis e grupos de editor | Pendente |
| Pesquisa no editor, substituição, linha atual, atalhos físicos | Implementado; a validar na compilação do commit atual |
| Completar código | No diff atual, parcial: motor C++ local com palavras do documento, keywords e ranking fuzzy; consulta assíncrona, mas latência abaixo de 50 ms não foi demonstrada. Aguarda CI. Sem LSP, índice de projeto, documentação ou membros semânticos |
| Análise semântica e ações de código | Pendente |

### Estado do núcleo do editor no workspace de 17/12/2026

O núcleo C++20 guarda o documento numa piece table e executa undo/redo, pesquisa literal, tokenização e sugestões locais. O undo/redo tem limites padrão por pilha de 4 Mi unidades UTF-16 e 10.000 transações; os testes host cobrem o descarte dos dois lados do histórico. O motor próprio de gramáticas JSON agora tem 19 assets locais para C, C++, Java, Kotlin, Python, CMake, Gradle Groovy, JSON, XML/HTML, YAML, TOML, Markdown, Properties/INI, Shell, Makefile, JavaScript, TypeScript, CSS/SCSS/Less e SQL, com `match`, `begin/end`, captures, repository/includes locais e cache de estados por linha. A seleção também reconhece `CMakeLists.txt`; `.h` permanece associado a C++ por ser ambíguo. A UI resolve scopes contra sete temas JSON com cores e estilos. O subconjunto de regex usa `std::regex` ECMAScript e não promete compatibilidade Oniguruma. O highlight ignora documentos acima de 350.000 unidades e as sugestões acima de 500.000 antes da cópia JNI; cada executor mantém no máximo um trabalho pendente além do trabalho em execução.

Esta é uma fundação parcial: `EditText` ainda controla layout, desenho, seleção e IME e mantém uma cópia do texto. Os assets adicionados são regras compactas de highlighting e não parsers completos; várias construções avançadas e dialetos continuam fora do escopo. A tokenização ainda compara/snapshot o documento e remonta todos os intervalos a cada edição, mesmo quando reusa os estados/regex das linhas estáveis. Includes de outras gramáticas, lookbehind, end dinâmico, parser TextMate completo, renderer C++ próprio e resultados de CI/dispositivo ainda faltam. Não declarar paridade com VS Code.

### Dimensões da implementação recente do editor

As seguintes medidas foram conferidas no código Compose do CodeAssist e aplicadas às superfícies correspondentes do AMATCH STUDIO CODE:

| Superfície | Medidas CodeAssist verificadas | Aplicação no AMATCH STUDIO CODE |
|---|---|---|
| Barra superior | 52 dp; botões 34 dp; ícones 20 dp; espaçamento 6 dp | Aplicado |
| Faixa de abas | 40 dp; conteúdo 32 dp; padding horizontal 14 dp; ícone de ficheiro 17 dp; gap 8 dp | Aplicado |
| Barra de símbolos | 46 dp; teclas com 36 dp de altura, 38 dp de largura mínima, gap 4 dp e raio 8 dp | Aplicado; o menu Mais ainda é um dropdown, não a animação flutuante original |
| Árvore em toque | Linha 40 dp; recuos 6 dp; indentação 12 dp; disclosure 18 dp; gap ícone/texto 8 dp | Aplicado; falta validar o aspeto no dispositivo |
| Home larga | Breakpoint 840 dp; sidebar 220 dp; itens 40 dp; ícones 20 dp; navegação inferior 82 dp | Aplicado |

Estas medidas confirmam correspondência dos componentes listados, não de todos os ecrãs nem de toda a aplicação. A paridade visual global ainda depende de comparação lado a lado no mesmo tamanho de ecrã, densidade e escala de fonte.

## 6. Princípio de implementação

O AMATCH STUDIO CODE mantém o seu modelo `amatch.project.yaml`, o seu motor de compilação local e os seus ícones/identidade. A referência do CodeAssist serve para orientar a organização e a qualidade dos fluxos. Funcionalidades que dependam de módulos Gradle arbitrários, múltiplas plataformas Android, plugin SPI ou análise semântica completa só devem ser consideradas concluídas quando existir suporte real no nosso modelo e motor de build.
