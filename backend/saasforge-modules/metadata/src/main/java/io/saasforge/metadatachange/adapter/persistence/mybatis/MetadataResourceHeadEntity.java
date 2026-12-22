package io.saasforge.metadatachange.adapter.persistence.mybatis;

public record MetadataResourceHeadEntity(Long id, String metadataScope, Long appId, Long tenantId,
        String resourceType, String resourceKey, long versionNo, Long currentRevisionId) { }
