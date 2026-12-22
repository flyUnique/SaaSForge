package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.scope.AgentMetadataOwners;
import io.saasforge.agent.core.skill.AgentSkillAction;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Optional;

/** Immutable management facts. Receipt reads deliberately exclude the reason and impact snapshot. */
public interface AgentSkillLifecycleRepository {

    record Key(MetadataOwner owner, Long operationTenantId, Long actorId, String idempotencyKey) {
        public Key {
            AgentMetadataOwners.require(owner);
            AgentContracts.requirePositiveId(operationTenantId, "operationTenantId");
            AgentContracts.requirePositiveId(actorId, "actorId");
            AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
            if (owner.tenantId() != null && !owner.tenantId().equals(operationTenantId)) {
                throw new IllegalArgumentException("skill operation tenant mismatch");
            }
        }
    }

    record Receipt(Long operationId, AgentSkillAction action, Long definitionId, Long releaseId,
                   long versionNo, String requestHash, Instant occurredAt) {
    }

    record Fact(Key key, Receipt receipt, PrincipalType actorType, String skillCode,
                long expectedVersionNo, String reason, String traceId, String impactJson) {
    }

    void lockRequest(Key key);

    Optional<Receipt> find(Key key);

    void append(Fact fact);

    boolean abandonStaged(AgentSkillRelease release, Instant occurredAt);

    boolean deleteEmptyDefinition(AgentSkillDefinition definition, long expectedVersionNo);
}
