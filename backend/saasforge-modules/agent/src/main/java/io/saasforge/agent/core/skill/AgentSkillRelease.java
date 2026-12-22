package io.saasforge.agent.core.skill;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class AgentSkillRelease {

    private final Long id;
    private final MetadataOwner scope;
    private final Long definitionId;
    private final int releaseNo;
    private final AgentSkillReleaseStatus status;
    private final AgentSkillContent content;
    private final List<AgentSkillDependency> skillDependencies;
    private final List<AgentSkillCapabilityDependency> capabilityDependencies;
    private final String idempotencyKey;
    private final String requestHash;
    private final String contentHash;
    private final PrincipalType createdByType;
    private final Long createdById;
    private final Instant createdAt;
    private final PrincipalType publishedByType;
    private final Long publishedById;
    private final Instant publishedAt;
    private final PrincipalType retiredByType;
    private final Long retiredById;
    private final Instant retiredAt;
    private final long versionNo;

    private AgentSkillRelease(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            AgentSkillReleaseStatus status,
            AgentSkillContent content,
            List<AgentSkillDependency> skillDependencies,
            List<AgentSkillCapabilityDependency> capabilityDependencies,
            String idempotencyKey,
            String requestHash,
            String contentHash,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt,
            PrincipalType publishedByType,
            Long publishedById,
            Instant publishedAt,
            PrincipalType retiredByType,
            Long retiredById,
            Instant retiredAt,
            long versionNo
    ) {
        this.id = AgentContracts.requirePositiveId(id, "id");
        this.scope = io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
        this.definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
        this.releaseNo = AgentContracts.requirePositive(releaseNo, "releaseNo");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.content = Objects.requireNonNull(content, "content must not be null");
        this.skillDependencies = AgentContracts.copyList(skillDependencies, "skillDependencies");
        this.capabilityDependencies = AgentContracts.copyList(capabilityDependencies, "capabilityDependencies");
        this.idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        this.requestHash = AgentContracts.requireLowercaseHex64(requestHash, "requestHash");
        this.contentHash = AgentContracts.requireLowercaseHex64(contentHash, "contentHash");
        this.createdByType = Objects.requireNonNull(createdByType, "createdByType must not be null");
        this.createdById = AgentContracts.requirePositiveId(createdById, "createdById");
        this.createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        this.publishedByType = publishedByType;
        this.publishedById = publishedById;
        this.publishedAt = publishedAt;
        this.retiredByType = retiredByType;
        this.retiredById = retiredById;
        this.retiredAt = retiredAt;
        this.versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        validateStatusAuditFields();
    }

    public static AgentSkillRelease stage(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            AgentSkillContent content,
            List<AgentSkillDependency> skillDependencies,
            List<AgentSkillCapabilityDependency> capabilityDependencies,
            String idempotencyKey,
            String requestHash,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt
    ) {
        return new AgentSkillRelease(
                id,
                scope,
                definitionId,
                releaseNo,
                AgentSkillReleaseStatus.STAGED,
                content,
                skillDependencies,
                capabilityDependencies,
                idempotencyKey,
                requestHash,
                AgentSkillContentHasher.sha256Hex(content, skillDependencies, capabilityDependencies),
                createdByType,
                createdById,
                createdAt,
                null,
                null,
                null,
                null,
                null,
                null,
                0L
        );
    }

    public static AgentSkillRelease rehydrate(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            AgentSkillReleaseStatus status,
            AgentSkillContent content,
            List<AgentSkillDependency> skillDependencies,
            List<AgentSkillCapabilityDependency> capabilityDependencies,
            String idempotencyKey,
            String requestHash,
            String contentHash,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt,
            PrincipalType publishedByType,
            Long publishedById,
            Instant publishedAt,
            PrincipalType retiredByType,
            Long retiredById,
            Instant retiredAt,
            long versionNo
    ) {
        return new AgentSkillRelease(
                id,
                scope,
                definitionId,
                releaseNo,
                status,
                content,
                skillDependencies,
                capabilityDependencies,
                idempotencyKey,
                requestHash,
                contentHash,
                createdByType,
                createdById,
                createdAt,
                publishedByType,
                publishedById,
                publishedAt,
                retiredByType,
                retiredById,
                retiredAt,
                versionNo
        );
    }

    public AgentSkillRelease activate(PrincipalType actorType, Long actorId, Instant activatedAt) {
        if (status != AgentSkillReleaseStatus.STAGED) {
            throw new IllegalStateException("skill release must be STAGED before activation");
        }
        return copyWithStatus(
                AgentSkillReleaseStatus.ACTIVE,
                Objects.requireNonNull(actorType, "actorType must not be null"),
                AgentContracts.requirePositiveId(actorId, "actorId"),
                AgentContracts.requireInstant(activatedAt, "activatedAt"),
                null,
                null,
                null
        );
    }

    public AgentSkillRelease retire(PrincipalType actorType, Long actorId, Instant retiredAt) {
        if (status != AgentSkillReleaseStatus.ACTIVE) {
            throw new IllegalStateException("skill release must be ACTIVE before retirement");
        }
        return copyWithStatus(
                AgentSkillReleaseStatus.RETIRED,
                publishedByType,
                publishedById,
                publishedAt,
                Objects.requireNonNull(actorType, "actorType must not be null"),
                AgentContracts.requirePositiveId(actorId, "actorId"),
                AgentContracts.requireInstant(retiredAt, "retiredAt")
        );
    }

    private AgentSkillRelease copyWithStatus(
            AgentSkillReleaseStatus nextStatus,
            PrincipalType nextPublishedByType,
            Long nextPublishedById,
            Instant nextPublishedAt,
            PrincipalType nextRetiredByType,
            Long nextRetiredById,
            Instant nextRetiredAt
    ) {
        return new AgentSkillRelease(
                id,
                scope,
                definitionId,
                releaseNo,
                nextStatus,
                content,
                skillDependencies,
                capabilityDependencies,
                idempotencyKey,
                requestHash,
                contentHash,
                createdByType,
                createdById,
                createdAt,
                nextPublishedByType,
                nextPublishedById,
                nextPublishedAt,
                nextRetiredByType,
                nextRetiredById,
                nextRetiredAt,
                versionNo + 1L
        );
    }

    private void validateStatusAuditFields() {
        if ((status == AgentSkillReleaseStatus.STAGED || status == AgentSkillReleaseStatus.ABANDONED)
                && (publishedByType != null || publishedById != null || publishedAt != null
                || retiredByType != null || retiredById != null || retiredAt != null)) {
            throw new IllegalArgumentException(status + " release must not contain publish or retire audit fields");
        }
        if ((status == AgentSkillReleaseStatus.ACTIVE || status == AgentSkillReleaseStatus.RETIRED)
                && (publishedByType == null || publishedById == null || publishedAt == null)) {
            throw new IllegalArgumentException(status + " release requires published actor fields");
        }
        if (publishedById != null) {
            AgentContracts.requirePositiveId(publishedById, "publishedById");
        }
        if (retiredById != null) {
            AgentContracts.requirePositiveId(retiredById, "retiredById");
        }
        if (status == AgentSkillReleaseStatus.RETIRED
                && (retiredByType == null || retiredById == null || retiredAt == null)) {
            throw new IllegalArgumentException("RETIRED release requires retired actor fields");
        }
        if (notSetTogether(publishedByType, publishedById, publishedAt)) {
            throw new IllegalArgumentException("published actor fields must be set together");
        }
        if (notSetTogether(retiredByType, retiredById, retiredAt)) {
            throw new IllegalArgumentException("retired actor fields must be set together");
        }
    }

    private static boolean notSetTogether(Object first, Object second, Object third) {
        boolean hasAny = first != null || second != null || third != null;
        boolean hasAll = first != null && second != null && third != null;
        return hasAny && !hasAll;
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

    public AgentSkillReleaseStatus status() {
        return status;
    }

    public AgentSkillContent content() {
        return content;
    }

    public List<AgentSkillDependency> skillDependencies() {
        return skillDependencies;
    }

    public List<AgentSkillCapabilityDependency> capabilityDependencies() {
        return capabilityDependencies;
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

    public PrincipalType createdByType() {
        return createdByType;
    }

    public Long createdById() {
        return createdById;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public PrincipalType publishedByType() {
        return publishedByType;
    }

    public Long publishedById() {
        return publishedById;
    }

    public Instant publishedAt() {
        return publishedAt;
    }

    public PrincipalType retiredByType() {
        return retiredByType;
    }

    public Long retiredById() {
        return retiredById;
    }

    public Instant retiredAt() {
        return retiredAt;
    }

    public long versionNo() {
        return versionNo;
    }
}
