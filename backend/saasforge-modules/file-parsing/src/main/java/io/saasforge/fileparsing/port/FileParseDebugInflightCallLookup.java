package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;

/** Retention must retain unknown remote effects even after their local resource lease expires. */
public interface FileParseDebugInflightCallLookup {
    boolean hasInflight(Scope scope, Long runId);
}
