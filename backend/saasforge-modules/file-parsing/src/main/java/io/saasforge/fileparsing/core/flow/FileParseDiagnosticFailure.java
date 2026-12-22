package io.saasforge.fileparsing.core.flow;

import java.util.List;

/** Published diagnostics await the owning unit's failure fence. */
public interface FileParseDiagnosticFailure {
    Long diagnosticUnitId();
    List<Long> diagnosticArtifactIds();
}
