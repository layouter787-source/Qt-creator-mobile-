package com.amatchstudio.code.ide

/** Uses the offline Kotlin lexer when native syntax data is missing or empty. */
internal fun syntaxTokensWithFallback(
    native: NativeTokenBatch?,
    fileName: String,
    source: String,
): NativeTokenBatch {
    if (native != null && native.tokens.isNotEmpty()) return native
    val fallback = CodeSyntaxEngine.tokenize(fileName, source)
    if (fallback.isEmpty()) return native ?: NativeTokenBatch(IntArray(0), emptyArray())
    val packed = IntArray(fallback.size * 4)
    fallback.forEachIndexed { index, token ->
        val offset = index * 4
        packed[offset] = token.start
        packed[offset + 1] = token.end
        packed[offset + 2] = when (token.kind) {
            CodeTokenKind.KEYWORD -> 0
            CodeTokenKind.TYPE -> 1
            CodeTokenKind.FUNCTION -> 2
            CodeTokenKind.PROPERTY -> 3
            CodeTokenKind.LITERAL -> 4
            CodeTokenKind.NUMBER -> 5
            CodeTokenKind.STRING -> 6
            CodeTokenKind.COMMENT -> 8
            CodeTokenKind.ANNOTATION -> 10
            CodeTokenKind.OPERATOR -> 11
            CodeTokenKind.MACRO -> 13
            CodeTokenKind.TAG -> 14
            CodeTokenKind.ATTRIBUTE -> 15
        }
        packed[offset + 3] = 0
    }
    return NativeTokenBatch(packed, emptyArray())
}
