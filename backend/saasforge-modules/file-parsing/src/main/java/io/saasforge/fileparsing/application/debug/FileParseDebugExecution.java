package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import java.util.Objects;

/** Internal worker fence, never an HTTP request DTO or proof by itself. */
public record FileParseDebugExecution(Scope scope, Long runId, Long runCaseId, Long asyncJobId,
        long generation, int attempt, String leaseToken, int jobAttempt) {
    public FileParseDebugExecution {
        Objects.requireNonNull(scope);
        if (runId == null || runId < 1 || runCaseId == null || runCaseId < 1 || asyncJobId == null || asyncJobId < 1
                || generation < 0 || attempt < 1 || jobAttempt < 1 || leaseToken == null || leaseToken.isBlank())
            throw new IllegalArgumentException("debug execution requires an actual case lease");
    }
    public FileParseResourceContext resourceContext(String logicalCall) {
        return new FileParseResourceContext(scope.tenantId(), scope.sourceAppId(), null, asyncJobId,
                "case:" + runCaseId + ":" + logicalCall, FileParseResourceContext.OwnerType.DEBUG_RUN, runId, this);
    }
    public String executionReference() { return "async-job:" + asyncJobId + ":debug-run:" + runId + ":case:" + runCaseId; }
}
