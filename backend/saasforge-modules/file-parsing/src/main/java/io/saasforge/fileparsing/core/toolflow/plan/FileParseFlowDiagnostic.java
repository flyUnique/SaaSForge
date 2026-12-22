package io.saasforge.fileparsing.core.toolflow.plan;

public record FileParseFlowDiagnostic(String code, String nodePath, String expressionSlot, String safeMessage) {
    public FileParseFlowDiagnostic {
        if (code == null || !code.matches("FLOW_[A-Z0-9_]+") || nodePath == null || safeMessage == null || safeMessage.isBlank()) {
            throw new IllegalArgumentException("invalid flow diagnostic");
        }
    }
}
