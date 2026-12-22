package io.saasforge.dataexchange.application.port;

/** Effective limits of the exact resolved connection, including a frozen configuration revision. */
public record SqlExecutionLimits(int statementTimeoutMillis, int lockTimeoutMillis, int fetchSize) {
    public SqlExecutionLimits {
        if (statementTimeoutMillis <= 0 || lockTimeoutMillis <= 0 || fetchSize <= 0) {
            throw new IllegalArgumentException("SQL execution limits must be positive");
        }
    }
}
