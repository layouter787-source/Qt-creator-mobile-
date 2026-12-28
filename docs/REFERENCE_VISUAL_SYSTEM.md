# Sistema visual do AMATCH STUDIO CODE

> Substituído por [IDENTIDADE_VISUAL.md](IDENTIDADE_VISUAL.md). Fica como registo histórico: a app já não usa estas medidas de cantos, cores e tipografia.

## Referência estudada

Foi feita uma leitura do código público do CodeAssist, com foco em:

- `CaIcons.kt`: família de ícones de contorno desenhados numa grelha de 24 dp, com traço de 1,7 dp e extremidades/junções arredondadas.
- `MaterialSymbols.kt` e `CaSymbols.kt`: utilização de Material Symbols Rounded no ecrã inicial e nas áreas de navegação.
- `Theme.kt`: escala de espaçamento de 4 dp, tokens de cantos e tipografia.
- `BuildDock.kt`, `BuildConsole.kt`, `ToolWindowHeader.kt`, `EditorChrome.kt` e `BottomNav.kt`: dimensões reais de barras, painéis, controlos e ícones.

Código de referência: https://github.com/tyron12233/CodeAssist

O AMATCH STUDIO CODE não copia os ficheiros de código nem os recursos gráficos do CodeAssist. Os ícones em `IdeIcons.kt` são vetores próprios com uma linguagem visual de contorno consistente.

## Escala de ícones

| Uso | Dimensão do glifo |
|---|---:|
| Ícone pequeno em texto/estado | 14 dp |
| Ícone auxiliar | 16 dp |
| Barra de ferramentas | 18 dp |
| Botão comum | 20 dp |
| Navegação e ação principal | 24 dp |
| Ilustração/estado vazio | 28 dp |

Os vetores usam um viewport de 24 × 24 dp e traço de 1,8 dp, com extremidades arredondadas. A área clicável não deve ser igual ao glifo: o alvo de toque mínimo é 44 × 44 dp.

## Espaçamento

A unidade base é 4 dp. Os espaçamentos normalizados são 4, 8, 12, 16, 20, 24, 28, 32, 40 e 48 dp.

## Cantos

| Token | Raio |
|---|---:|
| Extra small | 6 dp |
| Small | 9 dp |
| Controlos | 12 dp |
| Médio | 14 dp |
| Cartões/painéis | 18 dp |
| Extra large | 24 dp |
| Folhas/painéis móveis | 26 dp |
| Pílula | 999 dp |

## Dimensões estruturais

| Componente | Dimensão de referência |
|---|---:|
| Barra superior | 52 dp |
| Cabeçalho de painel | 40 dp |
| Dock inferior | 60 dp |
| Tile do projeto | 40 dp |
| Linha da árvore | mínimo 40 dp |
| Navegação inferior compacta | 64 dp |
| Botão normal | 40 dp |

## Tipografia

A hierarquia base usa 11/12 dp para metadados, 13 dp para texto auxiliar, 15/16 dp para corpo, 17/20 dp para títulos de cartão e 23/28 dp para títulos de página. Texto de código permanece em família monoespaçada, separado da tipografia da interface.

## Regras de consistência

1. Não misturar emojis e glifos Unicode com ícones vetoriais na árvore de ficheiros ou nas barras de ferramentas.
2. Usar a mesma família de ícones e a mesma escala em Home, Editor, Explorador, Build e Logcat.
3. Manter pelo menos 44 dp de área clicável em ações de toque, mesmo quando o ícone tem 16–20 dp.
4. Usar raios de 12 dp nos controlos, 18 dp nos cartões e 24–26 dp em painéis/folhas maiores.
5. Não aumentar ícones proporcionalmente ao tamanho da fonte do sistema; os glifos mantêm tamanho em dp e os textos respeitam a escala de acessibilidade.
