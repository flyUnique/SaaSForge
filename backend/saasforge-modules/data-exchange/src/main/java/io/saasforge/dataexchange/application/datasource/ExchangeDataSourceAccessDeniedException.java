package io.saasforge.dataexchange.application.datasource;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class ExchangeDataSourceAccessDeniedException extends ApplicationException {

    public ExchangeDataSourceAccessDeniedException() {
        super(
                ErrorType.FORBIDDEN,
                "EXCHANGE_DATA_SOURCE_ACCESS_DENIED",
                "data source access denied"
        );
    }
}
