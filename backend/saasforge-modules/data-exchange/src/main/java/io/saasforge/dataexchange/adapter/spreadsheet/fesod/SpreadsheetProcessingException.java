package io.saasforge.dataexchange.adapter.spreadsheet.fesod;

class SpreadsheetProcessingException extends RuntimeException {

    SpreadsheetProcessingException(String message) {
        super(message);
    }

    SpreadsheetProcessingException(String message, Throwable cause) {
        super(message, cause);
    }
}
