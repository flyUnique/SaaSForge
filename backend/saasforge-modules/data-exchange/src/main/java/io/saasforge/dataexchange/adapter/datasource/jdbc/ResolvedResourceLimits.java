package io.saasforge.dataexchange.adapter.datasource.jdbc;

public record ResolvedResourceLimits(
        int maxPoolSize,
        int connectionTimeoutMillis,
        int statementTimeoutMillis,
        int lockTimeoutMillis,
        int fetchSize
) {

    public io.saasforge.dataexchange.application.port.SqlExecutionLimits executionLimits() {
        return new io.saasforge.dataexchange.application.port.SqlExecutionLimits(
                statementTimeoutMillis, lockTimeoutMillis, fetchSize);
    }

    public ResolvedResourceLimits {
        if (maxPoolSize <= 0 || connectionTimeoutMillis < 250 || statementTimeoutMillis <= 0
                || lockTimeoutMillis <= 0 || fetchSize <= 0) {
            throw new IllegalArgumentException("resolved resource limits are invalid");
        }
    }
}
