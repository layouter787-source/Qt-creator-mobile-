package com.amatchstudio.code.ide

import android.content.Context
import android.util.Log

/** Registers only grammars/themes shipped with the application; no external editor library is used. */
internal object NativeSyntaxAssets {
    @Volatile private var loaded = false

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        val appContext = context.applicationContext
        appContext.assets.list("grammars").orEmpty().sorted().forEach { name ->
            runCatching {
                val json = appContext.assets.open("grammars/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
                if (!NativeDocumentBridge.registerGrammar(json)) {
                    Log.w("AmatchSyntax", "Ignoring invalid bundled grammar: $name")
                }
            }.onFailure { error -> Log.w("AmatchSyntax", "Cannot load grammar $name", error) }
        }
        appContext.assets.list("themes").orEmpty().sorted().forEach { name ->
            runCatching {
                val json = appContext.assets.open("themes/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
                if (!registerScopeTheme(json)) Log.w("AmatchSyntax", "Ignoring invalid bundled syntax theme: $name")
            }.onFailure { error -> Log.w("AmatchSyntax", "Cannot load syntax theme $name", error) }
        }
        loaded = true
    }
}
