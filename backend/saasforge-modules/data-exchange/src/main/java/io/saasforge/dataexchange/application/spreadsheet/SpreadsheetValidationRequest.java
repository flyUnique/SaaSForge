package io.saasforge.dataexchange.application.spreadsheet;

import java.nio.file.Path;
import java.util.List;

public record SpreadsheetValidationRequest(
        Path path,
        SpreadsheetFormat format,
        String sheetName,
        List<String> expectedHeaders,
        int headerRowNumber,
        int maxRows,
        int maxColumns,
        boolean requireTemplateMetadata,
        String expectedTemplateCode,
        Long expectedTemplateVersionId,
        String expectedContentDigest
) {

    public SpreadsheetValidationRequest(
            Path path,
            SpreadsheetFormat format,
            String sheetName,
            List<String> expectedHeaders,
            int headerRowNumber,
            int maxRows,
            int maxColumns
    ) {
        this(path, format, sheetName, expectedHeaders, headerRowNumber, maxRows, maxColumns, false, null, null, null);
    }

    public SpreadsheetValidationRequest {
        if (path == null) {
            throw new IllegalArgumentException("path must not be null");
        }
        if (format == null) {
            throw new IllegalArgumentException("format must not be null");
        }
        if (sheetName == null || sheetName.isBlank()) {
            throw new IllegalArgumentException("sheetName must not be blank");
        }
        expectedHeaders = expectedHeaders == null ? List.of() : List.copyOf(expectedHeaders);
        if (headerRowNumber < 1) {
            throw new IllegalArgumentException("headerRowNumber must be positive");
        }
        if (maxRows < 1) {
            throw new IllegalArgumentException("maxRows must be positive");
        }
        if (maxColumns < 1) {
            throw new IllegalArgumentException("maxColumns must be positive");
        }
        if (requireTemplateMetadata) {
            if (expectedTemplateCode == null || expectedTemplateCode.isBlank()) {
                throw new IllegalArgumentException("expectedTemplateCode must not be blank");
            }
            if (expectedTemplateVersionId == null) {
                throw new IllegalArgumentException("expectedTemplateVersionId must not be null");
            }
            if (expectedContentDigest == null || expectedContentDigest.isBlank()) {
                throw new IllegalArgumentException("expectedContentDigest must not be blank");
            }
        }
    }
}
