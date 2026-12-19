# Catálogo de agentes CLI — AMATCH Studio Code

O terminal principal disponibiliza Ubuntu Base 24.04.5 ARM64 como userland privado, iniciado sobre o kernel Android através de PRoot. Os agentes abaixo são instalados dentro dessa distribuição. O catálogo é extensível e não pretende ser uma lista eterna de todos os agentes existentes; fornecedores publicam novas CLIs e mudam os métodos de instalação.

## Agentes disponíveis

| Agente | Comando | Instalação oficial | Requisito principal |
|---|---|---|---|
| OpenAI Codex CLI | `codex` | `curl -fsSL https://chatgpt.com/codex/install.sh | sh` | Publica Linux ARM64 musl; verificar execução no PRoot. |
| Claude Code | `claude` | `curl -fsSL https://claude.ai/install.sh | bash` | Linux ARM64; 4 GB RAM ou mais; localização suportada. |
| OpenCode | `opencode` | `curl -fsSL https://opencode.ai/v2/install | bash` | Publica pacotes Linux ARM64. |
| Qwen Code | `qwen` | `curl -fsSL https://qwen-code-assets.oss-cn-hangzhou.aliyuncs.com/installation/install-qwen-standalone.sh | bash` | Instalador autónomo; fallback npm precisa Node.js 22+. |
| Meta Muse Code | `muse` | `curl -fsSL https://dev.meta.ai/install.sh | bash` | Linux documentado; confirmar binário/arquitetura no aparelho. |
| Google Antigravity CLI | `agy` | `curl -fsSL https://antigravity.google/cli/install.sh | bash` | Linux documentado; confirmar binário/arquitetura no aparelho. |
| Kimi Code CLI | `kimi` | `curl -fsSL https://code.kimi.ai/kimi-code/install.sh | bash` | Instalador autónomo; método npm requer Node.js 22.19+. |
| GitHub Copilot CLI | `copilot` | `curl -fsSL https://gh.io/copilot-install | bash` | Bibliotecas OpenSSL; método npm requer Node.js 22+. |
| MiniMax Code CLI | `mcode` | `curl -fsSL https://filecdn.minimax.chat/public/install.sh | bash` | Instalador prepara Node compatível; método manual requer Node.js 22.19+ ou 24/25/26. |
| Kiro CLI | `kiro-cli` | `curl -fsSL https://cli.kiro.dev/install | bash` | Linux com glibc 2.34+ ou variante musl. |
| Goose CLI | `goose` | `curl -fsSL https://github.com/aaif-goose/goose/releases/download/stable/download_cli.sh | CONFIGURE=false bash` | Releases Linux ARM64 publicadas; instalador suporta arm64/aarch64. |
| Aider | `aider` | `curl -LsSf https://aider.chat/install.sh | sh` | Instalador Python/uv; validar wheels e dependências ARM64. |
| Gemini CLI (legado/transição) | `gemini` | `npm install -g @google/gemini-cli` | Node.js 20+; documentação atual indica migração para Antigravity. |

## Comandos de gestão

O gestor visual da IDE apresenta os requisitos e a documentação oficial e pede confirmação antes de enviar um instalador à sessão Ubuntu ativa. O terminal mostra o output do instalador e executa o comando de versão no final.

Dentro do Ubuntu, o comando `agent-setup` oferece:

```sh
agent-setup list
agent-setup base
agent-setup node
agent-setup install codex
agent-setup update qwen-code
agent-setup verify
```

`agent-setup base` instala certificados, curl, wget, Git, Python 3, venv, pipx, utilitários de arquivo e ferramentas de compilação. `agent-setup node` instala Node.js 22 LTS para CLIs que precisam de Node.

Cada agente é instalado individualmente. Não existe um instalador universal capaz de garantir todas as CLIs no mesmo Android: os fornecedores usam binários e requisitos diferentes, e algumas ferramentas precisam de recursos do kernel que PRoot não fornece.

## Estado de compatibilidade

A UI separa três factos distintos:

1. O comando de instalação terminou sem erro.
2. O executável existe e responde ao comando `--version`.
3. O agente iniciou, autenticou e executou uma tarefa real no Android/PRoot.

Só os dois primeiros podem ser verificados automaticamente pelo gestor. O terceiro requer teste no aparelho. Não interpretar a presença do executável como garantia de compatibilidade plena.

## Limites da distribuição Ubuntu no Android

Ubuntu Base fornece os programas de utilizador, bibliotecas, apt e Bash. PRoot executa este userland no kernel Android com as permissões normais da aplicação. Não há kernel Ubuntu, root real, systemd, namespaces, cgroups, módulos de kernel, FUSE, iptables, mounts reais ou Docker daemon. Agentes que dependem de sandbox baseado em namespaces ou funcionalidades do kernel podem não funcionar.

## Produtos com nomes semelhantes

- **Claude Code** é o agente terminal da Anthropic (`claude`).
- **Google Antigravity CLI** é o agente terminal Google (`agy`).
- **Google Cloud Code** é uma extensão de desenvolvimento para IDEs, não um agente CLI autónomo equivalente.
- **Gemini CLI** está em transição para Antigravity; mantém-se no catálogo apenas por compatibilidade com instalações/contas existentes.

## Fontes oficiais

- Codex: https://github.com/openai/codex
- Claude Code: https://code.claude.com/docs/en/setup
- OpenCode: https://opencode.ai/
- Qwen Code: https://qwenlm.github.io/qwen-code-docs/en/users/quickstart/
- Meta Muse Code: https://dev.meta.ai/docs/muse-code
- Antigravity CLI: https://antigravity.google/docs/getting-started/?app=antigravity&tab=cli
- Kimi Code: https://www.kimi.com/code/docs/en/kimi-code-cli/guides/getting-started.html
- GitHub Copilot CLI: https://docs.github.com/en/copilot/how-tos/copilot-cli/set-up-copilot-cli/install-copilot-cli
- MiniMax Code: https://code.minimax.io/docs/cli/quick-start
- Kiro CLI: https://kiro.dev/docs/cli/
- Goose: https://github.com/aaif-goose/goose
- Aider: https://aider.chat/docs/install.html
- Gemini CLI: https://geminicli.com/docs/get-started/installation/