package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import java.time.Instant;

public final class AgentRunResultEntity {
    public Long id,
            tenantId,
            sourceAppId,
            runId,
            finalMessageId,
            modelObservationId,
            sessionId,
            acceptedById,
            asyncJobId;
    public long stateRevision;
    public String turnId, finalDigest, acceptedByType;
    public Instant acceptedAt;
}
