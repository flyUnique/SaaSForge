package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;

/** Read-only native source eligibility; never creates a new invocation or accepts graph output. */
@FunctionalInterface
public interface FileParseFlowNativeReadiness {
    boolean isReady(FileParseFlowScope scope,Long requestId);
}
