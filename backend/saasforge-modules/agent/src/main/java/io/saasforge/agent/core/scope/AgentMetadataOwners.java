package io.saasforge.agent.core.scope;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import java.util.Objects;
import java.util.Set;

public final class AgentMetadataOwners {
    private AgentMetadataOwners() { }
    public static MetadataScope requireScope(MetadataScope scope) {
        if (!Set.of(MetadataScope.APP, MetadataScope.TENANT).contains(Objects.requireNonNull(scope, "scope"))) {
            throw new IllegalArgumentException("Agent metadata requires APP or TENANT scope");
        }
        return scope;
    }
    public static MetadataOwner require(MetadataOwner owner) {
        return Objects.requireNonNull(owner, "owner").requireSupported(Set.of(MetadataScope.APP, MetadataScope.TENANT));
    }
    public static MetadataOwner fromCoordinates(Long appId, Long tenantId) {
        return tenantId == null ? MetadataOwner.app(appId) : MetadataOwner.tenant(appId, tenantId);
    }
}
