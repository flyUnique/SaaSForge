package io.saasforge.dataexchange.application.importing;

public record ImportError(
        long rowNumber,
        String columnName,
        String errorCode,
        String message
) {

    public ImportError {
        if (rowNumber < 1) {
            throw new IllegalArgumentException("rowNumber must be positive");
        }
        if (errorCode == null || errorCode.isBlank()) {
            throw new IllegalArgumentException("errorCode must not be blank");
        }
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
    }
}
