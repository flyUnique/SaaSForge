package io.saasforge.app.metadatapublication.adapter.intelligence;

import io.saasforge.app.metadatachange.adapter.agent.AgentPolicyMetadataVersionProvider;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;
import java.util.List;

/** Governance put publishes immediately and atomically retires the previous version. History never reactivates a policy. */
public final class AgentPolicyPublicationProvider implements MetadataPublicationProvider {
    private final AgentPolicyMetadataVersionProvider history;
    public AgentPolicyPublicationProvider(AgentPolicyMetadataVersionProvider history) { this.history = history; }
    @Override public String resourceType() { return "AGENT_POLICY"; }
    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        history.requireRead(context, revision.identity());
        return List.of(new Capability(Action.PUBLISH, "发布新策略版本", false,
                "策略由治理编辑器保存时即时发布；请编辑当前策略发布新版本，历史版本不能重新激活"));
    }
    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        history.requireRead(context, expected.identity());
        throw new ApplicationException(ErrorType.FORBIDDEN, "AGENT_POLICY_GOVERNANCE_PUBLICATION_REQUIRED",
                "Publish a new policy through the governance editor; historical policies cannot be reactivated");
    }
}
