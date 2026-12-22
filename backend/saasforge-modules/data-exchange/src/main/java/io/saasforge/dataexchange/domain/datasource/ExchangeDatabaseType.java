package io.saasforge.dataexchange.domain.datasource;

import java.util.Objects;
import java.util.Set;
import java.util.Locale;

public enum ExchangeDatabaseType {
    POSTGRESQL,
    MYSQL,
    CLICKHOUSE;

    public static ExchangeDatabaseType require(String value) {
        return valueOf(Objects.requireNonNull(value, "databaseType"));
    }

    public Set<String> tlsModes() {
        return switch (this) {
            case POSTGRESQL -> Set.of("DISABLE", "ALLOW", "PREFER", "REQUIRE", "VERIFY_CA", "VERIFY_FULL");
            case MYSQL -> Set.of("DISABLE", "REQUIRE", "VERIFY_CA", "VERIFY_FULL");
            case CLICKHOUSE -> Set.of("DISABLE", "VERIFY_FULL");
        };
    }

    public void validateTlsMode(String mode) {
        if (mode == null || !tlsModes().contains(mode.toUpperCase(Locale.ROOT))) {
            throw new IllegalArgumentException(name() + " TLS mode is unsupported");
        }
    }

    public void validateLockTimeoutMillis(int timeoutMillis) {
        if (this != POSTGRESQL && timeoutMillis < 1000) {
            throw new IllegalArgumentException("MySQL and ClickHouse lock timeout must be at least 1000ms");
        }
    }

    public void validateIsolation(TenantIsolationMode mode) {
        Objects.requireNonNull(mode, "tenantIsolationMode");
        if (this != POSTGRESQL && mode != TenantIsolationMode.SQL_GUARD) {
            throw new IllegalArgumentException(name() + " requires SQL_GUARD isolation");
        }
    }
}
