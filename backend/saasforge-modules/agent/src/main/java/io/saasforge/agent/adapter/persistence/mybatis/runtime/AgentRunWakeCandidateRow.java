package io.saasforge.agent.adapter.persistence.mybatis.runtime;

final class AgentRunWakeCandidateRow {

    Long tenantId;
    Long sourceAppId;
    Long runId;
    Long asyncJobId;
    Long runVersion;
}
