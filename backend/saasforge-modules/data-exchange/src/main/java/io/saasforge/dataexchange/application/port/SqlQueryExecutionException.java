package io.saasforge.dataexchange.application.port;

public class SqlQueryExecutionException extends RuntimeException {

    public SqlQueryExecutionException(String errorCode) {
        super(errorCode);
    }
}
