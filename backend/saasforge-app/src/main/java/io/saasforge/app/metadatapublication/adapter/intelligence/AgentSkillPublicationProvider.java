package io.saasforge.app.metadatapublication.adapter.intelligence;


import io.saasforge.agent.application.skill.AgentSkillCommands;
import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;
import java.util.List;

public final class AgentSkillPublicationProvider implements MetadataPublicationProvider {
    private final AgentSkillReleaseRepository releases;
    private final AgentSkillService service;

    public AgentSkillPublicationProvider(AgentSkillReleaseRepository releases, AgentSkillService service) {
        this.releases = releases;
        this.service = service;
    }

    @Override public String resourceType() { return "AGENT_SKILL_RELEASE"; }

    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        boolean active = "ACTIVE".equals(revision.lifecycle());
        var actions = IntelligencePublicationSupport.action(context, revision, resourceType(), "agent:skill:publish", true,
                active ? Action.RETIRE : Action.PUBLISH, active ? "退役版本" : "发布版本",
                active || "STAGED".equals(revision.lifecycle()));
        if ((active && !context.hasPermission("agent:skill:read"))
                || (revision.identity().scope() == MetadataScope.APP && !context.isSuperAdmin())) {
            var item = actions.getFirst();
            return List.of(new Capability(item.action(), item.label(), false, "缺少资源操作权限或管理范围"));
        }
        return actions;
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
        var changedAt = row.retiredAt() != null ? row.retiredAt() : row.publishedAt() != null ? row.publishedAt() : row.createdAt();
        IntelligencePublicationSupport.unchanged(expected, row.id() + ":" + row.contentHash(), row.status().name(), changedAt);
        var nativeScope = identity.scope();
        if (action == Action.RETIRE) {
            String key = "publication:" + AgentCanonicalJson.sha256Value(
                    List.of(parent, row.id(), expected.contentRevision(), row.versionNo(), action, reason));
            service.retire(context, new AgentSkillCommands.ReleaseAction(
                    nativeScope, parent, row.id(), row.versionNo(), reason, key));
        } else {
            service.publish(context, new AgentSkillCommands.PublishRelease(nativeScope, parent, row.id(), row.versionNo()));
        }
        return row.id();
    }
}
