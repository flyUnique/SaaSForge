package io.saasforge.dataexchange.adapter.datasource;

import java.util.Arrays;
import java.util.Objects;

public final class CurrentApplicationPostgresConnectionProperties implements AutoCloseable {

    private static final String POSTGRESQL_JDBC_PREFIX = "jdbc:postgresql:";

    private final String jdbcUrl;
    private final String username;
    private char[] password;
    private boolean destroyed;

    public CurrentApplicationPostgresConnectionProperties(
            String jdbcUrl,
            String username,
            char[] password
    ) {
        if (jdbcUrl == null || jdbcUrl.isBlank() || !jdbcUrl.startsWith(POSTGRESQL_JDBC_PREFIX)) {
            throw new IllegalArgumentException("current application datasource must be PostgreSQL");
        }
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("current application datasource username is missing");
        }
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = Arrays.copyOf(Objects.requireNonNull(password, "password must not be null"), password.length);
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

    @Override
    public synchronized void close() {
        if (!destroyed) {
            Arrays.fill(password, '\0');
            destroyed = true;
        }
    }

    @Override
    public String toString() {
        return "CurrentApplicationPostgresConnectionProperties[REDACTED]";
    }

    private void ensureAvailable() {
        if (destroyed) {
            throw new IllegalStateException("current application datasource properties have been destroyed");
        }
    }
}
