package io.saasforge.dataexchange.adapter.datasource.jdbc.clickhouse;

import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDatabaseStrategy;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcConnectionAdmission;
import io.saasforge.dataexchange.adapter.datasource.jdbc.ResolvedResourceLimits;
import io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType;
import com.zaxxer.hikari.HikariConfig;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Properties;

public final class ClickHouseJdbcStrategy implements JdbcDatabaseStrategy {
    @Override public ExchangeDatabaseType type() { return ExchangeDatabaseType.CLICKHOUSE; }
    @Override public String driverClassName() { return "com.clickhouse.jdbc.Driver"; }
    @Override public boolean transactional() { return false; }

    @Override
    public Connection open(String jdbcUrl, Properties properties) throws SQLException {
        // The standalone V2 artifact does not register itself with DriverManager.
        return new com.clickhouse.jdbc.Driver().connect(jdbcUrl, properties);
    }

    @Override
    public void configureStatement(Statement statement, int timeoutMillis, int lockTimeoutMillis) throws SQLException {
        type().validateLockTimeoutMillis(lockTimeoutMillis);
        JdbcDatabaseStrategy.super.configureStatement(statement, timeoutMillis, lockTimeoutMillis);
        // JDBC's integer-second timeout must not round up the server's millisecond budget.
        JdbcConnectionAdmission.configureClickHouseRead(statement, timeoutMillis, lockTimeoutMillis);
    }

    @Override
    public String jdbcUrl(String host, int port, String database, String sslMode) {
        String protocol = switch (sslMode.toUpperCase(Locale.ROOT)) {
            case "DISABLE" -> "http";
            case "VERIFY_FULL" -> "https";
            default -> throw new IllegalArgumentException("ClickHouse TLS requires DISABLE or VERIFY_FULL");
        };
        return "jdbc:clickhouse:" + protocol + "://" + host + ":" + port + "/" + database
                + "?ssl=" + protocol.equals("https");
    }

    @Override
    public Properties driverProperties(ResolvedResourceLimits limits) {
        type().validateLockTimeoutMillis(limits.lockTimeoutMillis());
        Properties result = new Properties();
        result.setProperty("connection_timeout", String.valueOf(limits.connectionTimeoutMillis()));
        result.setProperty("socket_timeout", String.valueOf(limits.statementTimeoutMillis()));
        result.setProperty("clickhouse_setting_readonly", "1");
        result.setProperty("clickhouse_setting_allow_ddl", "0");
        result.setProperty("clickhouse_setting_max_execution_time",
                String.valueOf(Math.max(1, (limits.statementTimeoutMillis() + 999L) / 1000)));
        result.setProperty("clickhouse_setting_lock_acquire_timeout", String.valueOf(limits.lockTimeoutMillis() / 1000));
        result.setProperty("clickhouse_setting_timeout_overflow_mode", "throw");
        result.setProperty("clickhouse_setting_timeout_before_checking_execution_speed", "0");
        result.setProperty("jdbc_ignore_unsupported_values", "false");
        return result;
    }

    @Override
    public void configurePool(HikariConfig pool, ResolvedResourceLimits limits) {
        // HTTP requests are stateless; readonly is enforced by server settings, not a JDBC hint.
    }

    @Override
    public void beginRead(Connection connection, int timeout, int lockTimeout) throws SQLException {
        type().validateLockTimeoutMillis(lockTimeout);
        if (!connection.getAutoCommit()) {
            throw new SQLException("ClickHouse requires stateless auto-commit queries");
        }
    }
}
