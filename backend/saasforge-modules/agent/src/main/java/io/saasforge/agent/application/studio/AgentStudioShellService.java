package io.saasforge.agent.application.studio;


import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public final class AgentStudioShellService {

    public record DefinitionSummary(
            Long definitionId,
            String code,
            String name,
            String description,
            String scope,
            String status,
            int lastReleaseNo,
            long versionNo
    ) {
    }

    public record DraftSummary(
            boolean persisted,
            Long draftId,
            Long baseReleaseId,
            Map<String, Object> safeSummary,
            Long materializedReleaseId,
            Long materializedDraftVersionNo,
            String materializedContentHash,
            long versionNo,
            Instant updatedAt
    ) {
    }

    public record PublishedSummary(Long aliasId, String aliasCode, Long releaseId, long aliasVersionNo) {
    }

    public record PermissionSummary(boolean canManage, boolean canPreview, boolean canPublish) {
    }

    public record Shell(
            DefinitionSummary definition,
            DraftSummary draft,
            PublishedSummary published,
            PermissionSummary permissions
    ) {
    }

    private final AgentDefinitionRepository definitions;
    private final AgentDraftRepository drafts;
    private final AgentAliasRepository aliases;

    public AgentStudioShellService(
            AgentDefinitionRepository definitions,
            AgentDraftRepository drafts,
            AgentAliasRepository aliases
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.drafts = Objects.requireNonNull(drafts, "drafts must not be null");
        this.aliases = Objects.requireNonNull(aliases, "aliases must not be null");
    }

    public Shell get(SecurityContext context, Long definitionId) {
        Objects.requireNonNull(context, "context must not be null");
        MetadataOwner accessScope = MetadataOwner.tenant(context.appId(), context.tenantId());
        AgentDefinition definition = definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definitionId)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent definition not found"));
        AgentDraftRepository.SafeSummary draft = drafts.findSafeSummary(definition.scope(), definition.id())
                .orElse(null);
        AgentAlias alias = aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definition.id(), "prod")
                .or(() -> aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definition.id(), "production"))
                .orElseGet(() -> aliases.listVisibleByDefinition(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definition.id(), 0L, 1).stream()
                        .findFirst()
                        .orElse(null));
        return new Shell(
                new DefinitionSummary(
                        definition.id(), definition.code(), definition.name(), definition.description(),
                        AgentDefinitionService.scopeName(definition.scope()), definition.status().name(),
                        definition.lastReleaseNo(), definition.versionNo()
                ),
                draft == null
                        ? new DraftSummary(false, null, null, Map.of(), null, null, null,
                                drafts.emptyVersion(definition.scope(), definition.id()),
                                definition.updatedAt() == null ? definition.createdAt() : definition.updatedAt())
                        : new DraftSummary(
                                true, draft.draftId(), draft.baseReleaseId(), safeSummary(draft.safeSummary()),
                                draft.materializedReleaseId(), draft.materializedDraftVersionNo(),
                                draft.materializedContentHash(), draft.versionNo(), draft.updatedAt()
                        ),
                alias == null ? null : new PublishedSummary(
                        alias.id(), alias.code(), alias.releaseId(), alias.versionNo()
                ),
                new PermissionSummary(
                        context.hasPermission("agent:definition:manage"),
                        context.hasPermission("agent:definition:preview"),
                        context.hasPermission("agent:definition:publish")
                )
        );
    }

    private static Map<String, Object> safeSummary(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return new tools.jackson.databind.json.JsonMapper().readValue(
                    json,
                    new tools.jackson.core.type.TypeReference<Map<String, Object>>() { }
            );
        } catch (tools.jackson.core.JacksonException ex) {
            throw new IllegalStateException("agent draft safe summary is invalid", ex);
        }
    }
}
