package io.saasforge.ai.application;

import io.saasforge.ai.core.AiInvocation;

import java.time.Instant;

public sealed interface AiInvocationClaimResult
        permits AiInvocationClaimResult.Claimed,
                AiInvocationClaimResult.Replay,
                AiInvocationClaimResult.RedactedReplay,
                AiInvocationClaimResult.InProgress,
                AiInvocationClaimResult.TerminalFailure {

    record Claimed(Long invocationId, int attemptNo, Instant leaseExpiresAt)
            implements AiInvocationClaimResult {
    }

    record Replay(AiInvocation invocation) implements AiInvocationClaimResult {
    }

    record RedactedReplay(Long invocationId) implements AiInvocationClaimResult {
    }

    record InProgress(Long invocationId, int attemptNo, Instant retryAt)
            implements AiInvocationClaimResult {
    }

    record TerminalFailure(Long invocationId, String safeErrorCode, String resultSummaryPayload)
            implements AiInvocationClaimResult {
        public TerminalFailure(Long invocationId, String safeErrorCode) { this(invocationId, safeErrorCode, "{}"); }
    }
}
