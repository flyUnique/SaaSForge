package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;

import java.util.List;
import java.util.Objects;

public final class MybatisAgentRunEventRepository implements AgentRunEventRepository {

    private static final int MAX_BATCH_SIZE = 500;

    private final AgentRunEventMapper mapper;
    private final AgentRuntimeEntityConverter converter;

    public MybatisAgentRunEventRepository(
            AgentRunEventMapper mapper,
            AgentRuntimeEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void appendAll(List<AgentRunEvent> events) {
        List<AgentRunEvent> requiredEvents = List.copyOf(Objects.requireNonNull(events, "events must not be null"));
        if (requiredEvents.isEmpty()) {
            throw new IllegalArgumentException("events must not be empty");
        }
        if (requiredEvents.size() > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("events must not exceed " + MAX_BATCH_SIZE + " rows");
        }
        AgentRunEvent first = requiredEvents.getFirst();
        long expectedSequence = first.sequence();
        for (AgentRunEvent event : requiredEvents) {
            if (!event.scope().equals(first.scope()) || !event.runId().equals(first.runId())) {
                throw new IllegalArgumentException("events must share one scope and run");
            }
            if (event.sequence() != expectedSequence) {
                throw new IllegalArgumentException("events must have contiguous ascending sequences");
            }
            expectedSequence += 1;
        }
        mapper.insertBatch(requiredEvents.stream()
                .map(converter::toRunEventEntity)
                .toList());
    }

    @Override
    public List<AgentRunEvent> listAfter(AgentRuntimeScope scope, Long runId, long afterSequence, int limit) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return mapper.selectAfter(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(runId, "runId"),
                        AgentRuntimePersistenceSupport.requireNonNegative(afterSequence, "afterSequence"),
                        AgentContracts.capCursorFetchLimit(limit)
                )
                .stream()
                .map(converter::toRunEvent)
                .toList();
    }
}
