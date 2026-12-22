package io.saasforge.ai.port;

import io.saasforge.ai.core.AiInvocationAttempt;
import io.saasforge.ai.core.AiInvocationAttemptStatus;
import io.saasforge.ai.core.AiInvocationDebugSnapshot;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AiInvocationDebugRepository {

    void insertSnapshot(AiInvocationDebugSnapshot snapshot);

    void startAttempt(AiInvocationAttempt attempt);

    void finishAttempt(Long sourceAppId, Long tenantId, Long invocationId, int attemptNo,
            AiInvocationAttemptStatus status, String providerRequestId, String safeErrorCode,
            String summaryPayload, Instant finishedAt);

    Optional<AiInvocationDebugSnapshot> findSnapshot(Long sourceAppId, Long tenantId, Long invocationId);

    List<AiInvocationAttempt> findAttempts(Long sourceAppId, Long tenantId, Long invocationId);

}
