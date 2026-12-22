package io.saasforge.dataexchange.application.spreadsheet;

import java.nio.file.Path;
import java.util.List;

public record SpreadsheetFillRequest(
        Path templatePath,
        String sheetName,
        List<String> headers,
        int maxRows,
        String filenamePrefix
) {

    public SpreadsheetFillRequest {
        if (templatePath == null) {
            throw new IllegalArgumentException("templatePath must not be null");
        }
        if (sheetName == null || sheetName.isBlank()) {
            throw new IllegalArgumentException("sheetName must not be blank");
        }
        headers = headers == null ? List.of() : List.copyOf(headers);
        if (headers.isEmpty()) {
            throw new IllegalArgumentException("headers must not be empty");
        }
        if (maxRows < 1) {
            throw new IllegalArgumentException("maxRows must be positive");
        }
        if (filenamePrefix == null || filenamePrefix.isBlank()) {
            filenamePrefix = "data-exchange-template";
        }
    }
}
