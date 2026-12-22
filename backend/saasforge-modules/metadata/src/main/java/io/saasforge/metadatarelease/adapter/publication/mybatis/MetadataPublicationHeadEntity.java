package io.saasforge.metadatarelease.adapter.publication.mybatis;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;

public record MetadataPublicationHeadEntity(Long id, String metadataScope, Long appId, Long tenantId,
        String resourceType, String resourceKey, Long draftRevisionId, Long publishedRevisionId, long versionNo) {
    public MetadataPublicationHead toDomain() {
        return new MetadataPublicationHead(id, new MetadataIdentity(MetadataScope.valueOf(metadataScope), appId, tenantId,
                resourceType, resourceKey), draftRevisionId, publishedRevisionId, versionNo);
    }
}
