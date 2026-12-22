package io.saasforge.sharelink.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.sharelink.application.ResourceShareLinkRepository;
import io.saasforge.sharelink.domain.ResourceShareLink;
import io.saasforge.sharelink.domain.ResourceShareLinkStatus;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class MybatisResourceShareLinkRepository implements ResourceShareLinkRepository {

    private final ResourceShareLinkMapper mapper;

    public MybatisResourceShareLinkRepository(ResourceShareLinkMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public void insert(ResourceShareLink shareLink) {
        mapper.insert(ResourceShareLinkEntityConverter.toEntity(shareLink));
    }

    @Override
    public Optional<ResourceShareLink> findByTokenHash(String tokenHash) {
        if (tokenHash == null || tokenHash.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectOne(Wrappers.<ResourceShareLinkEntity>query()
                        .eq("token_hash", tokenHash)))
                .map(ResourceShareLinkEntityConverter::toDomain);
    }

    @Override
    public Optional<ResourceShareLink> findById(Long appId, Long tenantId, Long shareLinkId) {
        if (appId == null || tenantId == null || shareLinkId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectOne(Wrappers.<ResourceShareLinkEntity>query()
                        .eq("app_id", appId)
                        .eq("tenant_id", tenantId)
                        .eq("id", shareLinkId)))
                .map(ResourceShareLinkEntityConverter::toDomain);
    }

    @Override
    public List<ResourceShareLink> pageByResource(
            Long appId,
            Long tenantId,
            String scenario,
            String resourceType,
            String resourceCode,
            int limit,
            long offset
    ) {
        if (appId == null || tenantId == null || scenario == null || resourceType == null || resourceCode == null
                || limit < 1 || offset < 0) {
            return List.of();
        }
        return mapper.selectList(Wrappers.<ResourceShareLinkEntity>query()
                        .eq("app_id", appId)
                        .eq("tenant_id", tenantId)
                        .eq("scenario", scenario)
                        .eq("resource_type", resourceType)
                        .eq("resource_code", resourceCode)
                        .orderByDesc("created_at")
                        .last("limit " + limit + " offset " + offset))
                .stream()
                .map(ResourceShareLinkEntityConverter::toDomain)
                .toList();
    }

    @Override
    public long countByResource(
            Long appId,
            Long tenantId,
            String scenario,
            String resourceType,
            String resourceCode
    ) {
        if (appId == null || tenantId == null || scenario == null || resourceType == null || resourceCode == null) {
            return 0L;
        }
        return mapper.selectCount(Wrappers.<ResourceShareLinkEntity>query()
                .eq("app_id", appId)
                .eq("tenant_id", tenantId)
                .eq("scenario", scenario)
                .eq("resource_type", resourceType)
                .eq("resource_code", resourceCode));
    }

    @Override
    public boolean revoke(
            Long appId,
            Long tenantId,
            Long shareLinkId,
            Long expectedVersionNo,
            Long revokedBy,
            Instant revokedAt
    ) {
        if (appId == null || tenantId == null || shareLinkId == null
                || expectedVersionNo == null || revokedBy == null || revokedAt == null) {
            return false;
        }
        return mapper.update(null, Wrappers.<ResourceShareLinkEntity>update()
                .eq("app_id", appId)
                .eq("tenant_id", tenantId)
                .eq("id", shareLinkId)
                .eq("status", ResourceShareLinkStatus.ACTIVE.name())
                .eq("version_no", expectedVersionNo)
                .set("status", ResourceShareLinkStatus.REVOKED.name())
                .set("revoked_by", revokedBy)
                .set("revoked_at", revokedAt)
                .set("updated_at", revokedAt)
                .setSql("version_no = version_no + 1")) == 1;
    }
}
