package io.saasforge.agent.support;

import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.port.runtime.AgentMessageRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

public final class InMemoryMessageRepository implements AgentMessageRepository {
    private final Map<Long, AgentMessage> rows = new HashMap<>();
    private final List<List<Long>> requestedContents = new ArrayList<>();
    private int insertCalls;
    private boolean failInsert;

    public Map<Long, AgentMessage> rows() {
        return Map.copyOf(rows);
    }

    public List<List<Long>> requestedContents() {
        return List.copyOf(requestedContents);
    }

    public int insertCalls() {
        return insertCalls;
    }

    public void failInsert() {
        failInsert = true;
    }

    @Override
    public void insert(AgentMessage message) {
        insertCalls++;
        if (failInsert) throw new IllegalStateException("message insert failed");
        if (rows.putIfAbsent(message.id(), message) != null) {
            throw new IllegalStateException("duplicate message insert");
        }
    }

    @Override
    public Optional<AgentMessage> findById(AgentRuntimeScope scope, Long messageId) {
        return Optional.ofNullable(rows.get(messageId)).filter(message -> message.scope().equals(scope));
    }

    @Override
    public Optional<Summary> findSummaryById(AgentRuntimeScope scope, Long threadId, Long messageId) {
        return Optional.ofNullable(rows.get(messageId))
                .filter(message -> message.scope().equals(scope) && message.threadId().equals(threadId))
                .map(Summary::from);
    }

    @Override
    public List<Summary> findRecentSummariesBefore(
            AgentRuntimeScope scope, Long threadId, long beforeSequenceExclusive, int limit) {
        return rows.values().stream()
                .filter(row -> row.scope().equals(scope) && row.threadId().equals(threadId))
                .filter(row -> row.messageSequence() < beforeSequenceExclusive)
                .sorted(Comparator.comparingInt(AgentMessage::messageSequence).reversed())
                .limit(limit)
                .map(Summary::from)
                .toList()
                .reversed();
    }

    @Override
    public Map<Long, AgentStoredPayload> findAvailableContents(
            AgentRuntimeScope scope, Long threadId, List<Long> messageIds, Instant now, boolean includeAssistant) {
        requestedContents.add(List.copyOf(messageIds));
        return messageIds.stream().distinct()
                .flatMap(id -> findById(scope, id).stream())
                .filter(row -> row.threadId().equals(threadId))
                .filter(row -> row.role() == AgentMessageRole.USER || includeAssistant)
                .filter(row -> Summary.from(row).contentAvailableAt(now))
                .collect(Collectors.toUnmodifiableMap(AgentMessage::id, AgentMessage::storedContent));
    }

    @Override
    public List<InputSource> findInputSources(AgentSessionKey key, List<Long> messageIds) {
        return messageIds.stream().distinct()
                .flatMap(id -> findById(key.scope(), id).stream())
                .filter(row -> row.threadId().equals(key.threadId()) && row.role() == AgentMessageRole.USER)
                .filter(row -> row.createdByType() == key.principalType() && key.principalId().equals(row.createdById()))
                .filter(row -> row.redactedAt() == null)
                .map(row -> new InputSource(row.id(), row.contentFingerprint().digest(), row.retentionExpiresAt()))
                .toList();
    }
}
