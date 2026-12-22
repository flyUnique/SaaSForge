package io.saasforge.credential.core.model;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;

public record CredentialScope(MetadataScope ownerScope, Long appId, Long tenantId) {
    public CredentialScope {
        try {
            new MetadataOwner(ownerScope, appId, tenantId);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("CREDENTIAL_SCOPE_REQUIRED", invalid);
        }
    }

    public CredentialScope(Long appId, Long tenantId) {
        this(MetadataScope.TENANT, appId, tenantId);
    }

    public static CredentialScope app(Long appId) {
        return new CredentialScope(MetadataScope.APP, appId, null);
    }

    public static CredentialScope global() {
        return new CredentialScope(MetadataScope.GLOBAL, null, null);
    }
}
