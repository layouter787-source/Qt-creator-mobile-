package com.amatchstudio.code.ide

/**
 * Agentes CLI que a aplicação sabe instalar, sempre a partir do canal do próprio fornecedor.
 *
 * Nada é instalado sem o utilizador carregar no botão. Outros agentes juntam-se com
 * `agent-setup add` ou pelo botão "Adicionar agente" (ver [CustomAgents]).
 */
internal data class AgentCliDefinition(
    val id: String,
    val name: String,
    val commandName: String,
    val description: String,
    val installCommand: String,
    val verifyCommand: String,
    val runtimeRequirement: String,
    val architectureNote: String,
    val documentationUrl: String,
) {
    /** Pacote npm: o `agent-setup` instala o Node.js antes. */
    val needsNode: Boolean get() = installCommand.startsWith("npm_global ")
    /** Pacote do PyPI: o `agent-setup` instala o uv antes. */
    val needsUv: Boolean get() = installCommand.startsWith("uv_tool ")
}

/** Megabytes a transferir e a ocupar no telemóvel. */
internal data class InstallSize(val download: Int, val disk: Int)

internal data class TerminalRuntimeAction(
    val id: String,
    val title: String,
    val description: String,
    val command: String,
)

internal object AgentCliCatalog {
    const val BASE_PACKAGES =
        "ca-certificates curl wget git gh ripgrep less nano unzip zip xz-utils bzip2 file procps openssh-client python3"
    const val BUILD_PACKAGES = "python3-venv python3-pip pipx build-essential pkg-config libssl-dev"

    val baseTools = TerminalRuntimeAction(
        id = "base-tools",
        title = "Preparar ferramentas base",
        description = "Certificados, Git, curl, ripgrep, Python e utilitários Linux.",
        command = "agent-setup base",
    )

    val buildTools = TerminalRuntimeAction(
        id = "build-tools",
        title = "Instalar compiladores Linux",
        description = "GCC, make, pip, pipx e cabeçalhos para compilar extensões nativas.",
        command = "agent-setup build",
    )

    val node22 = TerminalRuntimeAction(
        id = "node22",
        title = "Instalar Node.js 22 LTS",
        description = "Pacote oficial do nodejs.org. Os agentes publicados no npm instalam-no sozinhos.",
        command = "agent-setup node",
    )

    private fun npm(id: String, name: String, command: String, pkg: String, description: String, url: String) = AgentCliDefinition(
        id, name, command, description, "npm_global $pkg@latest", "$command --version",
        "Pacote npm $pkg. O Node.js 22 é instalado automaticamente.", "", url,
    )

    private fun python(id: String, name: String, command: String, pkg: String, description: String, url: String) = AgentCliDefinition(
        id, name, command, description, "uv_tool $pkg", "$command --version",
        "Pacote $pkg do PyPI, num ambiente Python próprio.", "", url,
    )

    private fun installer(id: String, name: String, command: String, install: String, description: String, url: String, note: String = "") =
        AgentCliDefinition(id, name, command, description, install, "$command --version", "Instalador do fornecedor.", note, url)

