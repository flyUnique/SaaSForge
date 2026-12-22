package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.port.metadata.AgentReleaseResourcePort;
import io.saasforge.app.metadatarelease.adapter.binding.ModelProfileBindingResolver;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Model deployment admission shared by native Release preparation, publication and restoration. */
public final class AgentReleaseTargetResourceAdapter implements AgentReleaseResourcePort {
    private final ModelProfileBindingResolver models;
    private final MetadataOwnerAuthorizationPort authority;
    private final PortableArtifactJson json = new PortableArtifactJson();

    public AgentReleaseTargetResourceAdapter(ModelProfileBindingResolver models,
            MetadataOwnerAuthorizationPort authority) {
        this.models = Objects.requireNonNull(models);
        this.authority = Objects.requireNonNull(authority);
    }
    @Override public Evidence inspect(SecurityContext original, NativeMetadataOwner owner, AgentReleaseContent content) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw invalid();
        return evidence(original, owner, content);
    }
    @Override public Evidence lock(SecurityContext original, NativeMetadataOwner owner, AgentReleaseContent content) {
        return evidence(original, owner, content);
    }
    private Evidence evidence(SecurityContext original, NativeMetadataOwner owner, AgentReleaseContent content) {
        Objects.requireNonNull(original); Objects.requireNonNull(owner); Objects.requireNonNull(content);
        if (!java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT).contains(owner.scope()) || !original.appId().equals(owner.appId())
                || original.actor().actorType() != PrincipalType.SYS_USER || original.authMethod() != AuthenticationMethod.BEARER
                || original.sessionId() == null || original.sessionId() <= 0) throw invalid();
        var allowed = authority.requireAllowed(original, owner, "agent:definition:manage");
        if (allowed == null || !allowed.owner().equals(owner)) throw invalid();
        var access = new ReleaseAccess(original.appId(), original.appCode(), original.tenantId(),
                new ReleaseActor(original.actor().actorType(), original.actor().actorId(), null), original);
        var facts = new LinkedHashMap<String, Object>();
        facts.put("owner", owner);
        facts.put("modelProfileCode", content.modelProfileCode());
        facts.put("modelRevision", revision(models.currentAgentRevision(access, owner, content.modelProfileCode())));
        return new Evidence(json.digestValue(facts));
    }
    private static String revision(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) throw invalid();
        return value;
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_RELEASE_TARGET_RESOURCE_INVALID"); }
}
