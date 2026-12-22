package io.saasforge.dataexchange.application.common;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class ExchangeConfigurationException extends ApplicationException {

    private ExchangeConfigurationException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    public static ExchangeConfigurationException notFound(ExchangeResourceType type, Long id) {
        return new ExchangeConfigurationException(
                ErrorType.NOT_FOUND,
                "EXCHANGE_CONFIGURATION_NOT_FOUND",
                type.name().toLowerCase() + " configuration not found: " + id
        );
    }

    public static ExchangeConfigurationException forbidden(String permissionCode) {
        return new ExchangeConfigurationException(
                ErrorType.FORBIDDEN,
                "EXCHANGE_CONFIGURATION_FORBIDDEN",
                "missing data-exchange permission: " + permissionCode
        );
    }

    public static ExchangeConfigurationException selfApprovalForbidden() {
        return new ExchangeConfigurationException(
                ErrorType.CONFLICT,
                "EXCHANGE_SELF_APPROVAL_FORBIDDEN",
                "creator, last editor, or submitter cannot decide the version"
        );
    }

    public static ExchangeConfigurationException stateConflict(String message) {
        return new ExchangeConfigurationException(
                ErrorType.CONFLICT,
                "EXCHANGE_CONFIGURATION_STATE_CONFLICT",
                message
        );
    }

    public static ExchangeConfigurationException concurrentModification() {
        return new ExchangeConfigurationException(
                ErrorType.CONFLICT,
                "EXCHANGE_CONFIGURATION_CONCURRENT_MODIFICATION",
                "configuration changed concurrently"
        );
    }

    public static ExchangeConfigurationException spreadsheetAdapterUnavailable() {
        return new ExchangeConfigurationException(
                ErrorType.BUSINESS,
                "EXCHANGE_SPREADSHEET_ADAPTER_UNAVAILABLE",
                "spreadsheet template validation is unavailable"
        );
    }

    public static ExchangeConfigurationException invalidDefinition(String message) {
        return new ExchangeConfigurationException(
                ErrorType.BAD_REQUEST,
                "EXCHANGE_CONFIGURATION_INVALID_DEFINITION",
                message
        );
    }

}
