# Identidade visual do AMATCH Studio Code

Tudo o que se segue está definido em `IdeTheme.kt`, `IdeUiMetrics.kt`, `IdeWidgets.kt` e `IdeControls.kt`.
Os ecrãs usam estes valores; não escrevem cores nem cantos próprios.

## Cor
| Uso | Cor |
|---|---|
| Fundo (tinta) | `#0C1220` |
| Painel | `#131B2C` |
| Painel elevado | `#1C263B` |
| Destaque (brasa) | `#FF8A4C` |
| Sucesso, aviso, erro | `#3FD6A2`, `#FFCB57`, `#FF6F85` |
| Fundo do terminal | `#080D18` |

## Letra
Títulos em Red Hat Display, texto em Red Hat Text, código em JetBrains Mono (as três com licença OFL).

## Formas
- Painéis planos com contorno de 1 dp e cantos de 12 dp. Sem sombras nem gradientes.
- Botões, campos, escolhas e interruptores com cantos de 8 dp. Não há comprimidos.

## O cursor
A barra do "A" no logótipo é um cursor. O que está selecionado é marcado por esse cursor: um traço de 3 dp na cor
de destaque, em cima nas abas do editor e na navegação, em baixo nos separadores (`Modifier.selectionCursor`).

## Ícones
Lucide (licença ISC). Os símbolos das linguagens são desenhos próprios, em `LanguageIcons.kt`: não são logótipos oficiais nem letras. Na lista de agentes de IA aparece o logótipo oficial de cada um (`AgentLogos.kt`), só para o identificar.
