package io.saasforge.dataexchange.application.port;

public interface SqlQueryExecutor {

    void stream(SqlQueryRequest request, RowBatchConsumer consumer);
}
