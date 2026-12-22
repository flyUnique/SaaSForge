package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.expression.application.ExpressionImplementationDigests;

/** Conservatively binds the complete local module, including standalone adapters, to each builtin. */
public final class FileParseBuiltinToolDigests {
    private FileParseBuiltinToolDigests() { }
    public static String bind(String originalClosureDigest) {
        return Sha256Digests.framed("file-parse-tool-unified-debug/v1", originalClosureDigest, RuntimeClosure.DIGEST);
    }
    private static final class RuntimeClosure {
        private static final String DIGEST = ExpressionImplementationDigests.artifact(FileParseBuiltinToolDigests.class);
    }
}
