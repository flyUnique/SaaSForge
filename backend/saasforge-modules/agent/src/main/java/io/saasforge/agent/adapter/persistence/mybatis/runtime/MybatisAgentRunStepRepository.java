package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentRunStepRepository implements AgentRunStepRepository {

    private final AgentRunStepMapper mapper;
    private final AgentRuntimeEntityConverter converter;

    public MybatisAgentRunStepRepository(
            AgentRunStepMapper mapper,
            AgentRuntimeEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public int nextObservationNumber(AgentRuntimeScope scope,Long runId) {
        var required=AgentRuntimePersistenceSupport.requireScope(scope);
        return mapper.nextObservationNumber(required.tenantId(),required.sourceAppId(),AgentRuntimePersistenceSupport.requirePositive(runId,"runId"));
    }

    @Override
    public void insert(AgentRunStep step) {
        mapper.insert(converter.toRunStepEntity(Objects.requireNonNull(step, "step must not be null")));
    }

    @Override
    public Optional<AgentRunStep> findById(AgentRuntimeScope scope, Long stepId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.selectByIdScope(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(stepId, "stepId")
                ))
                .map(converter::toRunStep);
    }

    @Override
    public Optional<AgentRunStep> findActiveByRunId(AgentRuntimeScope scope, Long runId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.selectActiveByRunId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(runId, "runId")
                ))
                .map(converter::toRunStep);
    }

    @Override
    public List<AgentRunStep> listByRunId(
            AgentRuntimeScope scope,
            Long runId,
            int afterStepNoExclusive,
            int limit
    ) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return mapper.selectByRunId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(runId, "runId"),
                        AgentRuntimePersistenceSupport.requireNonNegative(afterStepNoExclusive, "afterStepNoExclusive"),
                        AgentRuntimePersistenceSupport.capLimit(limit)
                )
                .stream()
                .map(converter::toRunStep)
                .toList();
    }

    @Override
    public boolean updateIfVersionMatches(AgentRunStep next, long expectedVersionNo) {
        AgentRunStepEntity entity = converter.toRunStepEntity(Objects.requireNonNull(next, "next must not be null"));
        return mapper.updateIfVersionMatches(
                entity,
                AgentRuntimePersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo")
        ) == 1;
    }

    @Override
    public int cancelAllActiveForRun(AgentRuntimeScope scope, Long runId, Instant cancelledAt) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return mapper.cancelAllActiveForRun(
                requiredScope.tenantId(),
                requiredScope.sourceAppId(),
                AgentRuntimePersistenceSupport.requirePositive(runId, "runId"),
                Objects.requireNonNull(cancelledAt, "cancelledAt must not be null")
        );
    }
}
