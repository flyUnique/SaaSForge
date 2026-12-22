package io.saasforge.fileparsing.core.debug;

import java.time.Instant;

/** Durable dispatch intent. UNKNOWN means an external effect cannot be disproved, including interrupted dispatch. */
public record FileParseDebugOcrCall(Long id, FileParseDebugRecords.Scope scope, Long runId, Long runCaseId,
        Long asyncJobId, long generation, int caseAttempt, int nativeJobAttempt, String logicalKey,
        String executionReference, Instant dispatchedAt) {
    public enum Outcome { UNKNOWN, RETURNED, FAILED, SUCCEEDED }

    public FileParseDebugOcrCall {
        if (id==null || id<1 || scope==null || runId==null || runId<1 || runCaseId==null || runCaseId<1
                || asyncJobId==null || asyncJobId<1 || generation<0 || caseAttempt<1 || nativeJobAttempt<1
                || executionReference==null || executionReference.isBlank() || dispatchedAt==null)
            throw new IllegalArgumentException("DEBUG_OCR_CALL_IDENTITY_REQUIRED");
        FileParseDebugRecords.digest(logicalKey);
    }
}
