package io.saasforge.agent.core.policy;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public record AgentPolicy(
        Long id,
        MetadataOwner scope,
        AgentPolicyTarget target,
        String policyCode,
        int policyVersion,
        AgentPolicyContent content,
        String contentHash,
        AgentPolicyStatus status,
        Long createdBy,
        Instant createdAt,
        Long activatedBy,
        Instant activatedAt,
        Long retiredBy,
        Instant retiredAt,
        long versionNo
) {
    public AgentPolicy {
        id = AgentContracts.requirePositiveId(id, "id");
        scope = io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
        Objects.requireNonNull(target, "target must not be null");
        policyCode = AgentContracts.requireNonBlank(policyCode, "policyCode");
        policyVersion = AgentContracts.requirePositive(policyVersion, "policyVersion");
        Objects.requireNonNull(content, "content must not be null");
        contentHash = AgentContracts.requireLowercaseHex64(contentHash, "contentHash");
        Objects.requireNonNull(status, "status must not be null");
        createdBy = AgentContracts.requirePositiveId(createdBy, "createdBy");
        createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        if (activatedBy != null) {
            activatedBy = AgentContracts.requirePositiveId(activatedBy, "activatedBy");
        }
        if (activatedAt != null) {
            activatedAt = AgentContracts.requireInstant(activatedAt, "activatedAt");
        }
        if (retiredBy != null) {
            retiredBy = AgentContracts.requirePositiveId(retiredBy, "retiredBy");
        }
        if (retiredAt != null) {
            retiredAt = AgentContracts.requireInstant(retiredAt, "retiredAt");
        }
        versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        validateStatusAuditFields(status, activatedBy, activatedAt, retiredBy, retiredAt);
    }

    private static void validateStatusAuditFields(
            AgentPolicyStatus status,
            Long activatedBy,
            Instant activatedAt,
            Long retiredBy,
            Instant retiredAt
    ) {
        if (activatedBy == null || activatedAt == null) {
            throw new IllegalArgumentException(status + " policy requires activatedBy and activatedAt");
        }
        if (status == AgentPolicyStatus.ACTIVE && (retiredBy != null || retiredAt != null)) {
            throw new IllegalArgumentException("ACTIVE policy cannot contain retirement facts");
        }
        if (status == AgentPolicyStatus.RETIRED && (retiredBy == null || retiredAt == null)) {
            throw new IllegalArgumentException("RETIRED policy requires retiredBy and retiredAt");
        }
    }

    public AgentPolicy retire(Long actorId, Instant occurredAt) {
        if (status != AgentPolicyStatus.ACTIVE) {
            throw new IllegalStateException("Only an active policy can be retired");
        }
        return new AgentPolicy(id, scope, target, policyCode, policyVersion, content, contentHash,
                AgentPolicyStatus.RETIRED, createdBy, createdAt, activatedBy, activatedAt,
                actorId, occurredAt, Math.incrementExact(versionNo));
    }
}
