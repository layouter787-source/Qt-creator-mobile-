package com.amatchstudio.code.aiclient

/** Protocolo que o provedor fala. */
enum class ApiFormat(val label: String) {
    /** POST {base}/chat/completions com Authorization: Bearer (OpenAI, OpenRouter, NVIDIA, gateways...). */
    OPENAI_COMPATIBLE("OpenAI (chat completions)"),

    /** POST {base}/messages com x-api-key (Anthropic). */
    ANTHROPIC("Anthropic (messages)"),
}

/** Uma ferramenta que o modelo pode pedir. [parameters] é um JSON Schema. */
data class ToolSpec(val name: String, val description: String, val parameters: String)

/** Um pedido do modelo para usar uma ferramenta. [arguments] é o JSON que ele escreveu. */
data class ToolCall(val id: String, val name: String, val arguments: String)

/** O que o modelo respondeu: texto, ferramentas pedidas, e se a resposta foi cortada pelo limite. */
data class AgentReply(val text: String, val calls: List<ToolCall> = emptyList(), val truncated: Boolean = false)

data class ChatMessage(
    val role: String,
    val content: String,
    /** Ferramentas pedidas nesta mensagem do assistente. */
    val toolCalls: List<ToolCall> = emptyList(),
    /** Numa mensagem [TOOL], o pedido a que este resultado responde. */
    val toolCallId: String? = null,
) {
    companion object {
        const val SYSTEM = "system"
        const val USER = "user"
        const val ASSISTANT = "assistant"
        const val TOOL = "tool"
    }
}

/** Um provedor configurado pelo usuario. [apiKey] fica em memoria; quem persiste deve cifrar. */
data class ProviderConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val format: ApiFormat,
    val model: String,
    val apiKey: String,
)

/** Modelo pronto para o usuario so colar a chave. */
data class ProviderPreset(
    val id: String,
    val name: String,
    val baseUrl: String,
    val format: ApiFormat,
    val defaultModel: String,
    val keyHint: String,
)

object ProviderPresets {
    val OPENAI = ProviderPreset("openai", "OpenAI", "https://api.openai.com/v1", ApiFormat.OPENAI_COMPATIBLE, "gpt-4o-mini", "sk-...")
    val ANTHROPIC = ProviderPreset("anthropic", "Anthropic", "https://api.anthropic.com/v1", ApiFormat.ANTHROPIC, "claude-sonnet-5-6", "sk-ant-...")
    val OPENROUTER = ProviderPreset("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", ApiFormat.OPENAI_COMPATIBLE, "openai/gpt-4o-mini", "sk-or-...")
    val NVIDIA = ProviderPreset("nvidia", "NVIDIA", "https://integrate.api.nvidia.com/v1", ApiFormat.OPENAI_COMPATIBLE, "nvidia/nemotron-3.5-super-vl-120b-a12b", "nvapi-...")
    val XAI = ProviderPreset("xai", "xAI", "https://api.x.ai/v1", ApiFormat.OPENAI_COMPATIBLE, "grok-4.7", "xai-...")
    val DEEPSEEK = ProviderPreset("deepseek", "DeepSeek", "https://api.deepseek.com", ApiFormat.OPENAI_COMPATIBLE, "deepseek-flash", "sk-...")
    /** Modelo a correr neste aparelho (por exemplo com o Ollama instalado no terminal) ou, trocando o endereço, num computador da rede. */
    val LOCAL = ProviderPreset("local", "Modelo local (Ollama)", "http://127.0.0.1:11434/v1", ApiFormat.OPENAI_COMPATIBLE, "", "não precisa de chave")
    val CUSTOM = ProviderPreset("custom", "Gateway personalizado", "", ApiFormat.OPENAI_COMPATIBLE, "", "chave da API")

    val all: List<ProviderPreset> = listOf(OPENAI, ANTHROPIC, OPENROUTER, NVIDIA, XAI, DEEPSEEK, LOCAL, CUSTOM)
}

/** Erro de rede, de protocolo ou devolvido pelo provedor, com mensagem pronta para mostrar. */
class AiException(message: String, val status: Int? = null) : Exception(message)
