package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentConversationRunReader;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentConversationRunReader implements AgentConversationRunReader {
    private final AgentConversationRunMapper mapper;

    public MybatisAgentConversationRunReader(AgentConversationRunMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public Optional<Turn> latest(AgentRuntimeScope scope, Long threadId, long beforeSequence) {
        return Optional.ofNullable(mapper.latest(scope, threadId, beforeSequence));
    }

    @Override
    public List<Turn> forMessages(
            AgentRuntimeScope scope, Long threadId, List<Long> messageIds, List<Long> outputRunIds) {
        return messageIds.isEmpty() ? List.of() : mapper.forMessages(scope, threadId, messageIds, outputRunIds);
    }
}
