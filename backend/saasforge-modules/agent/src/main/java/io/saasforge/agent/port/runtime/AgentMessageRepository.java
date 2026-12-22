package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface AgentMessageRepository {

    void insert(AgentMessage message);

    Optional<AgentMessage> findById(AgentRuntimeScope scope, Long messageId);

    Optional<Summary> findSummaryById(AgentRuntimeScope scope, Long threadId, Long messageId);

    /** Read only the bodies selected by an authorized page, rechecking redaction and expiry. */
    Map<Long, AgentStoredPayload> findAvailableContents(
            AgentRuntimeScope scope, Long threadId, List<Long> messageIds, Instant now, boolean includeAssistant);

    /** Only this session owner's non-redacted inputs, without their bodies. */
    List<InputSource> findInputSources(AgentSessionKey key, List<Long> messageIds);

    record InputSource(Long messageId, String digest, Instant retentionExpiresAt) {}

    /** The most recent matching rows in ascending sequence order, without bodies or digests. */
    List<Summary> findRecentSummariesBefore(
            AgentRuntimeScope scope, Long threadId, long beforeSequenceExclusive, int limit);

    record Summary(
            Long id, Long threadId, Long runId, int messageSequence,
            AgentMessageRole role, AgentDataClassification dataClassification, String safeSummary,
            Instant retentionExpiresAt, Instant redactedAt, PrincipalType createdByType,
            Long createdById, Instant createdAt) {

        public static Summary from(AgentMessage message) {
            return new Summary(
                    message.id(), message.threadId(), message.runId(), message.messageSequence(),
                    message.role(), message.dataClassification(), message.safeSummary(),
                    message.retentionExpiresAt(), message.redactedAt(), message.createdByType(),
                    message.createdById(), message.createdAt());
        }

        public boolean contentAvailableAt(Instant now) {
            return redactedAt == null && retentionExpiresAt.isAfter(now);
        }
    }
}
