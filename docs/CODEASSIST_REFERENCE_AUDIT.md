# Auditoria de referência: CodeAssist

**Referência consultada:** [tyron12233/CodeAssist](https://github.com/tyron12233/CodeAssist), branch `main`, revisão consultada em 13/12/2026.  
**Objetivo:** usar os fluxos e padrões de IDE móvel como referência para o QT Creator Mobile, sem copiar identidade visual, nome, ícones proprietários ou arquitetura inteira.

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

**Adaptação no QT Creator Mobile:** a Home já apresenta os projetos locais com o ícone real do projeto, e o assistente apresenta modelos C/C++, Java e Kotlin. Agora grava `minSdk`, `targetSdk` e `compileSdk` separadamente. O `compileSdk` é mostrado como API 34 fixa, porque o pipeline atual só disponibiliza um `android.jar` dessa plataforma.

### Árvore de ficheiros

O CodeAssist fornece duas vistas:

- **Project:** estrutura interpretada como projeto, com módulos, raízes de código, recursos e dependências.
- **All Files:** sistema de ficheiros do workspace sem a organização semântica de módulos.

A expansão é guardada por projeto e por vista. O cabeçalho oferece atualização, criação na raiz, expandir/recolher tudo e ordenação por nome/tipo. Os menus contextuais variam conforme o nó: módulo, raiz de código, pacote, diretório, recurso ou ficheiro.

**Adaptação no QT Creator Mobile:** já há vistas Projeto/Todos os ficheiros, persistência por projeto e vista, expandir/recolher tudo, ordenação por nome/tipo, pesquisa da árvore e criação contextual. A nossa estrutura atual continua a ser um projeto simples com um target `app`; ainda não tem o grafo de módulos, content roots e facetas Android do CodeAssist.

### Criação de ficheiros e diretórios

O CodeAssist permite criar ficheiros e diretórios no nó selecionado. O nome pode conter subpastas. Em raízes Java/Kotlin, disponibiliza modelos de classes/ficheiros e resolve o pacote a partir da pasta. Em `res/`, apresenta modelos de recursos XML e de imagem.

**Adaptação no QT Creator Mobile:** a criação suporta caminhos aninhados e validação do destino dentro do projeto. Ficheiros `.java`, `.kt`, `.c`, `.cpp`, `.h/.hpp` e `.xml` recebem conteúdo inicial básico por extensão. Ainda faltam os modelos tipados de Java/Kotlin (interface, enum, data class, object), assistente de recursos Android, escolha de pacote intermédio e gestor de imagens de `res/`.

### Editor e painéis

O CodeAssist separa o editor central das tool windows. Em ecrãs largos pode acoplar painéis laterais/inferiores e redimensioná-los; em telefones usa gavetas e painéis sobrepostos. A árvore, pesquisa, estrutura, consola, problemas e extensões são painéis independentes.

**Adaptação no QT Creator Mobile:** já existem editor com múltiplas abas, guardar automático, desfazer/refazer, pesquisa, árvore, build, logs, Logcat e painel de IA. Ainda faltam painel de estrutura/outline, lista de problemas com navegação para linha, painéis acopláveis com divisores completos, múltiplos grupos de abas e ações de código semânticas.

### SDK e toolchains

O CodeAssist gere várias plataformas e ferramentas SDK lado a lado, incluindo plataformas Android, fontes Android/JDK e utilitários compatíveis. Os downloads têm estados, progresso, pausa/cancelamento e reintento.

**Adaptação no QT Creator Mobile:** a nova página SDK e Toolchains mostra o ambiente real que o nosso app instala: Clang/NDK sysroot, OpenJDK 25, AAPT2, D8, APK Signer e Kotlin/Compose opcional. A instalação já retoma downloads e trata pausas de rede/segundo plano. Ainda não existe um gestor de múltiplos `platforms/android-XX`, Android Sources, platform-tools ou várias versões de JDK/NDK. Por isso não apresentamos a página atual como um SDK Manager completo.

## 3. Limites de API Android

O `targetSdk = 28` do próprio QT Creator Mobile é uma restrição do ambiente de execução atual: os compiladores e ferramentas descarregados ficam no armazenamento privado do aplicativo e precisam de poder ser executados nesse ambiente. Isso **não** é o target SDK dos APKs que o usuário cria.

Para os projetos gerados:
- `minSdk`: API 26 a 34.
- `targetSdk`: API entre `minSdk` e `compileSdk`.
- `compileSdk`: API 34, fixa enquanto só existir um `android.jar` instalado.

Não aumentar o `compileSdk` mostrado no formulário sem instalar/validar o `android.jar` correspondente e adaptar AAPT2/D8/build pipeline.

## 4. Referências de layout e escala

| Elemento | CodeAssist observado | QT Creator Mobile atual |
|---|---:|---:|
| Breakpoint de navegação larga | cerca de 840 dp | ainda sem shell adaptativo equivalente completo |
| Painel lateral Home | cerca de 220 dp | Home simples de projetos |
| Cartão de modelo | largura mínima ~260 dp; padding 14 dp | cartões de modelo com padding 16 dp |
| Tile de ícone de modelo | 44 dp; glifo 24 dp | tile 58 dp; glifo 28 dp |
| Alvo de toque | 44 dp | 44 dp |
| Ícone de toolbar | ~18–20 dp | 18 dp |
| Ícone de navegação | ~24 dp | 24 dp |
| Linha da árvore | varia conforme densidade | mínimo 34 dp |
| Barra superior da IDE | dependente do layout | 52 dp |
| Dock inferior | adaptativo/redimensionável | painel inferior redimensionável, com mínimo definido |

A escala do QT Creator Mobile deve permanecer coerente com os seus próprios tokens de `IdeUiMetrics`; estas medidas são uma referência de hierarquia e ergonomia, não uma obrigação de copiar pixel por pixel.

## 5. Estado de paridade e trabalho restante

| Capacidade | Estado no QT Creator Mobile |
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
| Modelos Java/Kotlin tipados e recursos Android | Pendente |
| Árvore semântica de módulos/source roots/facetas | Pendente; requer ampliar o modelo de projeto |
| Mover/copiar/colar, importação/exportação e seleção múltipla na árvore | Pendente |
| SDK e Toolchains atuais com estado/progresso/reintento | Implementado |
| Gestor multi-plataforma Android SDK e fontes | Pendente |
| Painel de estrutura/outline e Problems | Pendente |
| Painéis acopláveis e grupos de editor | Pendente |
| Análise semântica, completions e ações de código | Pendente |

## 6. Princípio de implementação

O QT Creator Mobile mantém o seu modelo `qtcm.project.yaml`, o seu motor de compilação local e os seus ícones/identidade. A referência do CodeAssist serve para orientar a organização e a qualidade dos fluxos. Funcionalidades que dependam de módulos Gradle arbitrários, múltiplas plataformas Android, plugin SPI ou análise semântica completa só devem ser consideradas concluídas quando existir suporte real no nosso modelo e motor de build.
