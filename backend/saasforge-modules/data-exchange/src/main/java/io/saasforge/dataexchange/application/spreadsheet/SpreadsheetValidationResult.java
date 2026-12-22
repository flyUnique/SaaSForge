package io.saasforge.dataexchange.application.spreadsheet;

import java.util.List;

public record SpreadsheetValidationResult(List<SpreadsheetError> errors) {

    public SpreadsheetValidationResult {
        errors = errors == null ? List.of() : List.copyOf(errors);
    }

    public boolean valid() {
        return errors.isEmpty();
    }

    public static SpreadsheetValidationResult validResult() {
        return new SpreadsheetValidationResult(List.of());
    }
}
