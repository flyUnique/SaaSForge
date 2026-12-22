package io.saasforge.fileparsing.core.preprocess;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;

/** Captured from the actual persisted stage receipt, never from safeInputs or client parameters. */
public record FileParsePreprocessContext(FileParseExecutionScope scope, Long receiptId, long generation) {
    public FileParsePreprocessContext {
        java.util.Objects.requireNonNull(scope);
        if (receiptId == null || receiptId < 1 || generation < 0) throw new IllegalArgumentException("invalid stage fence");
    }
}
