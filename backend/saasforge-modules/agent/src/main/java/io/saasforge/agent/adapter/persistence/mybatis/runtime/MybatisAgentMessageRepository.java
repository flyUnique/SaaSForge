package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.port.runtime.AgentMessageRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

public final class MybatisAgentMessageRepository implements AgentMessageRepository {

    private final AgentMessageMapper mapper;
    private final AgentRuntimeEntityConverter converter;

    public MybatisAgentMessageRepository(
            AgentMessageMapper mapper,
            AgentRuntimeEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(AgentMessage message) {
        mapper.insert(converter.toMessageEntity(Objects.requireNonNull(message, "message must not be null")));
    }

    @Override
    public Optional<AgentMessage> findById(AgentRuntimeScope scope, Long messageId) {
        AgentRuntimeScope requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.selectByIdScope(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        AgentRuntimePersistenceSupport.requirePositive(messageId, "messageId")
                ))
                .map(converter::toMessage);
    }

    @Override
    public Optional<Summary> findSummaryById(AgentRuntimeScope scope, Long threadId, Long messageId) {
        var requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return Optional.ofNullable(mapper.selectSummaryById(
                requiredScope.tenantId(), requiredScope.sourceAppId(),
                AgentContracts.requirePositiveId(threadId, "threadId"),
                AgentContracts.requirePositiveId(messageId, "messageId")));
    }

    @Override
    public Map<Long, AgentStoredPayload> findAvailableContents(
            AgentRuntimeScope scope, Long threadId, List<Long> messageIds, Instant now, boolean includeAssistant) {
        var requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        AgentContracts.requirePositiveId(threadId, "threadId");
        AgentContracts.requireInstant(now, "now");
        var ids = checkedIds(messageIds, AgentContracts.MAX_CURSOR_FETCH_SIZE);
        if (ids.isEmpty()) return Map.of();
        return mapper.selectAvailableContents(requiredScope.tenantId(), requiredScope.sourceAppId(),
                        threadId, ids, now, includeAssistant).stream()
                .collect(Collectors.toUnmodifiableMap(row -> row.id,
                        row -> new AgentStoredPayload(row.contentPayload, row.contentDigest)));
    }

    @Override
    public List<InputSource> findInputSources(AgentSessionKey key, List<Long> messageIds) {
        Objects.requireNonNull(key, "key must not be null");
        var ids = checkedIds(messageIds, AgentContracts.MAX_SESSION_SOURCES);
        return ids.isEmpty() ? List.of() : List.copyOf(mapper.selectInputSources(key, ids));
    }

    private static List<Long> checkedIds(List<Long> messageIds, int maximum) {
        if (messageIds.size() > maximum) throw new IllegalArgumentException("too many messageIds");
        return messageIds.stream().map(id -> AgentContracts.requirePositiveId(id, "messageId")).toList();
    }

    @Override
    public List<Summary> findRecentSummariesBefore(
            AgentRuntimeScope scope, Long threadId, long beforeSequenceExclusive, int limit) {
        var requiredScope = AgentRuntimePersistenceSupport.requireScope(scope);
        return List.copyOf(mapper.selectRecentSummaries(
                requiredScope.tenantId(),
                requiredScope.sourceAppId(),
                AgentRuntimePersistenceSupport.requirePositive(threadId, "threadId"),
                AgentRuntimePersistenceSupport.requirePositive(beforeSequenceExclusive, "beforeSequenceExclusive"),
                AgentContracts.capCursorFetchLimit(limit)).reversed());
    }
}
