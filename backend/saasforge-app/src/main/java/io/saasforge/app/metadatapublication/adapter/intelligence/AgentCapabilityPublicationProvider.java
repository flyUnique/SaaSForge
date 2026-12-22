package io.saasforge.app.metadatapublication.adapter.intelligence;

import io.saasforge.agent.application.capability.AgentCapabilityPublicationService;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.common.json.JsonContractSupport;
import java.util.List;

public final class AgentCapabilityPublicationProvider implements MetadataPublicationProvider {
    private final AgentCapabilityRepository repository;
    private final AgentCapabilityPublicationService service;

    public AgentCapabilityPublicationProvider(AgentCapabilityRepository repository, AgentCapabilityPublicationService service) {
        this.repository = repository;
        this.service = service;
    }

    @Override public String resourceType() { return "AGENT_CAPABILITY"; }

    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        var actions = IntelligencePublicationSupport.action(context, revision, resourceType(), "agent:capability:publish",
                true, Action.PUBLISH, "发布版本", "STAGED".equals(revision.lifecycle()));
        if (!actions.getFirst().available() || context.hasPermission("agent:mcp:publish")
                && context.hasDataScope("agent:mcp", DataScopeType.ALL)) return actions;
        // Native history already projects executionTarget. Do not reload each version for a list preview.
        if (revision.snapshot() == null) return List.of(new Capability(Action.PUBLISH, "发布版本", false, "缺少版本快照"));
        var target = JsonContractSupport.strictMapper().readTree(revision.snapshot().canonicalJson()).path("executionTarget");
        return "MCP".equals(target.asString())
                ? List.of(new Capability(Action.PUBLISH, "发布版本", false, "缺少 MCP 工具发布权限或全部数据范围"))
                : actions;
    }

    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        IntelligencePublicationSupport.requireAction(actions(context, expected), action);
        var owner = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(expected.identity().appId(), expected.identity().tenantId());
        var parent = repository.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(owner), expected.identity().resourceKey())
                .filter(row -> row.scope().equals(owner) && row.code().equals(expected.identity().resourceKey()))
                .orElseThrow(IntelligencePublicationSupport::missing);
        var row = repository.findExactHistory(owner, parent.id(), expected.id()).orElseThrow(IntelligencePublicationSupport::missing);
        if (!row.scope().equals(owner) || !row.capabilityId().equals(parent.id()) || !row.id().equals(expected.id())) {
            throw IntelligencePublicationSupport.missing();
        }
        IntelligencePublicationSupport.unchanged(expected, row.id() + ":" + row.contentHash(), row.status().name(), row.updatedAt());
        var scope = io.saasforge.metadata.MetadataScope.valueOf(expected.identity().scope().name());
        service.publish(context, scope, row.id(), row.versionNo());
        return row.id();
    }
}
