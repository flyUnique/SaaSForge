package io.saasforge.expression.error;

import java.util.Objects;
import java.util.List;

public final class ExpressionException extends RuntimeException {
    private final ExpressionErrorCode code;
    private final List<ExpressionDiagnostic> diagnostics;
    private final boolean retryable;

    public ExpressionException(ExpressionErrorCode code, String safeMessage) {
        this(code, safeMessage, List.of(), false, null);
    }

    public ExpressionException(
            ExpressionErrorCode code,
            String safeMessage,
            List<ExpressionDiagnostic> diagnostics,
            boolean retryable,
            Throwable cause) {
        super(requireSafeMessage(safeMessage), cause);
        this.code = Objects.requireNonNull(code, "code");
        this.diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        this.retryable = retryable;
    }

    public static ExpressionException safe(
            ExpressionErrorCode code,
            String safeMessage,
            List<ExpressionDiagnostic> diagnostics) {
        return new ExpressionException(code, safeMessage, diagnostics, false, null);
    }

    public ExpressionErrorCode code() {
        return code;
    }

    public List<ExpressionDiagnostic> diagnostics() {
        return diagnostics;
    }

    public boolean retryable() {
        return retryable;
    }

    @Override
    public String toString() {
        return getClass().getName() + "[code=" + code + ", message=" + getMessage()
                + ", diagnostics=" + diagnostics + ", retryable=" + retryable + "]";
    }

    private static String requireSafeMessage(String safeMessage) {
        if (safeMessage == null || safeMessage.isBlank()) {
            throw new IllegalArgumentException("safeMessage is required");
        }
        return safeMessage;
    }
}
