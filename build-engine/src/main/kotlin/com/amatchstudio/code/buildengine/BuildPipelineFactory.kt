package com.amatchstudio.code.buildengine

import java.io.File

/** Executor de uma linguagem cujo toolchain nao esta instalado: falha com mensagem clara. */
class MissingToolchainExecutor(private val message: String) : TaskExecutor {
    override fun execute(task: CompileTask) = TaskResult(task.id, false, message)
}

object BuildPipelineFactory {
    fun createTaskExecutor(paths: ToolchainPaths, processRunner: ProcessRunner, workingDir: File): TaskExecutor {
        val cpp = CppTaskExecutor(ndkConfig(paths), processRunner, workingDir)
        val java: TaskExecutor =
            if (paths.java.isFile) {
                JavaTaskExecutor(JavaToolchainConfig(javaPath = paths.java.absolutePath), processRunner, workingDir)
            } else {
                MissingToolchainExecutor("O JDK Android ainda nao esta instalado neste aparelho.")
            }
        val kotlin: TaskExecutor =
            if (paths.java.isFile && paths.kotlinCompilerJar.isFile && paths.kotlinPreloaderJar.isFile) {
                KotlinTaskExecutor(
                    KotlinToolchainConfig(
                        javaPath = paths.java.absolutePath,
                        kotlinHome = paths.kotlinDir.absolutePath,
                        classpathJars = paths.kotlinClasspathJars(),
                        composeCompilerPluginJar = paths.composeCompilerPluginJar(),
                    ),
                    processRunner,
                    workingDir,
                )
            } else {
                MissingToolchainExecutor(
                    "O suporte a Kotlin ou o runtime Java ainda nao esta instalado neste aparelho."
                )
            }
        return CompositeTaskExecutor(cpp, java, kotlin)
    }

    fun create(paths: ToolchainPaths, processRunner: ProcessRunner, workingDir: File): BuildPipeline {
        DebugKeystoreProvisioner(keystorePath = paths.debugKeystore.absolutePath).ensureAvailable()
        return BuildPipeline(
            taskExecutor = createTaskExecutor(paths, processRunner, workingDir),
            linkExecutor = CppLinkExecutor(ndkConfig(paths), processRunner, workingDir),
            dexer = D8Executor(
                D8Config(
                    javaPath = paths.java.absolutePath,
                    d8JarPath = paths.d8Jar.absolutePath,
                    androidJarPath = paths.androidJar.absolutePath,
                ),
                processRunner,
                workingDir,
            ),
            aapt2Linker = Aapt2LinkExecutor(
                Aapt2Config(paths.aapt2.absolutePath, paths.androidJar.absolutePath), processRunner, workingDir,
            ),
            apkSigner = ApkSignerExecutor(
                ApkSignerConfig(
                    javaPath = paths.java.absolutePath,
                    apksignerJarPath = paths.apksignerJar.absolutePath,
                    keystorePath = paths.debugKeystore.absolutePath,
                    keystorePassword = DebugKeystoreDefaults.STORE_PASSWORD,
                    keyAlias = DebugKeystoreDefaults.KEY_ALIAS,
                    keyPassword = DebugKeystoreDefaults.KEY_PASSWORD,
                ),
                processRunner,
                workingDir,
            ),
        )
    }

    private fun ndkConfig(paths: ToolchainPaths) =
        NdkConfig(clangPath = paths.clang.absolutePath, sysrootPath = paths.sysroot.absolutePath)
}
