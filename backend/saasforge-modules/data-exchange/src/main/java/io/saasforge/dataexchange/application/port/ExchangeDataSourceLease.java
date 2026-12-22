package io.saasforge.dataexchange.application.port;

import java.sql.Connection;

public interface ExchangeDataSourceLease extends AutoCloseable {

    Connection connection();

    SqlExecutionLimits executionLimits();

    @Override
    void close();
}
