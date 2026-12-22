package io.saasforge.app.agent.studio;

import io.saasforge.agent.application.catalog.AgentCapabilityCatalogQueryService;
import io.saasforge.agent.application.catalog.AgentModelProfileCatalogQueryService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.agent.core.skill.AgentSkillCatalogEntry;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Objects;

public final class AgentStudioResourceCatalogService {

    public record Query(Long afterCapabilityVersionId, Long afterSkillDefinitionId, String skillKeyword, List<Long> skillReleaseIds) {
        public Query {
            skillReleaseIds = skillReleaseIds == null ? List.of() : List.copyOf(skillReleaseIds);
        }
    }

    public record Resources(
            List<AgentDefinitionViews.ModelProfileView> models,
            List<AgentDefinitionViews.CapabilityView> capabilities,
            List<AgentSkillCatalogEntry> skills, List<AgentSkillCatalogEntry> boundSkills,
            Long nextCapabilityVersionId, Long nextSkillDefinitionId
    ) {
        public Resources {
            models = List.copyOf(models);
            capabilities = List.copyOf(capabilities);
            skills = List.copyOf(skills);
            boundSkills = List.copyOf(boundSkills);
        }
    }

    private final AgentDefinitionRepository definitions;
    private final ObjectProvider<AgentModelProfileCatalogQueryService> models;
    private final ObjectProvider<AgentCapabilityCatalogQueryService> capabilities;
    private final ObjectProvider<AgentSkillService> skills;
    private final AuthorizationPort authorization;

    public AgentStudioResourceCatalogService(
            AgentDefinitionRepository definitions,
            ObjectProvider<AgentModelProfileCatalogQueryService> models,
            ObjectProvider<AgentCapabilityCatalogQueryService> capabilities,
            ObjectProvider<AgentSkillService> skills,
            AuthorizationPort authorization
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.models = Objects.requireNonNull(models, "models must not be null");
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities must not be null");
        this.skills = Objects.requireNonNull(skills, "skills must not be null");
        this.authorization = Objects.requireNonNull(authorization, "authorization must not be null");
    }

    public Resources list(SecurityContext context, Long definitionId, Query query) {
        MetadataOwner accessScope = MetadataOwner.tenant(context.appId(), context.tenantId());
        definitions.findVisibleById(AgentMetadataLookup.forOwner(accessScope), definitionId)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent definition not found"));
        boolean skillPage = query.afterSkillDefinitionId() != null || query.skillKeyword() != null;
        boolean capabilityPage = query.afterCapabilityVersionId() != null;
        boolean capabilityRead = !skillPage && canRead(context, "agent:capability");
        List<AgentDefinitionViews.ModelProfileView> modelRows = capabilityRead && !capabilityPage
                ? models.orderedStream().findFirst().map(service -> service.listAvailable(context)).orElse(List.of())
                : List.of();
        var tools = capabilityRead ? capabilities.orderedStream().findFirst()
                .map(service -> service.listAvailable(context, MetadataScope.TENANT, 100, query.afterCapabilityVersionId()))
                .orElse(null) : null;
        var skillService = !capabilityPage && canRead(context, "agent:skill")
                ? skills.orderedStream().findFirst().orElse(null) : null;
        var page = skillService == null ? null
                : skillService.availableSkills(context, query.afterSkillDefinitionId(), query.skillKeyword());
        return new Resources(modelRows, tools == null ? List.of() : tools.items(), page == null ? List.of() : page.items(),
                skillService == null ? List.of() : skillService.boundSkills(context, query.skillReleaseIds()),
                tools == null ? null : tools.nextCapabilityVersionId(), page == null ? null : page.nextDefinitionId());
    }

    private boolean canRead(SecurityContext context, String resourceCode) {
        String permissionCode = resourceCode + ":read";
        return context.hasPermission(permissionCode) && authorization.authorize(context,
                new AuthorizationRequest(permissionCode, resourceCode, DataScopeType.ALL, context.tenantId())).isAllowed();
    }
}
