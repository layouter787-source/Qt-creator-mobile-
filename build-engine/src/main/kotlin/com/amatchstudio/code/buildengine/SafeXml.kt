package com.amatchstudio.code.buildengine

import org.w3c.dom.Document
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Lê XML que veio de fora (POMs, manifestos) sem DTD nem entidades externas.
 *
 * O leitor do Android não conhece as opções de segurança do JDK e lança exceção ao pedi-las. Por isso
 * recusamos nós qualquer DOCTYPE, que é a única porta para entidades; as opções ficam como reforço onde existem.
 */
object SafeXml {
    fun parse(bytes: ByteArray, namespaceAware: Boolean): Document {
        // Latin-1 preserva os bytes; um XML em UTF-16 teria zeros e escaparia à procura.
        val text = String(bytes, Charsets.ISO_8859_1)
        if ('\u0000' in text) throw BuildEngineException("Codificação de XML não suportada: use UTF-8.")
        if (text.contains("<!DOCTYPE", ignoreCase = true)) throw BuildEngineException("DOCTYPE não é permitido.")
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = namespaceAware
            mapOf(
                "http://apache.org/xml/features/disallow-doctype-decl" to true,
                "http://xml.org/sax/features/external-general-entities" to false,
                "http://xml.org/sax/features/external-parameter-entities" to false,
            ).forEach { (feature, value) -> runCatching { setFeature(feature, value) } }
        }
        return factory.newDocumentBuilder().parse(bytes.inputStream())
    }
}
