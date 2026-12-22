package io.saasforge.agent.port.metadata;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.util.Objects;

/** An exact active consumer, including its actual owner; historical active versions remain consumers. */
public record AgentActiveVersionReference(String resourceType, Long appId, Long tenantId, String resourceCode, Long versionId) {
    public AgentActiveVersionReference {
        Objects.requireNonNull(resourceType); Objects.requireNonNull(appId); Objects.requireNonNull(resourceCode);
        if (versionId == null || versionId <= 0) throw new IllegalArgumentException("Invalid active consumer version");
        new NativeInstallationJournal.Key(resourceType, new NativeMetadataOwner(tenantId == null ? MetadataScope.APP : MetadataScope.TENANT, appId, tenantId), resourceCode);
    }
    public NativeInstallationJournal.Key key() {
        return new NativeInstallationJournal.Key(resourceType, new NativeMetadataOwner(tenantId == null ? MetadataScope.APP : MetadataScope.TENANT, appId, tenantId), resourceCode);
    }
}
