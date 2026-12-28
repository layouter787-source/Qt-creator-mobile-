# Idiomas da aplicação

A interface segue o idioma do telemóvel. Em **Definições > Idioma** pode escolher-se outro.

| Idioma | De onde vem |
| --- | --- |
| Português | o original, escrito no código |
| Inglês | `app/src/main/assets/i18n/en.tsv`, revisto à mão |
| es, fr, de, it, ru, zh, ja, ko, ar, hi, id, tr | os textos mais vistos em `core.tsv`; o resto traduzido no aparelho |
| Outros 45 | traduzidos do inglês no próprio aparelho com o ML Kit da Google |

Se nenhum idioma do telemóvel estiver na lista, a app usa inglês.

## Como funciona

- `Languages.detect` escolhe o primeiro idioma do telemóvel que a app sabe mostrar.
- Os ecrãs usam `com.amatchstudio.code.i18n.Text` e `Icon`, que passam o texto por `tr()`. Um texto que não está no catálogo aparece como está.
- `RawText` é para o que não é da app: nomes de projetos e ficheiros, commits, código. Nunca se traduz.
- `{}` no catálogo marca uma parte variável. Uma tradução que perca ou troque uma dessas partes é rejeitada e fica o inglês.
- Num idioma traduzido, o modelo (cerca de 35 MB) é descarregado uma vez. Em modo automático espera por Wi-Fi; quem escolhe o idioma à mão descarrega logo. As traduções ficam em `files/i18n/`.
- A pessoa escolhe a direção da interface em qualquer idioma. Até escolher, árabe, hebraico, persa e urdu usam a direita para a esquerda e os outros a esquerda para a direita. O código e o terminal ficam sempre da esquerda para a direita.
- O agente de IA responde no idioma da última mensagem da pessoa. O ditado usa o idioma da interface.

## Acrescentar um texto

Escreve o texto em português no código e junta uma linha a `en.tsv`: português, tabulação, inglês. Muda-se o catálogo, e os outros idiomas são traduzidos de novo.

## Limites

- A tradução automática pode escolher termos pouco naturais, sobretudo em palavras soltas.
- As mensagens dos compiladores, do Git e dos agentes de terminal aparecem no idioma dessas ferramentas.
- O ML Kit não é código aberto e pode enviar à Google estatísticas de utilização. Só é iniciado quando se usa um idioma traduzido.
