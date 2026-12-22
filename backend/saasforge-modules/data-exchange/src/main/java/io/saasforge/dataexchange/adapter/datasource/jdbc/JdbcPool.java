package io.saasforge.dataexchange.adapter.datasource.jdbc;

import java.sql.Connection;
import java.sql.SQLException;

interface JdbcPool extends AutoCloseable {

    Connection connection() throws SQLException;

    default Connection connection(Connector connector) throws SQLException {
        return connection();
    }

    @FunctionalInterface
    interface Connector {
        Connection open(java.util.function.BooleanSupplier currentBorrower) throws SQLException;
    }

    @Override
    void close();
}
