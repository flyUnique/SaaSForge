package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import java.time.Instant;

final class AgentRunDeliveryCandidateRow {

    Long tenantId;
    Long sourceAppId;
    Long runId;
    Long asyncJobId;
    Long runVersion;
    Instant deadlineAt;
}
