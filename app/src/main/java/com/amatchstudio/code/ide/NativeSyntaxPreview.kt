package com.amatchstudio.code.ide

import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle

/** Renderiza blocos de código do chat usando o mesmo lexer offline do editor. */
@Suppress("UNUSED_PARAMETER")
internal fun nativeSyntaxHighlightedCode(context: android.content.Context, language: String, source: String): AnnotatedString {
    // Large streamed blocks remain readable without making Compose tokenize huge documents.
    if (source.length > 150_000) return AnnotatedString(source)
    val builder = AnnotatedString.Builder(source)
    CodeSyntaxEngine.tokenize(previewFileName(language), source).forEach { token ->
        if (token.start in 0 until source.length && token.end > token.start && token.end <= source.length) {
            builder.addStyle(
                SpanStyle(color = ComposeColor(syntaxColor(token.kind))),
                token.start,
                token.end,
            )
        }
    }
    return builder.toAnnotatedString()
}

private fun previewFileName(language: String): String {
    val normalized = language.lowercase().substringBefore(' ').trim()
    return when (normalized) {
        "kotlin", "kts" -> "Preview.kt"
        "gradle kotlin", "gradle.kts" -> "build.gradle.kts"
        "gradle", "groovy" -> "build.gradle"
        "c++", "cpp", "cxx" -> "preview.cpp"
        "c" -> "preview.c"
        "cmake", "cmakelists.txt" -> "CMakeLists.txt"
        "objective-c", "objc" -> "preview.m"
        "objective-c++" -> "preview.mm"
        "c#", "csharp" -> "preview.cs"
        "javascript", "js" -> "preview.js"
        "typescript", "ts" -> "preview.ts"
        "shell", "bash", "zsh" -> "preview.sh"
        "python", "py" -> "preview.py"
        "ruby" -> "preview.rb"
        "rust" -> "preview.rs"
        "go" -> "preview.go"
        "swift" -> "preview.swift"
        "json", "jsonc" -> "preview.json"
        "xml", "html", "svg" -> "preview.xml"
        "yaml", "yml" -> "preview.yaml"
        "toml" -> "preview.toml"
        "sql" -> "preview.sql"
        "css", "scss", "less" -> "preview.css"
        "docker", "dockerfile" -> "Dockerfile"
        "make", "makefile" -> "Makefile"
        "markdown", "md" -> "preview.md"
        "php" -> "preview.php"
        "dart" -> "preview.dart"
        "lua" -> "preview.lua"
        "powershell" -> "preview.ps1"
        "graphql" -> "preview.graphql"
        "protobuf", "proto" -> "preview.proto"
        "scala" -> "preview.scala"
        "haskell" -> "preview.hs"
        "elixir" -> "preview.ex"
        "zig" -> "preview.zig"
        "julia" -> "preview.jl"
        "r" -> "preview.r"
        else -> "preview.${normalized.ifBlank { "txt" }}"
    }
}
