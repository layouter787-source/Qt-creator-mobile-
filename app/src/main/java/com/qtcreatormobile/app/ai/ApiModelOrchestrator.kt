package com.qtcreatormobile.app.ai

import com.qtcreatormobile.aiclient.ApiFormat
import com.qtcreatormobile.aiclient.ProviderConfig

data class ApiRouteDecision(
    val provider: ProviderConfig,
    val model: String,
    val routeLabel: String,
    val explanation: String,
)

/**
 * Usa OpenRouter Auto/Auto Code apenas quando existe uma configuração OpenRouter explícita
 * e uma chave guardada. Outros endpoints OpenAI-compatible não são routers automaticamente.
 */
object ApiModelOrchestrator {
    fun openRouterProvider(providers: List<ProviderConfig>): ProviderConfig? =
        providers.firstOrNull { provider ->
            provider.format == ApiFormat.OPENAI_COMPATIBLE &&
                provider.apiKey.isNotBlank() &&
                provider.baseUrl.trim().trimEnd('/').lowercase()
                    .startsWith("https://openrouter.ai/api/v1")
        }

    fun isAvailable(providers: List<ProviderConfig>): Boolean =
        openRouterProvider(providers) != null

    fun choose(providers: List<ProviderConfig>, prompt: String, hasWorkspace: Boolean): ApiRouteDecision? {
        val provider = openRouterProvider(providers) ?: return null
        val coding = hasWorkspace || isCodingTask(prompt)
        val model = if (coding) "openrouter/auto-code" else "openrouter/auto"
        return ApiRouteDecision(
            provider = provider.copy(model = model),
            model = model,
            routeLabel = if (coding) "OpenRouter Auto Code" else "OpenRouter Auto",
            explanation = if (coding) {
                "O OpenRouter escolhe um modelo orientado a programação segundo o conjunto de modelos e as políticas da tua conta."
            } else {
                "O OpenRouter escolhe um modelo geral segundo o conjunto de modelos e as políticas da tua conta."
            },
        )
    }

    private fun isCodingTask(prompt: String): Boolean {
        val text = prompt.lowercase()
        val codingSignals = listOf(
            "project", "projeto", "app", "aplicativo", "application",
            "code", "código", "codigo", "program", "implementar", "implement",
            "debug", "bug", "erro", "compile", "compilar", "build", "gradle",
            "kotlin", "java", "c++", "android", "refactor", "refatorar",
            "function", "função", "classe", "class", "api", "database", "interface",
            "ui", "screen", "tela", "component", "ficheiro", "file",
        )
        return codingSignals.any { text.contains(it) }
    }
}
