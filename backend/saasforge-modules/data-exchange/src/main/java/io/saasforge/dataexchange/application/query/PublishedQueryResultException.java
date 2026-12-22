package io.saasforge.dataexchange.application.query;

public final class PublishedQueryResultException extends IllegalArgumentException {

    private final String code;

    private PublishedQueryResultException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }

    static PublishedQueryResultException columnLimit() {
        return failure(
                "PUBLISHED_QUERY_RESULT_COLUMN_LIMIT_EXCEEDED",
                "published query result exceeds 64 columns"
        );
    }

    static PublishedQueryResultException rowLimit() {
        return failure(
                "PUBLISHED_QUERY_RESULT_ROW_LIMIT_EXCEEDED",
                "published query result exceeds 10000 rows"
        );
    }

    static PublishedQueryResultException stringLimit() {
        return failure(
                "PUBLISHED_QUERY_RESULT_STRING_LIMIT_EXCEEDED",
                "published query string value exceeds 4096 characters"
        );
    }

    static PublishedQueryResultException byteLimit() {
        return failure(
                "PUBLISHED_QUERY_RESULT_BYTE_LIMIT_EXCEEDED",
                "published query result exceeds 16 MiB encoded size"
        );
    }

    static PublishedQueryResultException sensitiveColumn() {
        return failure(
                "PUBLISHED_QUERY_RESULT_SENSITIVE_COLUMN",
                "published query result contains a sensitive column"
        );
    }

    static PublishedQueryResultException duplicateColumn() {
        return failure(
                "PUBLISHED_QUERY_RESULT_DUPLICATE_COLUMN",
                "published query result contains duplicate columns"
        );
    }

    static PublishedQueryResultException undeclaredColumn() {
        return failure(
                "PUBLISHED_QUERY_RESULT_UNDECLARED_COLUMN",
                "published query result contains an undeclared column"
        );
    }

    static PublishedQueryResultException missingColumn() {
        return failure(
                "PUBLISHED_QUERY_RESULT_MISSING_COLUMN",
                "published query result is missing a declared column"
        );
    }

    static PublishedQueryResultException unsupportedValue() {
        return failure(
                "PUBLISHED_QUERY_RESULT_UNSUPPORTED_VALUE",
                "published query result contains unsupported scalar value"
        );
    }

    static PublishedQueryResultException typeMismatch() {
        return failure(
                "PUBLISHED_QUERY_RESULT_TYPE_MISMATCH",
                "published query scalar does not match declared type"
        );
    }

    private static PublishedQueryResultException failure(String code, String message) {
        return new PublishedQueryResultException(code, message);
    }
}
