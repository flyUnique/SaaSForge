package io.saasforge.sharelink.adapter.persistence.mybatis;

import io.saasforge.sharelink.domain.ResourceShareLink;
import io.saasforge.sharelink.domain.ResourceShareExtensionPayloads;
import io.saasforge.sharelink.domain.ResourceShareLinkStatus;

final class ResourceShareLinkEntityConverter {

    private ResourceShareLinkEntityConverter() {
    }

    static ResourceShareLinkEntity toEntity(ResourceShareLink shareLink) {
        ResourceShareLinkEntity entity = new ResourceShareLinkEntity();
        entity.id = shareLink.id();
        entity.appId = shareLink.appId();
        entity.appCode = shareLink.appCode();
        entity.appName = shareLink.appName();
        entity.tenantId = shareLink.tenantId();
        entity.tenantCode = shareLink.tenantCode();
        entity.tenantType = shareLink.tenantType();
        entity.tenantName = shareLink.tenantName();
        entity.scenario = shareLink.scenario();
        entity.resourceType = shareLink.resourceType();
        entity.resourceCode = shareLink.resourceCode();
        entity.resourceVersionId = shareLink.resourceVersionId();
        entity.resourceRevision = shareLink.resourceRevision();
        entity.tokenHash = shareLink.tokenHash();
        entity.extensionPayload = ResourceShareExtensionPayloads.toJson(shareLink.extensionPayload());
        entity.status = shareLink.status().name();
        entity.expiresAt = shareLink.expiresAt();
        entity.createdBy = shareLink.createdBy();
        entity.revokedBy = shareLink.revokedBy();
        entity.createdAt = shareLink.createdAt();
        entity.updatedAt = shareLink.updatedAt();
        entity.revokedAt = shareLink.revokedAt();
        entity.versionNo = shareLink.versionNo();
        return entity;
    }

    static ResourceShareLink toDomain(ResourceShareLinkEntity entity) {
        return new ResourceShareLink(
                entity.id,
                entity.appId,
                entity.appCode,
                entity.appName,
                entity.tenantId,
                entity.tenantCode,
                entity.tenantType,
                entity.tenantName,
                entity.scenario,
                entity.resourceType,
                entity.resourceCode,
                entity.resourceVersionId,
                entity.resourceRevision,
                entity.tokenHash,
                ResourceShareLinkStatus.valueOf(entity.status),
                entity.expiresAt,
                entity.createdBy,
                entity.revokedBy,
                entity.createdAt,
                entity.updatedAt,
                entity.revokedAt,
                entity.versionNo,
                ResourceShareExtensionPayloads.fromJson(entity.extensionPayload)
        );
    }
}
