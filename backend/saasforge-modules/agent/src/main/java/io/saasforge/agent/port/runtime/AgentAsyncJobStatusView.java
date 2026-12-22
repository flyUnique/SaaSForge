package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.asynctask.core.AsyncJobStatus;

import java.time.Instant;
import java.util.Objects;

public record AgentAsyncJobStatusView(
        Long tenantId,
        Long sourceAppId,
        Long asyncJobId,
        String jobType,
        String bizType,
        String bizId,
        AsyncJobStatus status,
        Instant timeoutAt
) {
    public AgentAsyncJobStatusView {
        tenantId = AgentContracts.requirePositiveId(tenantId, "tenantId");
        sourceAppId = AgentContracts.requirePositiveId(sourceAppId, "sourceAppId");
        asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        jobType = AgentContracts.requireNonBlank(jobType, "jobType");
        bizType = AgentContracts.requireNonBlank(bizType, "bizType");
        bizId = AgentContracts.requireNonBlank(bizId, "bizId");
        Objects.requireNonNull(status, "status must not be null");
    }
}
