package io.saasforge.reporting.application.common;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ReportingRuntimeException extends RuntimeException {

    private static final Set<String> SAFE_DETAIL_KEYS = Set.of(
            "cellKey",
            "compiledPlanDigest",
            "compilerVersion",
            "datasetKey",
            "definitionContentDigest",
            "definitionId",
            "dependencyType",
            "fieldKey",
            "issueCode",
            "location",
            "logicalPath",
            "metricKey",
            "reason",
            "regionKey",
            "reportDefinitionId",
            "reportVersionId",
            "resourceId",
            "resourceKey",
            "resourceType",
            "sheetKey",
            "slotKey",
            "version",
            "versionId"
    );

    private final ReportingErrorCode errorCode;
    private final Map<String, String> details;

    public ReportingRuntimeException(ReportingErrorCode errorCode, String message) {
        this(errorCode, message, Map.of(), null);
    }

    public ReportingRuntimeException(ReportingErrorCode errorCode, String message, Throwable cause) {
        this(errorCode, message, Map.of(), cause);
    }

    public ReportingRuntimeException(
            ReportingErrorCode errorCode,
            String message,
            Map<String, String> details
    ) {
        this(errorCode, message, details, null);
    }

    public ReportingRuntimeException(
            ReportingErrorCode errorCode,
            String message,
            Map<String, String> details,
            Throwable cause
    ) {
        super(safeMessage(errorCode, message), cause);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
        this.details = safeDetails(details);
    }

    public ReportingErrorCode getErrorCode() {
        return errorCode;
    }

    public String getExternalCode() {
        return errorCode.externalCode();
    }

    public Map<String, String> getDetails() {
        return details;
    }

    private static String safeMessage(ReportingErrorCode errorCode, String message) {
        Objects.requireNonNull(errorCode, "errorCode");
        if (message == null || message.isBlank()) {
            return errorCode.externalCode();
        }
        String normalized = message.strip().replaceAll("[\\r\\n\\t]+", " ");
        if (containsSensitiveText(normalized)) {
            return errorCode.externalCode();
        }
        return normalized.substring(0, Math.min(normalized.length(), 500));
    }

    private static Map<String, String> safeDetails(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        LinkedHashMap<String, String> copied = new LinkedHashMap<>();
        values.entrySet().stream()
                .filter(entry -> entry.getKey() != null && entry.getValue() != null)
                .filter(entry -> safeDetailKey(entry.getKey()))
                .filter(entry -> !containsSensitiveText(entry.getValue()))
                .limit(20)
                .forEach(entry -> copied.put(limit(entry.getKey(), 64), limit(entry.getValue(), 256)));
        return Collections.unmodifiableMap(copied);
    }

    private static boolean safeDetailKey(String key) {
        return SAFE_DETAIL_KEYS.contains(key);
    }

    private static boolean containsSensitiveText(String value) {
        String normalized = value.toLowerCase(java.util.Locale.ROOT);
        return normalized.contains("select ")
                || normalized.contains("insert ")
                || normalized.contains("update ")
                || normalized.contains("delete ")
                || normalized.contains("password")
                || normalized.contains("credential")
                || normalized.contains("authorization")
                || normalized.contains("bearer ")
                || normalized.contains("secret")
                || normalized.contains("jdbc:");
    }

    private static String limit(String value, int maximumLength) {
        String normalized = value.strip().replaceAll("[\\r\\n\\t]+", " ");
        return normalized.substring(0, Math.min(normalized.length(), maximumLength));
    }
}
