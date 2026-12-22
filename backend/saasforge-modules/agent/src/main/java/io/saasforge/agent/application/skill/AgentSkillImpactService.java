package io.saasforge.agent.application.skill;

import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.agent.core.scope.AgentMetadataOwners;
import io.saasforge.agent.core.skill.AgentSkillAction;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Reference;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Target;
import io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Visibility;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;

public final class AgentSkillImpactService {
    public enum Mode {
        ABANDON(AgentSkillAction.ABANDON),
        ORDINARY(AgentSkillAction.RETIRE),
        SECURITY(AgentSkillAction.SECURITY_RETIRE);

        private final String permission;

        Mode(AgentSkillAction action) {
            this.permission = action.permission();
        }
    }

    public record Preview(Long definitionId, Long releaseId, String metadataScope, long versionNo,
            AgentSkillReleaseStatus status, boolean canRetire, boolean canAbandon, boolean hasOtherBlockers,
            int pageNo, int pageSize, long total, long blockingTotal, long inFlightTotal,
            boolean hasNext, List<Reference> references) {
        public Preview {
            references = List.copyOf(references);
        }
    }

    public record Snapshot(boolean blocked, String impactJson) {
    }

    private final AgentSkillImpactRepository repository;
    private final AuthorizationPort authorization;

    public AgentSkillImpactService(AgentSkillImpactRepository repository, AuthorizationPort authorization) {
        this.repository = Objects.requireNonNull(repository);
        this.authorization = Objects.requireNonNull(authorization);
    }

    public Preview preview(SecurityContext context, MetadataScope scope, Long definitionId, Long releaseId,
            Mode mode, int pageNo, int pageSize) {
        AgentCallerContexts.requireDirectoryOperator(context);
        AgentMetadataOwners.requireScope(scope);
        if (!read(context, "agent:skill") || !allowed(context, mode.permission, "agent:skill")) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "AUTH_FORBIDDEN", "skill impact access denied");
        }
        if (scope == MetadataScope.APP) AgentDefinitionService.requirePlatformAdministrator(context);
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("skill impact requires a positive page and size between 1 and 100");
        }
        var owner = scope == MetadataScope.APP ? MetadataOwner.app(context.appId())
                : MetadataOwner.tenant(context.appId(), context.tenantId());
        var target = new Target(owner, definitionId, releaseId, mode == Mode.ABANDON);
        // Descendants require the whole visible path. In particular, an approval cannot reveal a hidden run.
        boolean definitions = read(context, "agent:definition");
        boolean runs = definitions && read(context, "agent:run");
        var visibility = new Visibility(context.tenantId(), context.actor().actorType(), context.actor().actorId(),
                definitions, definitions && read(context, "agent:policy"), runs, runs && read(context, "agent:approval"),
                read(context, "metadata-release:installation"));
        long offset = (pageNo - 1L) * pageSize;
        var page = repository.page(target, visibility, offset, pageSize).orElseThrow(AgentSkillImpactService::notFound);
        boolean canRetire = mode != Mode.ABANDON && page.status() == AgentSkillReleaseStatus.ACTIVE
                && (mode == Mode.SECURITY || !page.blocked());
        boolean canAbandon = mode == Mode.ABANDON && page.status() == AgentSkillReleaseStatus.STAGED && !page.blocked();
        return new Preview(definitionId, releaseId, scope.name(), page.versionNo(), page.status(), canRetire, canAbandon,
                page.hiddenBlockers(), pageNo, pageSize, page.total(), page.blockingTotal(), page.inFlightTotal(),
                offset + pageSize < page.total(), page.references());
    }

    /** Called inside the owning retirement transaction after permission, publication lock and CAS checks. */
    public Snapshot snapshot(MetadataOwner owner, Long definitionId, Long releaseId) {
        return evidence(new Target(owner, definitionId, releaseId, false), true);
    }

    /** A rejected ordinary action has no persistence fact. Its blocking decision carries no history payload. */
    public Snapshot ordinarySnapshot(MetadataOwner owner, Long definitionId, Long releaseId) {
        return evidence(new Target(owner, definitionId, releaseId, false), false);
    }

    public Snapshot abandonmentSnapshot(MetadataOwner owner, Long definitionId, Long releaseId) {
        return evidence(new Target(owner, definitionId, releaseId, true), false);
    }

    private Snapshot evidence(Target target, boolean captureBlocked) {
        var evidence = repository.evidence(target, captureBlocked)
                .orElseThrow(AgentSkillImpactService::notFound);
        return new Snapshot(evidence.blocked(), evidence.impactJson());
    }

    private boolean read(SecurityContext context, String resource) {
        return allowed(context, resource + ":read", resource);
    }

    private boolean allowed(SecurityContext context, String permission, String resource) {
        return authorization.authorize(context, new AuthorizationRequest(
                permission, resource, DataScopeType.ALL, context.tenantId())).isAllowed();
    }

    private static ApplicationException notFound() {
        return new ApplicationException(ErrorType.NOT_FOUND, "AGENT_SKILL_RELEASE_NOT_FOUND",
                "agent skill release not found");
    }
}
