package io.saasforge.fileparsing.core.preprocess;

import java.time.Instant;

public record FileParsePreprocessUnit(Long id, FileParsePreprocessContext context, FileParsePreprocessPlan plan,
        State state, int attempt, String leaseToken, Instant leaseUntil, String executionRef,
        FileParsePreprocessResult result, String safeErrorCode, boolean retryable, FileParsePreprocessFailure.Kind failureKind, @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Instant nextRunAt) {
    public FileParsePreprocessUnit(Long id, FileParsePreprocessContext context, FileParsePreprocessPlan plan,
            State state, int attempt, String leaseToken, Instant leaseUntil, String executionRef,
            FileParsePreprocessResult result, String safeErrorCode, boolean retryable, FileParsePreprocessFailure.Kind failureKind) {
        this(id,context,plan,state,attempt,leaseToken,leaseUntil,executionRef,result,safeErrorCode,retryable,failureKind,null);
    }
    public FileParsePreprocessUnit(Long id, FileParsePreprocessContext context, FileParsePreprocessPlan plan,
            State state, int attempt, String leaseToken, Instant leaseUntil, String executionRef,
            FileParsePreprocessResult result, String safeErrorCode, boolean retryable) {
        this(id, context, plan, state, attempt, leaseToken, leaseUntil, executionRef, result, safeErrorCode, retryable, null);
    }
    public enum State { PENDING, RUNNING, SUCCEEDED, FAILED, CANCELLED, WAITING_RESOURCE }
}
