# Ligação ao GitHub

A pessoa liga a conta em **Definições › GitHub**. A partir daí a app lista, clona, cria e publica repositórios, abre pull requests e mostra issues e execuções do Actions.

## Entrar

- **Token** (funciona sempre): a app abre a página do GitHub com as permissões `repo`, `workflow`, `read:org` e `gist` já escolhidas; a pessoa confirma e cola o token.
- **Entrar com o GitHub** (código no navegador): só aparece quando a app é compilada com o identificador de uma OAuth App com *Device Flow* ativo:

  ```
  ./gradlew :app:assembleDebug -PGITHUB_OAUTH_CLIENT_ID=<identificador>
  ```

  O identificador é público. Não há nenhum segredo na app.

## Quem usa a conta

| Quem | Como |
| --- | --- |
| Painel Git | `WorkspaceGitManager`, autenticado pelo ambiente e só para `https://github.com/` |
| Terminal, Claude Code e outros agentes CLI | `GH_TOKEN`, `GITHUB_TOKEN` e a mesma configuração do Git; o `gh` faz parte dos pacotes base do Ubuntu |
| Agente do chat | ferramenta `github_api`: leituras diretas; tudo o que altera espera aprovação |

O interruptor **Agentes e terminal usam esta conta** corta o acesso aos dois últimos. Vale para as sessões abertas depois da mudança.

## Segurança

- O token é cifrado com uma chave do Android Keystore e nunca é escrito em claro num ficheiro nem posto na linha de comandos.
- O cliente não segue redirecionamentos para outros servidores.
- Um programa que corra no terminal com a partilha ligada consegue ler o token, tal como num computador com `GH_TOKEN` definido.
- Commits com `.env`, chaves de assinatura e `local.properties` são recusados.
