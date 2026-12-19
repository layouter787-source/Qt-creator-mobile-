package com.amatchstudio.code.ide

/**
 * Extensible catalogue of upstream coding-agent CLIs.
 *
 * Installer commands are the current Linux commands documented by each upstream project.
 * They execute only after a user presses the install/update action in the Ubuntu PTY.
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
)

internal data class TerminalRuntimeAction(
    val id: String,
    val title: String,
    val description: String,
    val command: String,
    val verifyCommand: String,
)

internal object AgentCliCatalog {
    val baseTools = TerminalRuntimeAction(
        id = "base-tools",
        title = "Preparar ferramentas base",
        description = "Atualiza APT e instala certificados, Git, curl, Python, pipx, compiladores e utilitários Linux.",
        command = "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y ca-certificates curl wget git unzip zip xz-utils tar gzip file procps python3 python3-venv python3-pip pipx build-essential pkg-config libssl-dev",
        verifyCommand = "git --version && python3 --version && pipx --version && gcc --version",
    )

    val node22 = TerminalRuntimeAction(
        id = "node22",
        title = "Instalar Node.js 22 LTS",
        description = "Runtime recomendado para Qwen Code e Gemini CLI, e também útil para CLIs publicados no npm.",
        command = "curl -fsSL https://deb.nodesource.com/setup_22.x | bash - && apt-get install -y nodejs",
        verifyCommand = "node --version && npm --version",
    )

    val agents: List<AgentCliDefinition> = listOf(
        AgentCliDefinition(
            id = "codex",
            name = "OpenAI Codex CLI",
            commandName = "codex",
            description = "Agente de programação OpenAI com TUI, edição de repositórios e execução de tarefas.",
            installCommand = "curl -fsSL https://chatgpt.com/codex/install.sh | sh",
            verifyCommand = "codex --version",
            runtimeRequirement = "Instalador nativo Linux; não precisa de Node.js.",
            architectureNote = "O projeto publica binário Linux ARM64. A execução no PRoot Android ainda deve ser validada no aparelho.",
            documentationUrl = "https://github.com/openai/codex",
        ),
        AgentCliDefinition(
            id = "claude-code",
            name = "Claude Code",
            commandName = "claude",
            description = "Agente de programação Anthropic para trabalhar em projetos diretamente no terminal.",
            installCommand = "curl -fsSL https://claude.ai/install.sh | bash",
            verifyCommand = "claude --version",
            runtimeRequirement = "Linux ARM64; documentação indica 4 GB de RAM ou mais e ligação à Internet.",
            architectureNote = "ARM64 Linux é suportado pelo fornecedor; autenticação e disponibilidade dependem da região/conta.",
            documentationUrl = "https://code.claude.com/docs/en/setup",
        ),
        AgentCliDefinition(
            id = "opencode",
            name = "OpenCode",
            commandName = "opencode",
            description = "Agente open source com TUI e suporte a vários fornecedores e modelos.",
            installCommand = "curl -fsSL https://opencode.ai/v2/install | bash",
            verifyCommand = "opencode --version",
            runtimeRequirement = "Instalador Linux próprio; Node.js não é necessário para o método recomendado.",
            architectureNote = "O fornecedor publica também pacotes Linux ARM64. A compatibilidade de cada integração/provedor é independente.",
            documentationUrl = "https://opencode.ai/",
        ),
        AgentCliDefinition(
            id = "qwen-code",
            name = "Qwen Code",
            commandName = "qwen",
            description = "Agente de código Qwen com modo interativo e autenticação por conta ou token/API.",
            installCommand = "curl -fsSL https://qwen-code-assets.oss-cn-hangzhou.aliyuncs.com/installation/install-qwen-standalone.sh | bash",
            verifyCommand = "qwen --version",
            runtimeRequirement = "Instalador autónomo recomendado; fallback npm requer Node.js 22 ou superior.",
            architectureNote = "O instalador escolhe o pacote disponível e pode recorrer ao npm. Validar o resultado com qwen --version.",
            documentationUrl = "https://qwenlm.github.io/qwen-code-docs/en/users/quickstart/",
        ),
        AgentCliDefinition(
            id = "muse-code",
            name = "Meta Muse Code",
            commandName = "muse",
            description = "Agente Meta para terminal e CI, com execução interativa e modo headless.",
            installCommand = "curl -fsSL https://dev.meta.ai/install.sh | bash",
            verifyCommand = "muse --version",
            runtimeRequirement = "Instalador nativo Linux; autenticação por sessão ou META_API_KEY.",
            architectureNote = "A documentação declara Linux, mas não especifica claramente ARM64 para todos os releases. O teste de versão no PRoot é obrigatório.",
            documentationUrl = "https://dev.meta.ai/docs/muse-code",
        ),
        AgentCliDefinition(
            id = "antigravity",
            name = "Google Antigravity CLI",
            commandName = "agy",
            description = "CLI oficial Antigravity para iniciar e controlar sessões de agentes.",
            installCommand = "curl -fsSL https://antigravity.google/cli/install.sh | bash",
            verifyCommand = "agy --version",
            runtimeRequirement = "Instalador oficial para Linux; a configuração inicial pode exigir autenticação Google.",
            architectureNote = "A documentação apresenta instalador Linux, mas não publica garantia explícita para todas as variantes ARM64/Android. Validar no dispositivo.",
            documentationUrl = "https://antigravity.google/docs/getting-started/?app=antigravity&tab=cli",
        ),
        AgentCliDefinition(
            id = "gemini-cli",
            name = "Gemini CLI (legacy transition)",
            commandName = "gemini",
            description = "Agente de programação e assistência Gemini executado no terminal.",
            installCommand = "npm install -g @google/gemini-cli",
            verifyCommand = "gemini --version",
            runtimeRequirement = "Instalação npm requer Node.js 20+; Node.js 22 LTS é recomendado.",
            architectureNote = "A documentação atual indica migração do Gemini CLI para Antigravity. Mantido apenas para contas/instalações de transição; preferir agy em novas configurações.",
            documentationUrl = "https://geminicli.com/docs/get-started/installation/",
        ),
        AgentCliDefinition(
            id = "kiro",
            name = "Kiro CLI",
            commandName = "kiro-cli",
            description = "Agente Kiro para terminal, com steering, hooks, agentes personalizados e MCP.",
            installCommand = "curl -fsSL https://cli.kiro.dev/install | bash",
            verifyCommand = "kiro-cli --version",
            runtimeRequirement = "Linux com glibc 2.34 ou superior, ou variante musl.",
            architectureNote = "Ubuntu 24.04 fornece glibc suficientemente recente; confirmar se o instalador disponibiliza binário para a ABI do dispositivo.",
            documentationUrl = "https://kiro.dev/docs/cli/",
        ),
        AgentCliDefinition(
            id = "goose",
            name = "Goose CLI",
            commandName = "goose",
            description = "Agente open source extensível, com fornecedores LLM e extensões MCP.",
            installCommand = "curl -fsSL https://github.com/aaif-goose/goose/releases/download/stable/download_cli.sh | CONFIGURE=false bash",
            verifyCommand = "goose --version",
            runtimeRequirement = "Instalador Linux; configuração do modelo é feita depois com goose configure.",
            architectureNote = "O projeto publica release Linux ARM64. Serviços e dependências externas continuam sujeitos aos limites do Android/PRoot.",
            documentationUrl = "https://github.com/aaif-goose/goose",
        ),
        AgentCliDefinition(
            id = "kimi-code",
            name = "Kimi Code CLI",
            commandName = "kimi",
            description = "Agente Kimi com TUI, modo de prompt, sessões, agentes personalizados e protocolo ACP.",
            installCommand = "curl -fsSL https://code.kimi.ai/kimi-code/install.sh | bash",
            verifyCommand = "kimi --version",
            runtimeRequirement = "O instalador oficial inclui o runtime necessário; o método npm alternativo requer Node.js 22.19.0+.",
            architectureNote = "Documenta Linux, mas não declara suporte ARM64 para todos os builds. Confirmar a instalação e executar uma tarefa no PRoot.",
            documentationUrl = "https://www.kimi.com/code/docs/en/kimi-code-cli/guides/getting-started.html",
        ),
        AgentCliDefinition(
            id = "github-copilot",
            name = "GitHub Copilot CLI",
            commandName = "copilot",
            description = "Agente de programação terminal-native com integração GitHub e fluxos de trabalho de repositório.",
            installCommand = "curl -fsSL https://gh.io/copilot-install | bash",
            verifyCommand = "copilot --version",
            runtimeRequirement = "Instalador Linux próprio; requer bibliotecas OpenSSL libssl e libcrypto. Método npm requer Node.js 22+.",
            architectureNote = "Documenta Linux, mas a página de instalação não garante explicitamente todas as variantes ARM64/PRoot. A conta necessita de acesso GitHub Copilot ou provider compatível.",
            documentationUrl = "https://docs.github.com/en/copilot/how-tos/copilot-cli/set-up-copilot-cli/install-copilot-cli",
        ),
        AgentCliDefinition(
            id = "minimax-code",
            name = "MiniMax Code CLI",
            commandName = "mcode",
            description = "Agente MiniMax para terminal, com TUI, execução headless e protocolo ACP.",
            installCommand = "curl -fsSL https://filecdn.minimax.chat/public/install.sh | bash",
            verifyCommand = "mcode --version",
            runtimeRequirement = "Instalador oficial prepara runtime Node compatível; instalação manual requer Node.js 22.19.0+ ou Node.js 24, 25 ou 26.",
            architectureNote = "A documentação declara Linux, mas não detalha suporte ARM64/PRoot. Validar a arquitetura do binário instalado e executar uma tarefa.",
            documentationUrl = "https://code.minimax.io/docs/cli/quick-start",
        ),
        AgentCliDefinition(
            id = "aider",
            name = "Aider",
            commandName = "aider",
            description = "Agente de edição colaborativa de código com vários fornecedores de modelos.",
            installCommand = "curl -LsSf https://aider.chat/install.sh | sh",
            verifyCommand = "aider --version",
            runtimeRequirement = "Instalador Python/uv; Ubuntu 24.04 inclui Python 3.12.",
            architectureNote = "A compatibilidade depende do Python, uv e das dependências disponibilizadas para ARM64.",
            documentationUrl = "https://aider.chat/docs/install.html",
        ),
    )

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
