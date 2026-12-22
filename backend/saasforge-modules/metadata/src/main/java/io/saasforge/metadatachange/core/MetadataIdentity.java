package io.saasforge.metadatachange.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.MetadataOwner;

/** A single history namespace; tenant-private resources never overlay an APP history. */
public record MetadataIdentity(MetadataScope scope, Long appId, Long tenantId, String resourceType, String resourceKey) {
    public MetadataIdentity(MetadataScope scope, Long appId, String resourceType, String resourceKey) {
        this(scope, appId, null, resourceType, resourceKey);
    }

    public MetadataIdentity {
        new MetadataOwner(scope, appId, tenantId);
        if (resourceType == null || !resourceType.matches("[A-Z][A-Z0-9_]{0,63}")
                || resourceKey == null || resourceKey.isBlank() || resourceKey.length() > 200) {
            throw new IllegalArgumentException("Invalid metadata identity");
        }
    }

}
