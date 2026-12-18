# Agentes externos no Android e Termux

Estado revisto em 18 de dezembro de 2026. A presença de um executável no `PATH` não prova que a ABI, o runtime ou a autenticação funcionem. No painel do AMATCH:

- **Encontrado** significa que existe um ficheiro executável no `PATH` do processo ou em `files/agents/bin`.
- **Compatível** significa que `--version` terminou com código zero neste dispositivo. Isto confirma o arranque básico, não todas as funções do CLI.
- **Autenticado** significa que o comando local de estado do fornecedor confirmou uma sessão. O app não lê nem mostra tokens.
- **Incompatível** significa que o executável foi encontrado, mas não conseguiu iniciar ou validar a versão neste ambiente.

## Ubuntu no terminal do AMATCH

O painel do terminal pode preparar uma raiz Ubuntu 24.04 ARM64 privada, sem root do Android. A instalação deixa os CLIs a cargo do utilizador. No menu do terminal, use **Comandos para agentes CLI** para copiar uma instalação, ou abra a shell Ubuntu e execute `agent-setup` para ver os comandos preparados.

Instale os pacotes base antes do CLI escolhido:

```sh
apt update && apt install -y ca-certificates curl git python3 python3-pip
```

Para os CLIs distribuídos pelo npm, prepare Node.js 22:

```sh
curl -fsSL https://deb.nodesource.com/setup_22.x | bash -
apt install -y nodejs
```

Comandos prontos:

```sh
# OpenCode
curl -fsSL https://opencode.ai/v2/install | bash

# Meta Muse Code
curl -fsSL https://dev.meta.ai/install.sh | bash

# OpenAI Codex CLI
npm install -g @openai/codex@latest

# Claude Code
curl -fsSL https://claude.ai/install.sh | bash

# Qwen Code
curl -fsSL https://qwen-code-assets.oss-cn-hangzhou.aliyuncs.com/installation/install-qwen-standalone.sh | bash

# Google Antigravity CLI
curl -fsSL https://antigravity.google/cli/install.sh | bash

# Kiro CLI
curl -fsSL https://cli.kiro.dev/install | bash

# Goose CLI
curl -fsSL https://github.com/aaif-goose/goose/releases/download/stable/download_cli.sh | bash

# Aider
curl -LsSf https://aider.chat/install.sh | sh

# Gemini CLI (requer API key ou acesso Enterprise para autenticar)
npm install -g @google/gemini-cli
```

Os comandos `opencode`, `muse`, `codex`, `claude`, `qwen`, `agy`, `kiro-cli`, `goose`, `aider` e `gemini` encaminham para o Ubuntu privado quando o CLI correspondente estiver instalado. A shell do Ubuntu abre no workspace atual. Para contas Google individuais, use Antigravity CLI: desde 18 de junho de 2026 o Gemini CLI deixou de atender essas contas; Gemini CLI continua disponível com API key ou acesso Enterprise.

## Codex CLI

A documentação oficial disponibiliza instaladores para sistemas desktop e uma alternativa por npm. A documentação não lista Android ou Termux como plataformas suportadas. O npm requer uma instalação compatível de Node.js/npm; o comando não transforma o Android numa plataforma suportada.

Num sistema desktop compatível, os exemplos oficiais incluem:

```sh
curl -fsSL https://chatgpt.com/codex/install.sh | sh
# Alternativa oficial via npm:
npm install -g @openai/codex@latest
codex --version
codex
```

No primeiro arranque, escolha o método de autenticação apresentado pelo CLI. Para verificar a sessão, use `codex login status`. Para atualizar ou remover a instalação, use o método de instalação escolhido; por exemplo, instalações npm podem ser atualizadas com `npm install -g @openai/codex@latest` e removidas com `npm uninstall -g @openai/codex`.

## Claude Code

A Anthropic lista macOS, Windows e distribuições Linux; Android não aparece nos requisitos oficiais. O app oferece uma preparação ARM64 própria, que combina o pacote oficial com um runtime Android. Esse caminho é uma adaptação do AMATCH: só é apresentado como executável depois de passar `claude --version` no dispositivo.

