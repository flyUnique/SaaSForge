package io.saasforge.sharelink.application;

import io.saasforge.sharelink.domain.ResourceShareLink;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ResourceShareLinkRepository {

    void insert(ResourceShareLink shareLink);

    Optional<ResourceShareLink> findByTokenHash(String tokenHash);

    Optional<ResourceShareLink> findById(Long appId, Long tenantId, Long shareLinkId);

    List<ResourceShareLink> pageByResource(
            Long appId,
            Long tenantId,
            String scenario,
            String resourceType,
            String resourceCode,
            int limit,
            long offset
    );

    long countByResource(
            Long appId,
            Long tenantId,
            String scenario,
            String resourceType,
            String resourceCode
    );

    boolean revoke(
            Long appId,
            Long tenantId,
            Long shareLinkId,
            Long expectedVersionNo,
            Long revokedBy,
            Instant revokedAt
    );
}
