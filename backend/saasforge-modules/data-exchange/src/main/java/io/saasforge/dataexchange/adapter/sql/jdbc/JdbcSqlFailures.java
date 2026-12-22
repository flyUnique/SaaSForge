package io.saasforge.dataexchange.adapter.sql.jdbc;

import com.clickhouse.client.api.ServerException;
import io.saasforge.dataexchange.adapter.datasource.jdbc.mysql.MySqlJdbcStrategy;
import io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Classifies driver failures without exposing vendor messages or connection details. */
final class JdbcSqlFailures {
    private JdbcSqlFailures() { }

    static boolean isTimeout(Throwable failure, ExchangeDatabaseType type) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        return isTimeout(failure, type, visited);
    }

    private static boolean isTimeout(Throwable failure, ExchangeDatabaseType type, Set<Throwable> visited) {
        if (failure == null || !visited.add(failure)) return false;
        if (failure instanceof SQLTimeoutException || failure instanceof SocketTimeoutException
                || failure instanceof HttpTimeoutException) return true;
        if (type == ExchangeDatabaseType.CLICKHOUSE && failure instanceof ServerException server
                && (server.getCode() == ServerException.EXECUTION_TIMEOUT || server.getCode() == 209)) return true;
        if (failure instanceof SQLException sql) {
            boolean vendorTimeout = switch (type) {
                case POSTGRESQL -> "57014".equals(sql.getSQLState());
                case MYSQL -> MySqlJdbcStrategy.isExecutionTimeout(sql) || sql.getErrorCode() == 1205;
                case CLICKHOUSE -> sql.getErrorCode() == 159 || sql.getErrorCode() == 209;
            };
            if (vendorTimeout || isTimeout(sql.getNextException(), type, visited)) return true;
        }
        return isTimeout(failure.getCause(), type, visited);
    }
}