Para uma plataforma oficialmente suportada, a instalação nativa recomendada e a verificação são:

```sh
curl -fsSL https://claude.ai/install.sh | bash
claude --version
claude doctor
claude
```

Entre com a conta pelo fluxo do CLI (ou use `/login` quando a sessão interativa solicitar). A instalação nativa atualiza automaticamente; `claude doctor` ajuda a diagnosticar. A remoção depende do método: a página oficial documenta, por exemplo, remoção do diretório nativo em Linux/macOS e `npm uninstall -g @anthropic-ai/claude-code` para instalações npm. No app, use o botão de atualização do próprio AMATCH; não aplique o updater desktop ao runtime Android.

## Google Antigravity CLI

O instalador oficial do CLI cobre macOS, Linux e Googlebook. O requisito Linux documentado inclui `glibc >= 2.28` e `glibcxx >= 3.4.25`; Android usa Bionic, por isso um binário Linux encontrado no Termux pode ser incompatível. Não instale este CLI no Android com a expectativa de suporte garantido.

Em macOS/Linux/Googlebook compatíveis, a documentação oficial mostra:

```sh
curl -fsSL https://antigravity.google/cli/install.sh | bash
agy --version
agy login
agy login --status
agy update
```

`agy login --status` devolve código zero quando existe sessão. `agy logout` termina a sessão. A documentação atual não descreve um comando completo de remoção do CLI; antes de apagar ficheiros manualmente, consulte os caminhos da instalação na documentação e preserve os dados de configuração que queira manter. Para uso em navegador móvel, consulte a opção Antigravity Web/Remote Agents e os respetivos requisitos de conta.

## Diagnóstico no AMATCH

1. Atualize a lista de agentes no painel.
2. Confirme o caminho apresentado e o `PATH` do próprio app. Um comando instalado numa sessão Termux separada pode não estar visível para outra aplicação Android.
3. Se o estado for **Incompatível**, a falha de `--version` é o limite observado; instalar novamente o mesmo binário não corrige uma ABI incompatível.
4. Se for **Sem login**, abra a TUI do agente e conclua a autenticação do fornecedor.
5. Se a TUI falhar depois da verificação de versão, trate isso como falha de runtime ou de rede; o probe não valida cada recurso do agente.

## Fontes oficiais

- [Ubuntu Base 24.04 ARM64](https://cdimages.ubuntu.com/ubuntu-base/releases/24.04/release/)
- [OpenCode: instalação](https://opencode.ai/docs/)
- [Meta Muse Code: instalação](https://dev.meta.ai/docs/muse-code)
- [Google Antigravity CLI: instalação](https://antigravity.google/docs/cli/getting-started)
- [Kiro CLI: instalação](https://kiro.dev/docs/cli/)
- [Goose CLI: quickstart](https://goose-docs.ai/docs/quickstart/)
- [Aider: instalação](https://aider.chat/docs/install.html)
- [Gemini CLI: instalação](https://github.com/google-gemini/gemini-cli/blob/main/docs/get-started/installation.mdx)
- [Google: transição de Gemini CLI para Antigravity CLI](https://developers.googleblog.com/an-important-update-transitioning-gemini-cli-to-antigravity-cli/)
- [OpenAI Codex CLI: instalação e início](https://developers.openai.com/codex/cli)
- [OpenAI: autenticação do CLI](https://learn.chatgpt.com/docs/auth?surface=cli)
- [Anthropic Claude Code: requisitos, instalação, atualização e remoção](https://code.claude.com/docs/en/setup)
- [Google Antigravity: início e instalação do CLI](https://antigravity.google/docs/getting-started/?tab=cli)
- [Google Antigravity: autenticação](https://antigravity.google/docs/install/?tab=cli)
- [Google Antigravity: referência de comandos](https://antigravity.google/docs/cli/reference/)
