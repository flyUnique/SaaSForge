package io.saasforge.dataexchange.application.spreadsheet;

import java.nio.file.Path;

public record SpreadsheetReadRequest(
        Path path,
        SpreadsheetFormat format,
        String sheetName,
        int headerRowNumber,
        int batchSize,
        int maxRows,
        int maxColumns
) {

    public SpreadsheetReadRequest {
        if (path == null) {
            throw new IllegalArgumentException("path must not be null");
        }
        if (format == null) {
            throw new IllegalArgumentException("format must not be null");
        }
        if (sheetName == null || sheetName.isBlank()) {
            throw new IllegalArgumentException("sheetName must not be blank");
        }
        if (headerRowNumber < 1 || batchSize < 1 || maxRows < 1 || maxColumns < 1) {
            throw new IllegalArgumentException("row, batch and column limits must be positive");
        }
    }
}
