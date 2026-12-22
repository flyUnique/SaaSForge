package io.saasforge.dataexchange.application.spreadsheet;

public record SpreadsheetError(
        String code,
        String message,
        Integer rowNumber,
        String column
) {

    public SpreadsheetError {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
    }

    public static SpreadsheetError of(String code, String message) {
        return new SpreadsheetError(code, message, null, null);
    }
}
