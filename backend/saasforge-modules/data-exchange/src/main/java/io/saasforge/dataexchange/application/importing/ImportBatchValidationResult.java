package io.saasforge.dataexchange.application.importing;

import java.util.List;

public record ImportBatchValidationResult(
        boolean validResult,
        List<ImportError> errors
) {

    public ImportBatchValidationResult {
        errors = errors == null ? List.of() : List.copyOf(errors);
        if (validResult && !errors.isEmpty()) {
            throw new IllegalArgumentException("valid result cannot contain errors");
        }
    }

    public boolean isValid() {
        return validResult;
    }

    public static ImportBatchValidationResult valid() {
        return new ImportBatchValidationResult(true, List.of());
    }

    public static ImportBatchValidationResult invalid(List<ImportError> errors) {
        return new ImportBatchValidationResult(false, errors);
    }
}
