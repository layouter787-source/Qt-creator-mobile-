package com.amatchstudio.code.buildengine

import java.io.File

/** Limpa a pasta de classes antes de recompilar, sem nunca poder apagar o projeto. */
internal object ClassOutputCleaner {

    /** True se apagar [output] levaria junto a pasta de trabalho ou alguma fonte. */
    fun isUnsafe(output: File, workingDir: File, sources: List<File>): Boolean {
        val target = output.canonicalFile.toPath()
        return (sources + workingDir).any { it.canonicalFile.toPath().startsWith(target) }
    }

    /**
     * [dedicated] = a pasta foi declarada só para classes. Caso contrário (deduzida do caminho de um
     * ficheiro) pode conter outras coisas: remove apenas os `.class` que estejam diretamente nela.
     */
    fun prepare(output: File, workingDir: File, sources: List<File>, dedicated: Boolean) {
        if (dedicated) {
            if (isUnsafe(output, workingDir, sources)) {
                throw BuildEngineException(
                    "A pasta de classes '${output.path}' contém o projeto ou as fontes; não será apagada.",
                )
            }
            output.deleteRecursively()
        } else {
            output.listFiles { file -> file.isFile && file.extension == "class" }?.forEach(File::delete)
        }
        output.mkdirs()
    }
}
