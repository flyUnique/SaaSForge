package io.saasforge.dataexchange.application.importing;

import java.util.List;

public record ImportBatchApplyResult(
        int succeeded,
        int failed,
        int skipped,
        List<ImportError> errors
) {

    public ImportBatchApplyResult {
        if (succeeded < 0 || failed < 0 || skipped < 0) {
            throw new IllegalArgumentException("import counters must not be negative");
        }
        errors = errors == null ? List.of() : List.copyOf(errors);
    }

    public static ImportBatchApplyResult applied(int appliedRows) {
        return new ImportBatchApplyResult(appliedRows, 0, 0, List.of());
    }

    public static ImportBatchApplyResult failed(List<ImportError> errors) {
        return new ImportBatchApplyResult(0, errors == null ? 0 : errors.size(), 0, errors);
    }

    public int appliedRows() {
        return succeeded;
    }
}
