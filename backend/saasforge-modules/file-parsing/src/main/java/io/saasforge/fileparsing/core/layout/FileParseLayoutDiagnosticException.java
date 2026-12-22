package io.saasforge.fileparsing.core.layout;

import io.saasforge.fileparsing.core.flow.FileParsePendingDiagnosticFailure;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import java.util.List;

/** A hard engine failure carries only the triggering page's verified diagnostics, never prior content pending. */
public final class FileParseLayoutDiagnosticException extends FileParseStageExecutionException implements FileParsePendingDiagnosticFailure {
    private final List<FileParsePendingLayoutDiagnostic> diagnostics;
    public FileParseLayoutDiagnosticException(String code,List<FileParsePendingLayoutDiagnostic> diagnostics) {
        super(code,false);
        this.diagnostics=List.copyOf(diagnostics);
    }
    @Override public List<FileParsePendingLayoutDiagnostic> diagnostics() { return diagnostics; }
}
