package com.amatchstudio.code.ide;

/** Compact native token ranges: start, end, TokenKind ordinal, scope-table index. */
public final class NativeTokenBatch {
    public final int[] tokens;
    public final String[] scopes;

    public NativeTokenBatch(int[] tokens, String[] scopes) {
        this.tokens = tokens;
        this.scopes = scopes;
    }
}
