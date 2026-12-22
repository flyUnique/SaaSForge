package io.saasforge.fileparsing.core.flow;

import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;

/** Only the durable attempt wrapper binds an extractor claim to its actual persisted lease. */
public final class FileParseUnitFailureException extends FileParseStageExecutionException implements FileParseDiagnosticFailure {
    private final FileParseUnitFailure failure;
    private final java.util.List<Long> diagnostics;
    public FileParseUnitFailureException(FileParseUnitFailure failure) {
        this(failure, java.util.List.of());
    }
    public FileParseUnitFailureException(FileParseUnitFailure failure, java.util.List<Long> diagnostics) {
        super(failure.errorCode(), false);
        this.diagnostics = java.util.List.copyOf(diagnostics);
        if (failure.evidence() == null) throw new IllegalArgumentException("bound content failure requires evidence");
        this.failure = failure;
    }
    @Override public Long diagnosticUnitId() { return failure.evidence().child().unitId(); }
    @Override public java.util.List<Long> diagnosticArtifactIds() { return diagnostics; }
    public FileParseUnitFailure failure() { return failure; }
}