    val agents: List<AgentCliDefinition> = listOf(
        npm("claude-code", "Claude Code", "claude", "@anthropic-ai/claude-code", "Agente da Anthropic: lê o projeto, edita ficheiros e corre comandos.", "https://code.claude.com/docs/en/setup"),
        npm("codex", "OpenAI Codex CLI", "codex", "@openai/codex", "Agente da OpenAI com interface completa no terminal.", "https://github.com/openai/codex"),
        npm("opencode", "OpenCode", "opencode", "opencode-ai", "Agente aberto, compatível com dezenas de fornecedores de modelos.", "https://opencode.ai/"),
        installer("muse-code", "Meta Muse Code", "muse", "curl -fsSL https://dev.meta.ai/install.sh | bash", "Agente da Meta para o terminal.", "https://dev.meta.ai/docs/muse-code", "No Android a proteção bwrap não funciona. Se uma ferramenta falhar, o agente aceita --disable-sandbox."),
        installer("antigravity", "Google Antigravity CLI", "agy", "curl -fsSL https://antigravity.google/cli/install.sh | bash", "Agente da Google; sucede ao Gemini CLI.", "https://antigravity.google/docs/getting-started/?app=antigravity&tab=cli", "Há relatos de falha ao arrancar em ARM64 cujo kernel usa endereços de 39 bits, comum em telemóveis."),
        npm("gemini-cli", "Gemini CLI", "gemini", "@google/gemini-cli", "Agente aberto da Google. Para contas novas a Google recomenda o Antigravity.", "https://geminicli.com/docs/get-started/installation/"),
        npm("github-copilot", "GitHub Copilot CLI", "copilot", "@github/copilot", "Agente do GitHub, integrado com issues e pull requests.", "https://docs.github.com/en/copilot/how-tos/copilot-cli/set-up-copilot-cli/install-copilot-cli"),
        installer("cursor", "Cursor CLI", "cursor-agent", "curl -fsS https://cursor.com/install | bash", "Agente do Cursor no terminal.", "https://cursor.com/cli", "O fornecedor publica ARM64, mas há relatos de falhas nessa arquitetura."),
        npm("grok", "Grok", "grok", "@xai-official/grok", "Agente oficial da xAI.", "https://x.ai/cli"),
        npm("qwen-code", "Qwen Code", "qwen", "@qwen-code/qwen-code", "Agente aberto da Alibaba para os modelos Qwen.", "https://qwenlm.github.io/qwen-code-docs/en/users/quickstart/"),
        npm("kimi-code", "Kimi Code CLI", "kimi", "@moonshot-ai/kimi-code", "Agente da Moonshot AI.", "https://github.com/MoonshotAI/kimi-code"),
        npm("minimax-code", "MiniMax Code", "mcode", "@minimax-ai/code", "Agente da MiniMax.", "https://code.minimax.io/docs/cli/quick-start"),
        npm("mimo-code", "Xiaomi MiMo Code", "mimo", "@mimo-ai/cli", "Agente aberto da Xiaomi.", "https://github.com/XiaomiMiMo/MiMo-Code"),
        python("mistral-vibe", "Mistral Vibe", "vibe", "mistral-vibe", "Agente aberto da Mistral.", "https://github.com/mistralai/mistral-vibe"),
        npm("junie", "JetBrains Junie", "junie", "@jetbrains/junie", "Agente da JetBrains.", "https://github.com/JetBrains/junie"),
        installer("kiro", "Kiro CLI", "kiro-cli", "curl -fsSL https://cli.kiro.dev/install | bash", "Agente da AWS, sucessor do Amazon Q no terminal.", "https://kiro.dev/docs/cli/"),
        npm("droid", "Factory Droid", "droid", "droid", "Agente da Factory.", "https://docs.factory.ai/"),
        npm("amp", "Amp", "amp", "@ampcode/cli", "Agente Amp, criado na Sourcegraph.", "https://ampcode.com/"),
        npm("auggie", "Augment Auggie", "auggie", "@augmentcode/auggie", "Agente da Augment Code.", "https://docs.augmentcode.com/cli/overview"),
        npm("qoder", "Qoder CLI", "qodercli", "@qoder-ai/qodercli", "Agente Qoder, da Alibaba.", "https://qoder.com/cli"),
        npm("codebuddy", "CodeBuddy Code", "codebuddy", "@tencent-ai/codebuddy-code", "Agente da Tencent.", "https://cnb.cool/codebuddy/codebuddy-code"),
        npm("cline", "Cline CLI", "cline", "cline", "Agente aberto que planeia, edita e corre comandos.", "https://github.com/cline/cline"),
        npm("kilo", "Kilo Code CLI", "kilo", "@kilocode/cli", "Agente aberto com centenas de modelos.", "https://github.com/Kilo-Org/kilocode"),
        npm("crush", "Crush", "crush", "@charmland/crush", "Agente aberto da Charm, com uma interface muito cuidada.", "https://github.com/charmbracelet/crush"),
        npm("pi", "Pi", "pi", "@earendil-works/pi-coding-agent", "Agente aberto, pequeno e extensível.", "https://github.com/earendil-works/pi"),
        installer("goose", "Goose CLI", "goose", "curl -fsSL https://github.com/aaif-goose/goose/releases/download/stable/download_cli.sh | CONFIGURE=false bash", "Agente aberto com extensões MCP.", "https://github.com/aaif-goose/goose"),
        npm("continue", "Continue CLI", "cn", "@continuedev/cli", "Agente aberto da Continue.", "https://github.com/continuedev/continue"),
        npm("forge", "ForgeCode", "forge", "forgecode", "Agente aberto com mais de 300 modelos.", "https://github.com/antinomyhq/forge"),
        npm("every-code", "Every Code", "coder", "@just-every/code", "Variante aberta do Codex com vários agentes e fornecedores.", "https://github.com/just-every/code"),
        npm("letta-code", "Letta Code", "letta", "@letta-ai/letta-code", "Agente aberto com memória entre sessões.", "https://github.com/letta-ai/letta-code")
            .let { it.copy(installCommand = "apt_install make g++ && ${it.installCommand}") }, // compila o node-pty
        npm("nanocoder", "Nanocoder", "nanocoder", "@nanocollective/nanocoder", "Agente aberto pensado para modelos locais.", "https://github.com/Nano-Collective/nanocoder"),
        npm("command-code", "Command Code", "command-code", "command-code", "Agente que aprende o teu estilo de código.", "https://commandcode.ai/"),
        npm("freebuff", "Freebuff", "freebuff", "freebuff", "Agente gratuito; substitui o Codebuff.", "https://freebuff.com"),
        python("openhands", "OpenHands CLI", "openhands", "openhands --with authlib", "Agente aberto OpenHands no terminal.", "https://github.com/All-Hands-AI/OpenHands"),
        python("hermes", "Hermes Agent", "hermes", "hermes-agent", "Agente aberto da Nous Research, com memória e skills.", "https://github.com/NousResearch/hermes-agent"),
        python("aider", "Aider", "aider", "aider-chat", "Edição a pares com integração Git.", "https://aider.chat/docs/install.html"),
        python("gptme", "gptme", "gptme", "gptme", "Agente aberto que corre código e edita ficheiros.", "https://gptme.org/docs/"),
    )

