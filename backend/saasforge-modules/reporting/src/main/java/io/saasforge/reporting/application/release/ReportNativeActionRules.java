package io.saasforge.reporting.application.release;

final class ReportNativeActionRules {
    private ReportNativeActionRules() { }
    static void positive(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " must be positive");
    }
    static void digest(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("content digest invalid");
    }
}
