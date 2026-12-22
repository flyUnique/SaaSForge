package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import io.saasforge.agent.core.run.AgentRunResult;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.security.PrincipalType;

import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentRunResultRepository implements AgentRunResultRepository {
    private final AgentRunResultMapper mapper;

    public MybatisAgentRunResultRepository(AgentRunResultMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public Optional<AgentRunResult> findByRunId(AgentRuntimeScope scope, Long runId) {
        return Optional.ofNullable(mapper.find(scope, runId))
                .map(
                        r ->
                                new AgentRunResult(
                                        r.id,
                                        new AgentRuntimeScope(r.tenantId, r.sourceAppId),
                                        r.runId,
                                        r.finalMessageId,
                                        r.modelObservationId,
                                        r.sessionId,
                                        r.stateRevision,
                                        r.turnId,
                                        r.finalDigest,
                                        r.acceptedAt,
                                        PrincipalType.valueOf(r.acceptedByType),
                                        r.acceptedById,
                                        r.asyncJobId));
    }

    @Override
    public AgentRunResult insert(AgentRunResult result) {
        if (mapper.insert(result) != 1)
            throw new IllegalStateException("AGENT_RESULT_INSERT_FAILED");
        return findByRunId(result.scope(), result.runId()).orElseThrow();
    }
}
