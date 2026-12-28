package com.amatchstudio.code.aiclient

import java.net.URI

/**
 * Onde a chave e a conversa podem seguir. Pela internet só com https; http fica para modelos que correm
 * neste aparelho ou na rede de casa (Ollama, LM Studio, llama.cpp). Decide pelo endereço escrito, sem DNS.
 */
object EndpointPolicy {
    fun problemWith(baseUrl: String): String? {
        val uri = runCatching { URI(baseUrl.trim()) }.getOrNull()
        val host = uri?.host?.trim('[', ']')?.lowercase()
        return when {
            host.isNullOrEmpty() || (uri.scheme != "https" && uri.scheme != "http") -> "A URL base precisa começar com https://"
            uri.scheme == "http" && !isLocal(host) ->
                "Para um servidor na internet usa https://. Com http:// a chave iria sem proteção; só é aceite neste aparelho ou na rede local."
            else -> null
        }
    }

    /** Modelos locais costumam não pedir chave. */
    fun isLocalEndpoint(baseUrl: String): Boolean =
        runCatching { URI(baseUrl.trim()).host?.trim('[', ']')?.lowercase()?.let(::isLocal) }.getOrNull() ?: false

    private fun isLocal(host: String): Boolean {
        if (host == "localhost" || host == "::1" || host.endsWith(".local")) return true
        val parts = host.split('.').map { it.toIntOrNull() ?: return false }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return false
        return when (parts[0]) {
            127, 10 -> true
            172 -> parts[1] in 16..31
            192 -> parts[1] == 168
            else -> false
        }
    }
}
