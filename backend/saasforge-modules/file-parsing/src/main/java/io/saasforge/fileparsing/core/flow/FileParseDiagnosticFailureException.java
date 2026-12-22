package io.saasforge.fileparsing.core.flow;

import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import java.util.List;

/** Carries independent diagnostics without changing the original failure classification or retry policy. */
public final class FileParseDiagnosticFailureException extends FileParseStageExecutionException implements FileParseDiagnosticFailure {
    private final List<Long> ids;
    private final Long unitId;
    public FileParseDiagnosticFailureException(FileParseStageExecutionException original, List<Long> ids, Long unitId) {
        super(original.getMessage(), original.retryable(), original);
        this.ids = List.copyOf(ids);
        this.unitId = java.util.Objects.requireNonNull(unitId);
    }
    @Override public Long diagnosticUnitId() { return unitId; }
    @Override public List<Long> diagnosticArtifactIds() { return ids; }
}
