package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;

/** Original owned native facts only, including inactive owners. Never dispatch, accept output or fabricate a lease. */
@FunctionalInterface
public interface FileParseFlowNativeRetentionProbe {
    boolean hasUnresolved(FileParseFlowRunRef flow);
}
