package io.saasforge.dataexchange.application.datasource;

import java.util.Objects;

public record DataSourceConnectionTestResult(
        Long versionId,
        String status,
        String message
) {

    public DataSourceConnectionTestResult {
        if (versionId == null || versionId <= 0) {
            throw new IllegalArgumentException("versionId must be positive");
        }
        if (!"SUCCEEDED".equals(status) && !"FAILED".equals(status)) {
            throw new IllegalArgumentException("connection test status is invalid");
        }
        message = Objects.requireNonNull(message, "message").trim();
        if (message.isEmpty()) {
            throw new IllegalArgumentException("message must not be blank");
        }
    }

    public static DataSourceConnectionTestResult succeeded(Long versionId, String message) {
        return new DataSourceConnectionTestResult(versionId, "SUCCEEDED", message);
    }

    public static DataSourceConnectionTestResult failed(Long versionId, String message) {
        return new DataSourceConnectionTestResult(versionId, "FAILED", message);
    }
}
