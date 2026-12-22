package io.saasforge.app.metadatapublication.adapter.intelligence;


import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;
import java.util.List;

public final class AgentReleasePublicationProvider implements MetadataPublicationProvider {
    private final AgentReleaseRepository releases;
    private final AgentDefinitionService service;

    public AgentReleasePublicationProvider(AgentReleaseRepository releases, AgentDefinitionService service) {
        this.releases = releases;
        this.service = service;
    }

    @Override public String resourceType() { return "AGENT_RELEASE"; }

    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        return IntelligencePublicationSupport.action(context, revision, resourceType(), "agent:definition:publish", true,
                Action.PUBLISH, "发布版本", "STAGED".equals(revision.lifecycle()));
    }

    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        IntelligencePublicationSupport.requireAction(actions(context, expected), action);
        var identity = expected.identity();
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId());
        Long parent = NativeMetadataProviderSupport.resourceId(identity);
        var row = releases.findExactHistory(scope, parent, expected.id()).orElseThrow(IntelligencePublicationSupport::missing);
        if (!row.scope().equals(scope) || !row.definitionId().equals(parent) || !row.id().equals(expected.id())) {
            throw IntelligencePublicationSupport.missing();
        }
        IntelligencePublicationSupport.unchanged(expected, row.id() + ":" + row.contentHash(), row.status().name(), row.createdAt());
        service.publish(context, new AgentDefinitionCommands.PublishRelease(
                io.saasforge.metadata.MetadataScope.valueOf(identity.scope().name()), parent, row.id(), row.versionNo()));
        return row.id();
    }
}
