package io.saasforge.agent.core.definition;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public final class AgentDraft {

    private final Long id;
    private final MetadataOwner scope;
    private final Long definitionId;
    private final Long baseReleaseId;
    private final AgentDraftContent content;
    private final Long materializedReleaseId;
    private final Long materializedDraftVersionNo;
    private final String materializedContentHash;
    private final String lastMutationId;
    private final String lastMutationRequestHash;
    private final Long createdBy;
    private final Long updatedBy;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final long versionNo;

    private AgentDraft(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            Long baseReleaseId,
            AgentDraftContent content,
            Long materializedReleaseId,
            Long materializedDraftVersionNo,
            String materializedContentHash,
            String lastMutationId,
            String lastMutationRequestHash,
            Long createdBy,
            Long updatedBy,
            Instant createdAt,
            Instant updatedAt,
            long versionNo
    ) {
        this.id = AgentContracts.requirePositiveId(id, "id");
        this.scope = io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
        this.definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
        this.baseReleaseId = baseReleaseId == null ? null : AgentContracts.requirePositiveId(baseReleaseId, "baseReleaseId");
        this.content = Objects.requireNonNull(content, "content must not be null");
        this.materializedReleaseId = materializedReleaseId == null
                ? null
                : AgentContracts.requirePositiveId(materializedReleaseId, "materializedReleaseId");
        this.materializedDraftVersionNo = materializedDraftVersionNo == null
                ? null
                : AgentContracts.requireNonNegative(materializedDraftVersionNo, "materializedDraftVersionNo");
        this.materializedContentHash = materializedContentHash == null
                ? null
                : AgentContracts.requireLowercaseHex64(materializedContentHash, "materializedContentHash");
        this.lastMutationId = lastMutationId == null
                ? null
                : AgentContracts.requireNonBlank(lastMutationId, "lastMutationId");
        this.lastMutationRequestHash = lastMutationRequestHash == null
                ? null
                : AgentContracts.requireLowercaseHex64(lastMutationRequestHash, "lastMutationRequestHash");
        this.createdBy = AgentContracts.requirePositiveId(createdBy, "createdBy");
        this.updatedBy = AgentContracts.requirePositiveId(updatedBy, "updatedBy");
        this.createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        this.updatedAt = AgentContracts.requireInstant(updatedAt, "updatedAt");
        this.versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        requirePaired(materializedReleaseId, materializedDraftVersionNo, materializedContentHash, "materialization");
        requirePaired(lastMutationId, lastMutationRequestHash, "last mutation");
        if (this.materializedDraftVersionNo != null && this.materializedDraftVersionNo > this.versionNo) {
            throw new IllegalArgumentException("materialized draft version must not exceed current draft version");
        }
        if (updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("updatedAt must not be before createdAt");
        }
    }

    public static AgentDraft create(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            Long baseReleaseId,
            AgentDraftContent content,
            Long actorId,
            Instant now
    ) {
        return create(id, scope, definitionId, baseReleaseId, content, actorId, now, 0L);
    }

    public static AgentDraft create(Long id, MetadataOwner scope, Long definitionId, Long baseReleaseId,
            AgentDraftContent content, Long actorId, Instant now, long emptyVersion) {
        return new AgentDraft(
                id,
                scope,
                definitionId,
                baseReleaseId,
                content,
                null,
                null,
                null,
                null,
                null,
                actorId,
                actorId,
                now,
                now,
                emptyVersion
        );
    }

    public static AgentDraft rehydrate(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            Long baseReleaseId,
            AgentDraftContent content,
            Long materializedReleaseId,
            Long materializedDraftVersionNo,
            String materializedContentHash,
            String lastMutationId,
            String lastMutationRequestHash,
            Long createdBy,
            Long updatedBy,
            Instant createdAt,
            Instant updatedAt,
            long versionNo
    ) {
        return new AgentDraft(
                id,
                scope,
                definitionId,
                baseReleaseId,
                content,
                materializedReleaseId,
                materializedDraftVersionNo,
                materializedContentHash,
                lastMutationId,
                lastMutationRequestHash,
                createdBy,
                updatedBy,
                createdAt,
                updatedAt,
                versionNo
        );
    }

    public AgentDraft update(
            AgentDraftContent nextContent,
            String mutationId,
            String requestHash,
            Long actorId,
            Instant now
    ) {
        return new AgentDraft(
                id,
                scope,
                definitionId,
                baseReleaseId,
                nextContent,
                null,
                null,
                null,
                mutationId,
                requestHash,
                createdBy,
                actorId,
                createdAt,
                now,
                versionNo + 1L
        );
    }

    public AgentDraft reset(
            Long nextBaseReleaseId,
            AgentDraftContent nextContent,
            String mutationId,
            String requestHash,
            Long actorId,
            Instant now
    ) {
        return new AgentDraft(
                id,
                scope,
                definitionId,
                AgentContracts.requirePositiveId(nextBaseReleaseId, "nextBaseReleaseId"),
                nextContent,
                null,
                null,
                null,
                mutationId,
                requestHash,
                createdBy,
                actorId,
                createdAt,
                now,
                versionNo + 1L
        );
    }

    public AgentDraft markMaterialized(Long releaseId, long draftVersionNo, String contentHash, Instant now) {
        if (draftVersionNo != versionNo) {
            throw new IllegalArgumentException("materialization must describe the current draft version");
        }
        return new AgentDraft(
                id,
                scope,
                definitionId,
                baseReleaseId,
                content,
                releaseId,
                draftVersionNo,
                contentHash,
                lastMutationId,
                lastMutationRequestHash,
                createdBy,
                updatedBy,
                createdAt,
                now,
                versionNo
        );
    }

    public boolean replayOf(String mutationId, String requestHash) {
        return Objects.equals(lastMutationId, mutationId)
                && Objects.equals(lastMutationRequestHash, requestHash);
    }

    public void requireReplayCompatible(String mutationId, String requestHash) {
        if (Objects.equals(lastMutationId, mutationId)
                && !Objects.equals(lastMutationRequestHash, requestHash)) {
            throw new IllegalStateException("AGENT_DRAFT_IDEMPOTENCY_CONFLICT");
        }
    }

    private static void requirePaired(Object first, Object second, String name) {
        if ((first == null) != (second == null)) {
            throw new IllegalArgumentException(name + " fields must be both null or both populated");
        }
    }

    private static void requirePaired(Object first, Object second, Object third, String name) {
        boolean allNull = first == null && second == null && third == null;
        boolean allPresent = first != null && second != null && third != null;
        if (!allNull && !allPresent) {
            throw new IllegalArgumentException(name + " fields must be all null or all populated");
        }
    }

    public Long id() { return id; }
    public MetadataOwner scope() { return scope; }
    public Long definitionId() { return definitionId; }
    public Long baseReleaseId() { return baseReleaseId; }
    public AgentDraftContent content() { return content; }
    public Long materializedReleaseId() { return materializedReleaseId; }
    public Long materializedDraftVersionNo() { return materializedDraftVersionNo; }
    public String materializedContentHash() { return materializedContentHash; }
    public String lastMutationId() { return lastMutationId; }
    public String lastMutationRequestHash() { return lastMutationRequestHash; }
    public Long createdBy() { return createdBy; }
    public Long updatedBy() { return updatedBy; }
    public Instant createdAt() { return createdAt; }
    public Instant updatedAt() { return updatedAt; }
    public long versionNo() { return versionNo; }
}
