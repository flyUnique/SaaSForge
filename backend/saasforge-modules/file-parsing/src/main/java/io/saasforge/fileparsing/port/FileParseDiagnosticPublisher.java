package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import java.util.List;

/** A registered processor may publish prepared diagnostic evidence before fenced failure acceptance. */
public interface FileParseDiagnosticPublisher {
    List<Long> publishDiagnostics(FileParseProcessorContext context, List<FileParsePendingLayoutDiagnostic> diagnostics);
}
