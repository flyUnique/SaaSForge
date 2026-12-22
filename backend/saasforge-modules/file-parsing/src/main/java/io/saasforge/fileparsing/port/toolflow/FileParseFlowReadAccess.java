package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot;
import io.saasforge.security.SecurityContext;

/** Current business, Profile and File authorization; never reconstructs an execution lease for a historical read. */
public interface FileParseFlowReadAccess {
    void production(SecurityContext context, Long requestId, boolean sensitive);
    void debug(SecurityContext context, Long runId, Long runCaseId, boolean sensitive);
    void output(SecurityContext context, FlowRunSnapshot run, Long nodeId);
    /** Receipt-owned pure projection; no synthetic FlowRun/node is supplied to gain source authorization. */
    default void projection(SecurityContext context,Long requestId,java.util.List<Long> profileIds,java.util.List<Long> artifactIds,boolean sensitive) {
        throw new IllegalStateException("FILE_PARSE_PROJECTION_READ_ACCESS_UNAVAILABLE");
    }

}
