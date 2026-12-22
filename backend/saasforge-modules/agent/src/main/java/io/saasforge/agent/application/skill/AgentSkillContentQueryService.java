package io.saasforge.agent.application.skill;

import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Explicit content reads require the caller identity, permission, and exact visible release. */
public final class AgentSkillContentQueryService {
    private final AgentSkillDefinitionRepository definitions;
    private final AgentSkillReleaseRepository releases;

    public AgentSkillContentQueryService(AgentSkillDefinitionRepository definitions,
            AgentSkillReleaseRepository releases) {
        this.definitions = Objects.requireNonNull(definitions);
        this.releases = Objects.requireNonNull(releases);
    }

    public AgentSkillViews.ContentPreview get(SecurityContext context, Long definitionId, Long releaseId) {
        Objects.requireNonNull(context, "context must not be null");
        if (!context.hasPermission("agent:skill:read")) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "AGENT_SKILL_CONTENT_FORBIDDEN",
                    "skill content requires read permission");
        }
        AgentCallerContexts.requireAuthenticated(context);
        Long requestedDefinition = AgentContracts.requirePositiveId(definitionId, "definitionId");
        Long requestedRelease = AgentContracts.requirePositiveId(releaseId, "releaseId");
        MetadataOwner access = MetadataOwner.tenant(context.appId(), context.tenantId());
        var definition = definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), requestedDefinition)
                .filter(row -> row.id().equals(requestedDefinition) && visible(row.scope(), access))
                .orElseThrow(AgentSkillContentQueryService::notFound);
        var release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), requestedRelease)
                .filter(row -> row.id().equals(requestedRelease) && row.definitionId().equals(definition.id()))
                .filter(row -> row.scope().equals(definition.scope()))
                .orElseThrow(AgentSkillContentQueryService::notFound);
        var content = release.content();
        return new AgentSkillViews.ContentPreview(definition.id(), release.id(), release.releaseNo(), release.contentHash(),
                new AgentSkillViews.ContentView(content.body(), content.resourceRefs(), content.applicability()));
    }

    private static boolean visible(MetadataOwner row, MetadataOwner access) {
        return row.appId().equals(access.appId()) && ((row.scope() == io.saasforge.metadata.MetadataScope.APP) || row.tenantId().equals(access.tenantId()));
    }

    private static ApplicationException notFound() {
        return new ApplicationException(ErrorType.NOT_FOUND, "AGENT_SKILL_RELEASE_NOT_FOUND", "agent skill release not found");
    }
}
