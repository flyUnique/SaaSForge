package io.saasforge.agent.core.definition;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class AgentRelease {

    private final Long id;
    private final MetadataOwner scope;
    private final Long definitionId;
    private final int releaseNo;
    private final AgentReleaseStatus status;
    private final AgentReleaseContent content;
    private final List<AgentReleaseCapabilityBinding> capabilityBindings;
    private final List<AgentReleaseSkillBinding> skillBindings;
    private final String idempotencyKey;
    private final String requestHash;
    private final String contentHash;
    private final Long createdBy;
    private final Instant createdAt;
    private final Long publishedBy;
    private final Instant publishedAt;
    private final Long retiredBy;
    private final Instant retiredAt;
    private final PrincipalType abandonedByType;
    private final Long abandonedById;
    private final Instant abandonedAt;
    private final String abandonmentReference;
    private final long versionNo;

    private AgentRelease(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            AgentReleaseStatus status,
            AgentReleaseContent content,
            List<AgentReleaseCapabilityBinding> capabilityBindings,
            List<AgentReleaseSkillBinding> skillBindings,
            String idempotencyKey,
            String requestHash,
            String contentHash,
            Long createdBy,
            Instant createdAt,
            Long publishedBy,
            Instant publishedAt,
            Long retiredBy,
            Instant retiredAt,
            PrincipalType abandonedByType,
            Long abandonedById,
            Instant abandonedAt,
            String abandonmentReference,
            long versionNo
    ) {
        this.id = AgentContracts.requirePositiveId(id, "id");
        this.scope = io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
        this.definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
        this.releaseNo = AgentContracts.requirePositive(releaseNo, "releaseNo");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.content = Objects.requireNonNull(content, "content must not be null");
        this.capabilityBindings = AgentContracts.copyList(capabilityBindings, "capabilityBindings");
        this.skillBindings = AgentContracts.copyList(skillBindings, "skillBindings");
        this.idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        this.requestHash = AgentContracts.requireNonBlank(requestHash, "requestHash");
        this.contentHash = AgentContracts.requireNonBlank(contentHash, "contentHash");
        this.createdBy = AgentContracts.requirePositiveId(createdBy, "createdBy");
        this.createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        this.publishedBy = publishedBy == null ? null : AgentContracts.requirePositiveId(publishedBy, "publishedBy");
        this.publishedAt = publishedAt == null ? null : AgentContracts.requireInstant(publishedAt, "publishedAt");
        this.retiredBy = retiredBy == null ? null : AgentContracts.requirePositiveId(retiredBy, "retiredBy");
        this.retiredAt = retiredAt == null ? null : AgentContracts.requireInstant(retiredAt, "retiredAt");
        this.abandonedByType = abandonedByType;
        this.abandonedById = abandonedById == null ? null : AgentContracts.requirePositiveId(abandonedById, "abandonedById");
        this.abandonedAt = abandonedAt == null ? null : AgentContracts.requireInstant(abandonedAt, "abandonedAt");
        this.abandonmentReference = abandonmentReference == null
                ? null
                : AgentContracts.requireNonBlank(abandonmentReference, "abandonmentReference");
        this.versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        validateStatusAuditFields();
    }

    public static AgentRelease stage(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            AgentReleaseContent content,
            List<AgentReleaseCapabilityBinding> capabilityBindings,
            String idempotencyKey,
            String requestHash,
            Long createdBy,
            Instant createdAt
    ) {
        return stage(
                id,
                scope,
                definitionId,
                releaseNo,
                content,
                capabilityBindings,
                List.of(),
                idempotencyKey,
                requestHash,
                createdBy,
                createdAt
        );
    }

    public static AgentRelease stage(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            AgentReleaseContent content,
            List<AgentReleaseCapabilityBinding> capabilityBindings,
            List<AgentReleaseSkillBinding> skillBindings,
            String idempotencyKey,
            String requestHash,
            Long createdBy,
            Instant createdAt
    ) {
        return new AgentRelease(
                id,
                scope,
                definitionId,
                releaseNo,
                AgentReleaseStatus.STAGED,
                content,
                capabilityBindings,
                skillBindings,
                idempotencyKey,
                requestHash,
                AgentReleaseContentHasher.sha256Hex(content, capabilityBindings, skillBindings),
                createdBy,
                createdAt,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0L
        );
    }

    public static AgentRelease rehydrate(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            AgentReleaseStatus status,
            AgentReleaseContent content,
            List<AgentReleaseCapabilityBinding> capabilityBindings,
            String idempotencyKey,
            String requestHash,
            String contentHash,
            Long createdBy,
            Instant createdAt,
            Long publishedBy,
            Instant publishedAt,
            Long retiredBy,
            Instant retiredAt,
            long versionNo
    ) {
        return rehydrate(
                id,
                scope,
                definitionId,
                releaseNo,
                status,
                content,
                capabilityBindings,
                List.of(),
                idempotencyKey,
                requestHash,
                contentHash,
                createdBy,
                createdAt,
                publishedBy,
                publishedAt,
                retiredBy,
                retiredAt,
                null,
                null,
                null,
                null,
                versionNo
        );
    }

    public static AgentRelease rehydrate(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            AgentReleaseStatus status,
            AgentReleaseContent content,
            List<AgentReleaseCapabilityBinding> capabilityBindings,
            List<AgentReleaseSkillBinding> skillBindings,
            String idempotencyKey,
            String requestHash,
            String contentHash,
            Long createdBy,
            Instant createdAt,
            Long publishedBy,
            Instant publishedAt,
            Long retiredBy,
            Instant retiredAt,
            PrincipalType abandonedByType,
            Long abandonedById,
            Instant abandonedAt,
            String abandonmentReference,
            long versionNo
    ) {
        return new AgentRelease(
                id,
                scope,
                definitionId,
                releaseNo,
                status,
                content,
                capabilityBindings,
                skillBindings,
                idempotencyKey,
                requestHash,
                contentHash,
                createdBy,
                createdAt,
                publishedBy,
                publishedAt,
                retiredBy,
                retiredAt,
                abandonedByType,
                abandonedById,
                abandonedAt,
                abandonmentReference,
                versionNo
        );
    }

    public static AgentRelease rehydrate(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            AgentReleaseStatus status,
            AgentReleaseContent content,
            List<AgentReleaseCapabilityBinding> capabilityBindings,
            List<AgentReleaseSkillBinding> skillBindings,
            String idempotencyKey,
            String requestHash,
            String contentHash,
            Long createdBy,
            Instant createdAt,
            Long publishedBy,
            Instant publishedAt,
            Long retiredBy,
            Instant retiredAt,
            long versionNo
    ) {
        return new AgentRelease(
                id,
                scope,
                definitionId,
                releaseNo,
                status,
                content,
                capabilityBindings,
                skillBindings,
                idempotencyKey,
                requestHash,
                contentHash,
                createdBy,
                createdAt,
                publishedBy,
                publishedAt,
                retiredBy,
                retiredAt,
                null,
                null,
                null,
                null,
                versionNo
        );
    }

    public AgentRelease activate(Long actorId, Instant activatedAt) {
        if (status != AgentReleaseStatus.STAGED) {
            throw new IllegalStateException("agent release must be STAGED before activation");
        }
        return copyWithStatus(
                AgentReleaseStatus.ACTIVE,
                AgentContracts.requirePositiveId(actorId, "actorId"),
                AgentContracts.requireInstant(activatedAt, "activatedAt"),
                null,
                null
        );
    }

    public AgentRelease retire(Long actorId, Instant retiredAt) {
        if (status != AgentReleaseStatus.ACTIVE) {
            throw new IllegalStateException("agent release must be ACTIVE before retirement");
        }
        return copyWithStatus(
                AgentReleaseStatus.RETIRED,
                publishedBy,
                publishedAt,
                AgentContracts.requirePositiveId(actorId, "actorId"),
                AgentContracts.requireInstant(retiredAt, "retiredAt")
        );
    }

    public AgentRelease abandon(
            PrincipalType actorType,
            Long actorId,
            Instant abandonedAt,
            String abandonmentReference
    ) {
        if (status != AgentReleaseStatus.STAGED) {
            throw new IllegalStateException("agent release must be STAGED before abandonment");
        }
        PrincipalType requiredActorType = Objects.requireNonNull(actorType, "actorType must not be null");
        if (requiredActorType != PrincipalType.SYS_USER && requiredActorType != PrincipalType.SYSTEM) {
            throw new IllegalArgumentException("abandonment actorType must be SYS_USER or SYSTEM");
        }
        if (requiredActorType != PrincipalType.SYSTEM && actorId == null) {
            throw new IllegalArgumentException("non-SYSTEM abandonment requires actorId");
        }
        return new AgentRelease(
                id,
                scope,
                definitionId,
                releaseNo,
                AgentReleaseStatus.ABANDONED,
                content,
                capabilityBindings,
                skillBindings,
                idempotencyKey,
                requestHash,
                contentHash,
                createdBy,
                createdAt,
                null,
                null,
                null,
                null,
                requiredActorType,
                actorId,
                AgentContracts.requireInstant(abandonedAt, "abandonedAt"),
                AgentContracts.requireNonBlank(abandonmentReference, "abandonmentReference"),
                versionNo + 1L
        );
    }

    private AgentRelease copyWithStatus(
            AgentReleaseStatus nextStatus,
            Long nextPublishedBy,
            Instant nextPublishedAt,
            Long nextRetiredBy,
            Instant nextRetiredAt
    ) {
        return new AgentRelease(
                id,
                scope,
                definitionId,
                releaseNo,
                nextStatus,
                content,
                capabilityBindings,
                skillBindings,
                idempotencyKey,
                requestHash,
                contentHash,
                createdBy,
                createdAt,
                nextPublishedBy,
                nextPublishedAt,
                nextRetiredBy,
                nextRetiredAt,
                null,
                null,
                null,
                null,
                versionNo + 1L
        );
    }

    private void validateStatusAuditFields() {
        boolean hasAbandonment = abandonedByType != null || abandonedById != null
                || abandonedAt != null || abandonmentReference != null;
        if (status == AgentReleaseStatus.STAGED
                && (publishedBy != null || publishedAt != null || retiredBy != null || retiredAt != null || hasAbandonment)) {
            throw new IllegalArgumentException("STAGED release must not contain publish or retire audit fields");
        }
        if ((status == AgentReleaseStatus.ACTIVE || status == AgentReleaseStatus.RETIRED)
                && (publishedBy == null || publishedAt == null)) {
            throw new IllegalArgumentException(status + " release requires publishedBy and publishedAt");
        }
        if (status == AgentReleaseStatus.RETIRED && (retiredBy == null || retiredAt == null)) {
            throw new IllegalArgumentException("RETIRED release requires retiredBy and retiredAt");
        }
        if ((status == AgentReleaseStatus.ACTIVE || status == AgentReleaseStatus.RETIRED) && hasAbandonment) {
            throw new IllegalArgumentException(status + " release must not contain abandonment fields");
        }
        if (status == AgentReleaseStatus.ABANDONED) {
            if (publishedBy != null || publishedAt != null || retiredBy != null || retiredAt != null) {
                throw new IllegalArgumentException("ABANDONED release must never have been published");
            }
            if (abandonedByType == null || abandonedAt == null || abandonmentReference == null) {
                throw new IllegalArgumentException("ABANDONED release requires abandonment facts");
            }
            if (abandonedByType != PrincipalType.SYS_USER && abandonedByType != PrincipalType.SYSTEM) {
                throw new IllegalArgumentException("ABANDONED release actor must be SYS_USER or SYSTEM");
            }
            if (abandonedByType != PrincipalType.SYSTEM && abandonedById == null) {
                throw new IllegalArgumentException("ABANDONED release non-SYSTEM actor requires an id");
            }
        }
    }

    public Long id() {
        return id;
    }

    public MetadataOwner scope() {
        return scope;
    }

    public Long definitionId() {
        return definitionId;
    }

    public int releaseNo() {
        return releaseNo;
    }

    public AgentReleaseStatus status() {
        return status;
    }

    public AgentReleaseContent content() {
        return content;
    }

    public List<AgentReleaseCapabilityBinding> capabilityBindings() {
        return capabilityBindings;
    }

    public List<AgentReleaseSkillBinding> skillBindings() {
        return skillBindings;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public String requestHash() {
        return requestHash;
    }

    public String contentHash() {
        return contentHash;
    }

    public Long createdBy() {
        return createdBy;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Long publishedBy() {
        return publishedBy;
    }

    public Instant publishedAt() {
        return publishedAt;
    }

    public Long retiredBy() {
        return retiredBy;
    }

    public Instant retiredAt() {
        return retiredAt;
    }

    public PrincipalType abandonedByType() {
        return abandonedByType;
    }

    public Long abandonedById() {
        return abandonedById;
    }

    public Instant abandonedAt() {
        return abandonedAt;
    }

    public String abandonmentReference() {
        return abandonmentReference;
    }

    public long versionNo() {
        return versionNo;
    }
}