    /**
     * Medido em dezembro de 2026 com os pacotes linux/arm64 de cada fornecedor, sem contar o Node.js nem o uv.
     * Falta aqui quem só publica por um instalador próprio que não foi possível medir: não se inventa um número.
     */
    val sizes: Map<String, InstallSize> = mapOf(
        "amp" to InstallSize(76, 158), "auggie" to InstallSize(21, 75), "claude-code" to InstallSize(171, 351), "cline" to InstallSize(114, 429),
        "codebuddy" to InstallSize(118, 441), "codex" to InstallSize(170, 437), "command-code" to InstallSize(89, 199), "continue" to InstallSize(26, 84),
        "crush" to InstallSize(32, 117), "droid" to InstallSize(105, 181), "every-code" to InstallSize(29, 58), "forge" to InstallSize(180, 402),
        "gemini-cli" to InstallSize(27, 129), "github-copilot" to InstallSize(186, 247), "grok" to InstallSize(60, 59), "junie" to InstallSize(326, 428),
        "kilo" to InstallSize(86, 345), "kimi-code" to InstallSize(18, 60), "letta-code" to InstallSize(86, 464), "minimax-code" to InstallSize(122, 314),
        "nanocoder" to InstallSize(85, 301), "opencode" to InstallSize(117, 213), "pi" to InstallSize(35, 179), "qoder" to InstallSize(55, 132),
        "qwen-code" to InstallSize(132, 338), "mistral-vibe" to InstallSize(129, 464), "openhands" to InstallSize(147, 541), "hermes" to InstallSize(37, 150),
        "aider" to InstallSize(113, 563), "gptme" to InstallSize(40, 184), "goose" to InstallSize(56, 201),
    )

    /** O que se instala uma só vez e serve a todos os agentes npm ou Python. */
    val nodeSize = InstallSize(30, 211)
    val uvSize = InstallSize(17, 34)

    fun find(id: String): AgentCliDefinition? = agents.firstOrNull { it.id == id }

    init {
        require(agents.map { it.id }.distinct().size == agents.size) {
            "Agent CLI catalogue contains duplicate identifiers."
        }
        require(agents.map { it.commandName }.distinct().size == agents.size) {
            "Agent CLI catalogue contains duplicate command names."
        }
    }
}
