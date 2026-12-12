package com.qtcreatormobile.app.home

import android.content.Context
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.qtcreatormobile.app.ide.EditorFont
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.tm4e.core.registry.IThemeSource
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.time.Duration

/**
 * TextMate is prepared once while the IDE home screen is being shown.
 *
 * Loading every grammar (including the large C/C++ grammar) on the first file-open
 * was causing a visible interval in which the document appeared without colors.
 * The registry is now initialized on a dedicated worker and the editor waits for
 * that one-time preparation before attaching a language to the document.
 */
object SoraTextMate {
    @Volatile private var initialized = false
    private val lock = Any()
    private var initialization: CompletableFuture<Unit>? = null
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "qtcm-textmate-bootstrap").apply { isDaemon = true }
    }

    fun warmUp(context: Context): CompletableFuture<Unit> = synchronized(lock) {
        initialization?.let { existing ->
            if (!existing.isCompletedExceptionally && !existing.isCancelled) return@synchronized existing
        }
        val future = CompletableFuture<Unit>()
        initialization = future
        worker.execute {
            try {
                initializeRegistries(context.applicationContext)
                future.complete(Unit)
            } catch (error: Throwable) {
                future.completeExceptionally(error)
                synchronized(lock) {
                    if (initialization === future) initialization = null
                }
            }
        }
        future
    }


    /**
     * Force tm4e to compile its first-line regular expressions for the bundled languages
     * during application startup. Without this, the first document of each grammar pays
     * the lazy grammar/Oniguruma initialization cost while it is already visible.
     *
     * This is deliberately a small set of representative lines: normal incremental
     * analysis remains owned by Sora, and this warm-up does not replace its lexer.
     */
    private fun warmUpTokenizers(registry: GrammarRegistry) {
        val samples = listOf(
            "source.cpp" to listOf("#include <vector>", "int main() { return 0; }"),
            "source.java" to listOf("class Warmup {", "  String value = \"ready\"; }"),
            "source.kotlin" to listOf("fun main() {", "  val value = \"ready\" }"),
            "source.python" to listOf("def main():", "    value = 'ready'"),
            "source.js" to listOf("function main() {", "  const value = 'ready'; }"),
            "source.ts" to listOf("const value: string = 'ready';", "export default value;"),
            "text.html.basic" to listOf("<main>", "  <p class=\"ready\">ready</p>"),
            "source.css" to listOf(".main {", "  color: red; }"),
            "text.xml" to listOf("<root>", "  <item value=\"ready\"/>"),
            "source.json" to listOf("{", "  \"ready\": true"),
            "source.yaml" to listOf("app:", "  enabled: true"),
            "text.html.markdown" to listOf("# Ready", "- code"),
            "source.shell" to listOf("if [ -n \"\$HOME\" ]; then", "  echo ready"),
            "source.toml" to listOf("[app]", "enabled = true"),
            "source.cmake" to listOf("project(Warmup)", "add_library(app SHARED main.cpp)"),
            "source.groovy" to listOf("plugins {", "  id 'com.android.application'"),
            "source.ini" to listOf("[app]", "enabled=true"),
        )
        for ((scope, lines) in samples) {
            runCatching {
                val grammar = registry.findGrammar(scope) ?: return@runCatching
                val first = grammar.tokenizeLine2(lines[0], null, Duration.ofSeconds(2))
                grammar.tokenizeLine2(lines[1], first.ruleStack, Duration.ofSeconds(2))
            }
        }
    }

    /** Suspend without blocking the UI while the one-time grammar preparation completes. */
    suspend fun awaitReady(context: Context) {
        withContext(Dispatchers.IO) {
            warmUp(context).get()
        }
    }

    /** Compatibility entry point for the older standalone editor screen. */
    fun initialize(context: Context) {
        warmUp(context).get()
    }

    private fun initializeRegistries(context: Context) {
        if (initialized) return
        val appContext = context.applicationContext
        FileProviderRegistry.getInstance().addFileProvider(AssetsFileResolver(appContext.assets))
        val themePath = "textmate/themes/dark_vs.json"
        val themeInput = FileProviderRegistry.getInstance().tryGetInputStream(themePath)
            ?: error("Editor theme asset is missing: $themePath")
        ThemeRegistry.getInstance().loadTheme(
            ThemeModel(IThemeSource.fromInputStream(themeInput, themePath, null), "dark_vs").apply {
                setDark(true)
            }
        )
        ThemeRegistry.getInstance().setTheme("dark_vs")
        val grammarRegistry = GrammarRegistry.getInstance()
        grammarRegistry.loadGrammars("textmate/languages.json")
        warmUpTokenizers(grammarRegistry)
        initialized = true
    }
}

/** Bundled, offline code typeface with a reliable platform fallback. */
object EditorTypeface {
    @Volatile private var jetBrainsMono: Typeface? = null

    fun resolve(context: Context, font: EditorFont): Typeface {
        if (font == EditorFont.SYSTEM) return Typeface.MONOSPACE
        jetBrainsMono?.let { return it }
        return synchronized(this) {
            jetBrainsMono ?: runCatching {
                Typeface.createFromAsset(
                    context.applicationContext.assets,
                    "fonts/JetBrainsMono-Regular.ttf",
                )
            }.getOrElse { Typeface.MONOSPACE }.also { jetBrainsMono = it }
        }
    }
}

@Composable
fun SoraCodeEditor(
    fileName: String,
    initialText: String,
    modifier: Modifier = Modifier,
    onTextChanged: (String) -> Unit,
    onEditorReady: (CodeEditor) -> Unit,
) {
    AndroidView(
        modifier = modifier,
        factory = { viewContext -> createEditor(viewContext, fileName, initialText, onTextChanged).also(onEditorReady) },
        update = { editor ->
            if (editor.text.toString() != initialText) editor.setText(initialText)
            onEditorReady(editor)
        },
        onRelease = { it.release() },
    )
}

private fun createEditor(context: Context, fileName: String, text: String, onTextChanged: (String) -> Unit): CodeEditor {
    SoraTextMate.initialize(context)
    val editor = CodeEditor(context)
    val typeface = EditorTypeface.resolve(context, EditorFont.JETBRAINS_MONO)
    editor.typefaceText = typeface
    editor.setTypefaceLineNumber(typeface)
    editor.colorScheme = TextMateColorScheme.create(ThemeRegistry.getInstance())
    val scopeName = when (fileName.substringAfterLast('.', "").lowercase()) {
        "c", "h", "cc", "cpp", "cxx", "hpp", "hh", "hxx" -> "source.cpp"
        "java" -> "source.java"
        "kt", "kts" -> "source.kotlin"
        "py", "pyw" -> "source.python"
        "js", "jsx", "mjs", "cjs" -> "source.js"
        "ts", "tsx" -> "source.ts"
        "html", "htm" -> "text.html.basic"
        "css", "scss", "sass", "less" -> "source.css"
        "xml" -> "text.xml"
        "json" -> "source.json"
        "yaml", "yml" -> "source.yaml"
        "md", "markdown", "mdx" -> "text.html.markdown"
        "sh", "bash", "zsh" -> "source.shell"
        "toml" -> "source.toml"
        "cmake" -> "source.cmake"
        "gradle" -> "source.groovy"
        "ini", "properties", "conf" -> "source.ini"
        else -> null
    }
    if (scopeName != null) editor.setEditorLanguage(TextMateLanguage.create(scopeName, true))
    editor.setText(text)
    editor.subscribeAlways(ContentChangeEvent::class.java) { _ ->
        onTextChanged(editor.text.toString())
    }
    return editor
}
