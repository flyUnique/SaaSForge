package io.saasforge.reporting.application.definition;

public record ReportDefinitionPageQuery(Long appId, String keyword, Boolean enabled, int offset, int limit) {

    public ReportDefinitionPageQuery {
        if (appId == null || appId <= 0) throw new IllegalArgumentException("appId is required");
        if (offset < 0) throw new IllegalArgumentException("offset must not be negative");
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("limit must be between 1 and 100");
    }
}
