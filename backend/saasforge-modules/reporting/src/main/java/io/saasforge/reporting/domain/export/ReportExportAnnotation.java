package io.saasforge.reporting.domain.export;

/** Business-owned state at export submission; never recalculated while a worker retries. */
public record ReportExportAnnotation(String text, String version) {
    public ReportExportAnnotation {
        if (text == null || text.isBlank() || text.length() > 512 || version == null || version.isBlank() || version.length() > 256) {
            throw new IllegalArgumentException("bounded export annotation text and version are required");
        }
    }
}
