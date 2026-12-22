package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;

public final class ExportRowLimitExceededException extends SqlQueryExecutionException {

    public static final String ERROR_CODE = "EXCHANGE_EXPORT_ROW_LIMIT_EXCEEDED";

    public ExportRowLimitExceededException() {
        super(ERROR_CODE);
    }
}
