package com.amatchstudio.code.ai

import com.amatchstudio.code.aiclient.ProviderConfig
import java.net.URI

enum class OrchestrationTaskProfile {
    CODE_CHANGE,
    ARCHITECTURE,
    RESEARCH,
    GENERAL,
}

data class ApiRouteDecision(
    val provider: ProviderConfig,
    val model: String,
    val profile: OrchestrationTaskProfile,
    val routeLabel: String,
    val explanation: String,
    val rankedCandidates: List<ProviderConfig>,
)

/**
 * Orquestrador local do amatch.
 *
 * Não usa OpenRouter Auto, 9Router, Novita, uma API de router ou uma chave adicional.
 * Compara apenas os provedores e modelos já configurados pelo utilizador na aplicação.
 * A pontuação é uma heurística transparente sobre o ID/nome do modelo, não um benchmark.
 */
object LocalAgentOrchestrator {

    fun profile(prompt: String, hasWorkspace: Boolean): OrchestrationTaskProfile {
        val value = prompt.lowercase()
        val architectureSignals = listOf(
            "arquitetura", "architecture", "design system", "refatorar arquitetura",
            "refactor architecture", "analisar estrutura", "auditoria", "audit",
            "plano técnico", "technical plan",
        )
        val researchSignals = listOf(
            "pesquisar", "pesquisa", "research", "investigar", "investigate",
            "comparar tecnologias", "compare technologies", "documentação", "documentation",
            "referências", "sources", "estado da arte",
        )
        val codeSignals = listOf(
            "criar", "create", "implementar", "implement", "corrigir", "fix",
            "programar", "code", "código", "codigo", "aplicativo", "app",
            "android", "kotlin", "java", "c++", "build", "compilar", "compile",
            "teste", "test", "bug", "ficheiro", "file", "função", "function",
            "interface", "ui", "tela", "screen", "componente", "component",
        )

        return when {
            architectureSignals.any(value::contains) -> OrchestrationTaskProfile.ARCHITECTURE
            researchSignals.any(value::contains) -> OrchestrationTaskProfile.RESEARCH
            codeSignals.any(value::contains) -> OrchestrationTaskProfile.CODE_CHANGE
            else -> OrchestrationTaskProfile.GENERAL
        }
    }

    fun isApiAvailable(providers: List<ProviderConfig>): Boolean =
        providers.any(::isUsable)

    fun chooseApi(
        providers: List<ProviderConfig>,
        prompt: String,
        hasWorkspace: Boolean,
        activeProviderId: String? = null,
    ): ApiRouteDecision? {
        val taskProfile = profile(prompt, hasWorkspace)
        val ranked = rankApiCandidates(providers, taskProfile, activeProviderId)
        val winner = ranked.firstOrNull() ?: return null

        val score = modelScore(winner.model, taskProfile)
        val confidence = when {
            score >= 70 -> "correspondência forte pelos sinais do nome do modelo"
            score >= 35 -> "correspondência moderada pelos sinais do nome do modelo"
            else -> "sem dados de capacidade suficientes; foi usada a configuração disponível/prioritária"
        }
        return ApiRouteDecision(
            provider = winner,
            model = winner.model,
            profile = taskProfile,
            routeLabel = winner.name + " · " + winner.model,
            explanation = "Rota local para $taskProfile: $confidence. Nenhum serviço de routing externo foi chamado.",
            rankedCandidates = ranked,
        )
    }

    fun rankApiCandidates(
        providers: List<ProviderConfig>,
        profile: OrchestrationTaskProfile,
        activeProviderId: String? = null,
    ): List<ProviderConfig> =
        providers.filter(::isUsable).sortedWith(
            compareByDescending<ProviderConfig> { modelScore(it.model, profile) }
                .thenBy { if (it.id == activeProviderId) 0 else 1 }
                .thenBy { it.name.lowercase() },
        )

    /**
     * A seleção de CLIs usa uma política diferente da seleção de modelos API.
     * Só considera CLIs cujo executável e autenticação já tenham sido verificados.
     */
    fun rankExternalAgents(
        availableAgentIds: Set<String>,
        prompt: String,
        hasWorkspace: Boolean = true,
    ): List<String> {
        if (availableAgentIds.isEmpty()) return emptyList()
        val taskProfile = profile(prompt, hasWorkspace)
        val preference = when (taskProfile) {
            OrchestrationTaskProfile.CODE_CHANGE ->
                listOf("codex", "claude-code", "antigravity")
            OrchestrationTaskProfile.ARCHITECTURE ->
                listOf("claude-code", "codex", "antigravity")
            OrchestrationTaskProfile.RESEARCH ->
                listOf("antigravity", "claude-code", "codex")
            OrchestrationTaskProfile.GENERAL ->
                listOf("claude-code", "codex", "antigravity")
        }
        return preference.filter { it in availableAgentIds }
    }

    fun chooseExternalAgent(
        availableAgentIds: Set<String>,
        prompt: String,
        hasWorkspace: Boolean = true,
    ): String? = rankExternalAgents(availableAgentIds, prompt, hasWorkspace).firstOrNull()
    private fun isUsable(provider: ProviderConfig): Boolean {
        if (provider.apiKey.isBlank() || provider.model.isBlank()) return false
        return runCatching {
            val uri = URI(provider.baseUrl.trim())
            (uri.scheme == "https" || uri.scheme == "http") && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    /**
     * Heurística intencionalmente conservadora. Não inventa IDs de modelos nem assume
     * benchmarks, preços ou capacidades não devolvidas pelo utilizador/provedor.
     */
    private fun modelScore(modelId: String, profile: OrchestrationTaskProfile): Int {
        val id = modelId.lowercase()
        var score = 0

        when (profile) {
            OrchestrationTaskProfile.CODE_CHANGE -> {
                if ("codex" in id) score += 90
                if ("coder" in id || "code" in id) score += 70
                if ("sonnet" in id || "opus" in id) score += 55
                if ("gpt-5" in id || "o3" in id || "o4" in id) score += 55
                if ("gemini" in id && "pro" in id) score += 45
                if ("deepseek" in id && ("coder" in id || "r1" in id)) score += 45
                if ("qwen" in id && ("coder" in id || "code" in id)) score += 45
                if ("mini" in id || "flash" in id || "haiku" in id) score -= 15
            }
            OrchestrationTaskProfile.ARCHITECTURE -> {
                if ("opus" in id || "o3" in id || "r1" in id) score += 85
                if ("gpt-5" in id || "sonnet" in id) score += 70
                if ("pro" in id) score += 50
                if ("reason" in id || "thinking" in id) score += 30
                if ("mini" in id || "flash" in id || "haiku" in id) score -= 20
            }
            OrchestrationTaskProfile.RESEARCH -> {
                if ("pro" in id || "opus" in id || "sonnet" in id) score += 60
                if ("gpt-5" in id || "gemini" in id || "o3" in id || "r1" in id) score += 50
                if ("mini" in id || "flash" in id || "haiku" in id) score -= 10
            }
            OrchestrationTaskProfile.GENERAL -> {
                if ("gpt-5" in id || "opus" in id) score += 65
                if ("sonnet" in id || "o3" in id || "gemini" in id && "pro" in id) score += 55
                if ("mini" in id || "flash" in id || "haiku" in id) score += 5
            }
        }
        if ("latest" in id || "flagship" in id) score += 5
        return score
    }
}
