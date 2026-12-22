package io.saasforge.dataexchange.adapter.datasource.jdbc;

import java.util.Arrays;
import java.util.Objects;

public final class ResolvedJdbcConnectionProperties implements AutoCloseable {

    private final String jdbcUrl;
    private final String username;
    private final char[] password;
    private final ResolvedResourceLimits limits;
    private boolean destroyed;

    ResolvedJdbcConnectionProperties(
            String jdbcUrl,
            String username,
            char[] password,
            ResolvedResourceLimits limits
    ) {
        this.jdbcUrl = Objects.requireNonNull(jdbcUrl, "jdbcUrl must not be null");
        io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType.require(
                JdbcDatabaseStrategies.typeFromUrl(jdbcUrl)).validateLockTimeoutMillis(limits.lockTimeoutMillis());
        this.username = Objects.requireNonNull(username, "username must not be null");
        this.password = Arrays.copyOf(
                Objects.requireNonNull(password, "password must not be null"),
                password.length
        );
        this.limits = Objects.requireNonNull(limits, "limits must not be null");
    }

    public synchronized String jdbcUrl() {
        ensureAvailable();
        return jdbcUrl;
    }

    public synchronized String username() {
        ensureAvailable();
        return username;
    }

    public synchronized char[] passwordCopy() {
        ensureAvailable();
        return Arrays.copyOf(password, password.length);
    }

    public JdbcDatabaseStrategy strategy() {
        return JdbcDatabaseStrategies.require(JdbcDatabaseStrategies.typeFromUrl(jdbcUrl()));
    }

    public ResolvedResourceLimits limits() {
        return limits;
    }

    @Override
    public synchronized void close() {
        if (!destroyed) {
            Arrays.fill(password, '\0');
            destroyed = true;
        }
    }

    @Override
    public String toString() {
        return "ResolvedJdbcConnectionProperties[REDACTED, limits=" + limits + "]";
    }

    private void ensureAvailable() {
        if (destroyed) {
            throw new IllegalStateException("resolved JDBC properties have been destroyed");
        }
    }
}
