package io.saasforge.dataexchange.adapter.datasource.jdbc.mysql;

import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDatabaseStrategy;
import io.saasforge.dataexchange.adapter.datasource.jdbc.ResolvedResourceLimits;
import io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.SQLExceptionOverride;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Properties;

public final class MySqlJdbcStrategy implements JdbcDatabaseStrategy {
    @Override public ExchangeDatabaseType type() { return ExchangeDatabaseType.MYSQL; }
    @Override public String driverClassName() { return "com.mysql.cj.jdbc.Driver"; }

    @Override
    public String jdbcUrl(String host, int port, String database, String sslMode) {
        String mode = switch (sslMode.toUpperCase(Locale.ROOT)) {
            case "DISABLE" -> "DISABLED";
            case "REQUIRE" -> "REQUIRED";
            case "VERIFY_CA" -> "VERIFY_CA";
            case "VERIFY_FULL" -> "VERIFY_IDENTITY";
            default -> throw new IllegalArgumentException("Unsupported MySQL TLS mode");
        };
        return "jdbc:mysql://" + host + ":" + port + "/" + database + "?sslMode=" + mode;
    }

    @Override
    public Properties driverProperties(ResolvedResourceLimits limits) {
        type().validateLockTimeoutMillis(limits.lockTimeoutMillis());
        Properties result = new Properties();
        result.setProperty("connectTimeout", String.valueOf(limits.connectionTimeoutMillis()));
        result.setProperty("socketTimeout", String.valueOf(limits.statementTimeoutMillis()));
        result.setProperty("allowMultiQueries", "false");
        result.setProperty("allowLoadLocalInfile", "false");
        result.setProperty("allowUrlInLocalInfile", "false");
        result.setProperty("useCursorFetch", "true");
        result.setProperty("useServerPrepStmts", "true");
        result.setProperty("readOnlyPropagatesToServer", "true");
        result.setProperty("queryTimeoutKillsConnection", "true");
        return result;
    }

    @Override
    public void configurePool(HikariConfig pool, ResolvedResourceLimits limits) {
        pool.setReadOnly(true);
        // A server-side timeout can leave unread packets in a cursor stream. HY000 alone does
        // not cause Hikari to evict that connection before the next prepared statement.
        pool.setExceptionOverride(new SQLExceptionOverride() {
            @java.lang.Override
            public SQLExceptionOverride.Override adjudicate(SQLException failure) {
                return isExecutionTimeout(failure)
                        ? SQLExceptionOverride.Override.MUST_EVICT : SQLExceptionOverride.Override.CONTINUE_EVICT;
            }
        });
    }

    public static boolean isExecutionTimeout(SQLException failure) {
        return failure instanceof SQLTimeoutException || failure.getErrorCode() == 3024;
    }

    @Override
    public void beginRead(Connection connection, int timeout, int lockTimeout) throws SQLException {
        type().validateLockTimeoutMillis(lockTimeout);
        connection.setReadOnly(true);
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET SESSION max_execution_time = " + timeout);
            statement.execute("SET SESSION lock_wait_timeout = " + lockTimeout / 1000);
        }
    }
}
