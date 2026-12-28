package com.amatchstudio.code.buildengine

import java.io.File

/**
 * Fake de [ProcessRunner] COMPARTILHADO por todos os testes do pacote.
 *
 * Antes cada arquivo de teste declarava sua propria `private class FakeProcessRunner`,
 * mas classes top-level `private` de arquivos diferentes do MESMO pacote ainda
 * colidem no Kotlin ("Redeclaration"): o nome qualificado e o mesmo. Por isso a
 * definicao vive aqui, uma unica vez.
 */
class FakeProcessRunner(private val result: ProcessResult) : ProcessRunner {
    var lastCommand: List<String>? = null

    override fun run(command: List<String>, workingDir: File): ProcessResult {
        lastCommand = command
        // Um compilador que termina bem deixa o ficheiro de -o; os executores exigem-no.
        val output = command.indexOf("-o").takeIf { it >= 0 }?.let { command.getOrNull(it + 1) }
        if (result.succeeded && output != null) {
            val file = File(output).let { if (it.isAbsolute) it else File(workingDir, output) }
            if (file.parentFile?.canWrite() == true || file.parentFile?.mkdirs() == true) file.writeText("output")
        }
        return result
    }
}
