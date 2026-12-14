package com.qtcreatormobile.app.ai

import com.qtcreatormobile.aiclient.ApiFormat
import com.qtcreatormobile.aiclient.ProviderConfig
import java.net.URI

data class ApiRouteDecision(
    val provider: ProviderConfig,
    val model: String,
    val routeLabel: String,
    val explanation: String,
)

/**
 * The model/Combo configured in 9Router owns routing and fallback policy.
 * QTCM must not invent model IDs such as "auto-code" or guess a model by keywords.
 */
object ApiModelOrchestrator {
    fun nineRouterProvider(providers: List<ProviderConfig>): ProviderConfig? =
        providers.firstOrNull { provider ->
            provider.format == ApiFormat.OPENAI_COMPATIBLE &&
                provider.apiKey.isNotBlank() &&
                provider.model.isNotBlank() &&
                isNineRouterEndpoint(provider)
        }

    fun isAvailable(providers: List<ProviderConfig>): Boolean =
        nineRouterProvider(providers) != null

    fun choose(providers: List<ProviderConfig>, prompt: String, hasWorkspace: Boolean): ApiRouteDecision? {
        val provider = nineRouterProvider(providers) ?: return null
        val modelOrCombo = provider.model.trim()
        return ApiRouteDecision(
            provider = provider.copy(model = modelOrCombo),
            model = modelOrCombo,
            routeLabel = "9Router · $modelOrCombo",
            explanation = "O 9Router aplica os modelos, as prioridades e os fallbacks configurados no seu painel. O QTCM não substitui essa configuração por um modelo inventado.",
        )
    }

    private fun isNineRouterEndpoint(provider: ProviderConfig): Boolean {
        val base = provider.baseUrl.trim().trimEnd('/')
        val namedAsRouter = provider.name.equals("9Router", ignoreCase = true)
        val officialCloud = base.equals("https://9router.com/v1", ignoreCase = true)
        val localRouter = runCatching {
            val uri = URI(base)
            val host = uri.host?.lowercase()
            val localHost = host == "localhost" || host == "127.0.0.1" || host == "::1"
            localHost && uri.port == 20128 && uri.path.trimEnd('/') == "/v1"
        }.getOrDefault(false)
        return officialCloud || localRouter || namedAsRouter
    }
}
