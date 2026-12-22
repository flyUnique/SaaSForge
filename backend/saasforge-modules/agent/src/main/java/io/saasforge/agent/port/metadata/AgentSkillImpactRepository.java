package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.scope.AgentMetadataOwners;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;

import java.util.List;
import java.util.Optional;

/** The page and the write-side evidence use the same exact, reverse dependency graph. */
public interface AgentSkillImpactRepository {
    record Target(MetadataOwner owner, Long definitionId, Long releaseId, boolean abandonment) {
        public Target {
            AgentMetadataOwners.require(owner);
            AgentContracts.requirePositiveId(definitionId, "definitionId");
            AgentContracts.requirePositiveId(releaseId, "releaseId");
        }
    }

    record Visibility(Long tenantId, PrincipalType actorType, Long actorId,
            boolean definitions, boolean policies, boolean runs, boolean approvals, boolean installations) {
    }

    enum Kind {
        AGENT_SKILL_RELEASE, AGENT_RELEASE, AGENT_ALIAS, AGENT_DRAFT, AGENT_POLICY,
        AGENT_RUN, AGENT_APPROVAL, AGENT_TOOL_CALL, AGENT_SESSION, METADATA_INSTALLATION
    }

    record Reference(Kind resourceType, String metadataScope, String resourceCode, Long versionId,
            String status, int depth, boolean blocking, boolean inFlight) {
    }

    record Page(AgentSkillReleaseStatus status, long versionNo, boolean blocked, boolean hiddenBlockers,
            long total, long blockingTotal, long inFlightTotal, List<Reference> references) {
        public Page {
            references = List.copyOf(references);
        }
    }

    /** Never return this projection from an HTTP endpoint, including idempotent replay or history. */
    record Evidence(boolean blocked, String impactJson) {
    }

    Optional<Page> page(Target target, Visibility visibility, long offset, int limit);

    Optional<Evidence> evidence(Target target, boolean captureBlocked);
}
