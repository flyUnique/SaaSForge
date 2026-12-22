package io.saasforge.fileparsing.core.flow;

import io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic;
import java.util.List;

/** Unpublished engine facts; no candidate, output artifact or failure acceptance is implied. */
public interface FileParsePendingDiagnosticFailure {
    List<FileParsePendingLayoutDiagnostic> diagnostics();
}
