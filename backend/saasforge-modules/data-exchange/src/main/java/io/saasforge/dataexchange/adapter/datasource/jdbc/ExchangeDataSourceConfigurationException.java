package io.saasforge.dataexchange.adapter.datasource.jdbc;

public final class ExchangeDataSourceConfigurationException extends RuntimeException {

    public ExchangeDataSourceConfigurationException() {
        super("Exchange data source configuration is invalid");
    }
}
