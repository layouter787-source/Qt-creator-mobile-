package com.amatchstudio.code.buildengine

data class MavenCoordinate(val group: String, val artifact: String, val version: String) {
    /** Caminho relativo padrao Maven: group com pontos -> barras, depois artifact/versao. */
    fun path(extension: String, classifier: String? = null): String {
        val groupPath = group.replace('.', '/')
        val suffix = if (classifier.isNullOrBlank()) "" else "-$classifier"
        return "$groupPath/$artifact/$version/$artifact-$version$suffix.$extension"
    }
}
