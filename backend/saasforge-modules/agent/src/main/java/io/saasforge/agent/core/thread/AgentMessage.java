package io.saasforge.agent.core.thread;

import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

public final class AgentMessage {

    private final Long id;
    private final AgentRuntimeScope scope;
    private final Long threadId;
    private final Long runId;
    private final int messageSequence;
    private final AgentMessageRole role;
    private final AgentDataClassification dataClassification;
    private final AgentStoredPayload storedContent;
    private final AgentPayloadDigest contentFingerprint;
    private final String safeSummary;
    private final Instant retentionExpiresAt;
    private final Instant redactedAt;
    private final PrincipalType createdByType;
    private final Long createdById;
    private final Instant createdAt;

    private AgentMessage(
            Long id,
            AgentRuntimeScope scope,
            Long threadId,
            Long runId,
            int messageSequence,
            AgentMessageRole role,
            AgentDataClassification dataClassification,
            AgentStoredPayload storedContent,
            AgentPayloadDigest contentFingerprint,
            String safeSummary,
            Instant retentionExpiresAt,
            Instant redactedAt,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt) {
        this.id = AgentContracts.requirePositiveId(id, "id");
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        this.threadId = AgentContracts.requirePositiveId(threadId, "threadId");
        this.runId = runId == null ? null : AgentContracts.requirePositiveId(runId, "runId");
        this.messageSequence = AgentContracts.requirePositive(messageSequence, "messageSequence");
        this.role = Objects.requireNonNull(role, "role must not be null");
        this.dataClassification =
                Objects.requireNonNull(dataClassification, "dataClassification must not be null");
        this.storedContent =
                Objects.requireNonNull(storedContent, "storedContent must not be null");
        this.contentFingerprint =
                Objects.requireNonNull(contentFingerprint, "contentFingerprint must not be null");
        this.safeSummary = AgentContracts.requireNonBlank(safeSummary, "safeSummary");
        this.retentionExpiresAt =
                AgentContracts.requireInstant(retentionExpiresAt, "retentionExpiresAt");
        this.redactedAt =
                redactedAt == null ? null : AgentContracts.requireInstant(redactedAt, "redactedAt");
        this.createdByType =
                Objects.requireNonNull(createdByType, "createdByType must not be null");
        this.createdById = requireCreatorId(createdByType, role, runId, createdById);
        this.createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
    }

    public static Long requireCreatorId(
            PrincipalType type, AgentMessageRole role, Long runId, Long id) {
        if (type == PrincipalType.SYSTEM
                && role == AgentMessageRole.ASSISTANT
                && runId != null
                && id == null) {
            AgentContracts.requirePositiveId(runId, "runId");
            return null;
        }
        return AgentContracts.requirePositiveId(id, "createdById");
    }

    public static AgentMessage create(
            Long id,
            AgentRuntimeScope scope,
            Long threadId,
            Long runId,
            int messageSequence,
            AgentMessageRole role,
            AgentDataClassification dataClassification,
            AgentStoredPayload storedContent,
            AgentPayloadDigest contentFingerprint,
            String safeSummary,
            Instant retentionExpiresAt,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt) {
        return new AgentMessage(
                id,
                scope,
                threadId,
                runId,
                messageSequence,
                role,
                dataClassification,
                storedContent,
                contentFingerprint,
                safeSummary,
                retentionExpiresAt,
                storedContent.redactedAt(),
                createdByType,
                createdById,
                createdAt);
    }

    public AgentMessage redactStoredContent(Instant redactedAt) {
        if (this.redactedAt != null) {
            return this;
        }
        Instant effectiveRedactedAt = AgentContracts.requireInstant(redactedAt, "redactedAt");
        if (effectiveRedactedAt.isBefore(retentionExpiresAt)) {
            throw new IllegalStateException("message content retention has not expired");
        }
        return new AgentMessage(
                id,
                scope,
                threadId,
                runId,
                messageSequence,
                role,
                dataClassification,
                AgentStoredPayload.redacted(contentFingerprint.digest(),
                        effectiveRedactedAt),
                contentFingerprint,
                safeSummary,
                retentionExpiresAt,
                effectiveRedactedAt,
                createdByType,
                createdById,
                createdAt);
    }

    public Long id() {
        return id;
    }

    public AgentRuntimeScope scope() {
        return scope;
    }

    public Long threadId() {
        return threadId;
    }

    public Long runId() {
        return runId;
    }

    public int messageSequence() {
        return messageSequence;
    }

    public AgentMessageRole role() {
        return role;
    }

    public AgentDataClassification dataClassification() {
        return dataClassification;
    }

    public AgentStoredPayload storedContent() {
        return storedContent;
    }

    public AgentPayloadDigest contentFingerprint() {
        return contentFingerprint;
    }

    public String safeSummary() {
        return safeSummary;
    }

    public Instant retentionExpiresAt() {
        return retentionExpiresAt;
    }

    public Instant redactedAt() {
        return redactedAt;
    }

    public PrincipalType createdByType() {
        return createdByType;
    }

    public Long createdById() {
        return createdById;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
