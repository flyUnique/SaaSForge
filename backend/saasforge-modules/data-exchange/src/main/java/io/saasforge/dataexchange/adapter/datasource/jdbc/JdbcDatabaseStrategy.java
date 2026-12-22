package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType;
import com.zaxxer.hikari.HikariConfig;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

/** Database differences only. Authorization, credentials and frozen bindings remain shared. */
public interface JdbcDatabaseStrategy {
    ExchangeDatabaseType type();
    String driverClassName();
    String jdbcUrl(String host, int port, String encodedDatabase, String sslMode);
    Properties driverProperties(ResolvedResourceLimits limits);
    void configurePool(HikariConfig pool, ResolvedResourceLimits limits);
    void beginRead(Connection connection, int statementTimeoutMillis, int lockTimeoutMillis) throws SQLException;

    default Connection open(String jdbcUrl, Properties properties) throws SQLException {
        return DriverManager.getConnection(jdbcUrl, properties);
    }

    default void configureStatement(Statement statement, int timeoutMillis, int lockTimeoutMillis) throws SQLException {
        statement.setQueryTimeout(Math.max(1, (int) ((timeoutMillis + 999L) / 1000)));
    }

    default boolean transactional() {
        return true;
    }

    default void completeRead(Connection connection) throws SQLException {
        if (transactional()) {
            connection.commit();
        }
    }

    default void rollbackRead(Connection connection) throws SQLException {
        if (transactional()) {
            connection.rollback();
        }
    }
}
