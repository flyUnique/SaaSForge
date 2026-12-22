package io.saasforge.dataexchange.adapter.datasource.jdbc.postgresql;

import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDatabaseStrategy;
import io.saasforge.dataexchange.adapter.datasource.jdbc.ResolvedResourceLimits;
import io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType;
import com.zaxxer.hikari.HikariConfig;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Properties;

public final class PostgresJdbcStrategy implements JdbcDatabaseStrategy {
    @Override public ExchangeDatabaseType type() { return ExchangeDatabaseType.POSTGRESQL; }
    @Override public String driverClassName() { return "org.postgresql.Driver"; }

    @Override
    public String jdbcUrl(String host, int port, String database, String sslMode) {
        String mode = switch (sslMode.toUpperCase(Locale.ROOT)) {
            case "DISABLE", "ALLOW", "PREFER", "REQUIRE" -> sslMode.toLowerCase(Locale.ROOT);
            case "VERIFY_CA" -> "verify-ca";
            case "VERIFY_FULL" -> "verify-full";
            default -> throw new IllegalArgumentException("Unsupported PostgreSQL TLS mode");
        };
        return "jdbc:postgresql://" + host + ":" + port + "/" + database + "?sslmode=" + mode;
    }

    @Override
    public Properties driverProperties(ResolvedResourceLimits limits) {
        Properties result = new Properties();
        result.setProperty("connectTimeout", String.valueOf(Math.max(1, (limits.connectionTimeoutMillis() + 999L) / 1000)));
        result.setProperty("socketTimeout", String.valueOf(Math.max(1, (limits.statementTimeoutMillis() + 999L) / 1000)));
        result.setProperty("readOnlyMode", "always");
        return result;
    }

    @Override
    public void configurePool(HikariConfig pool, ResolvedResourceLimits limits) {
        pool.setReadOnly(true);
        pool.setConnectionInitSql("SET default_transaction_read_only = on; SET statement_timeout = "
                + limits.statementTimeoutMillis() + "; SET lock_timeout = " + limits.lockTimeoutMillis());
    }

    @Override
    public void beginRead(Connection connection, int timeout, int lockTimeout) throws SQLException {
        connection.setReadOnly(true);
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET TRANSACTION READ ONLY");
            statement.execute("SET LOCAL statement_timeout = " + timeout);
            statement.execute("SET LOCAL lock_timeout = " + lockTimeout);
        }
    }
}
