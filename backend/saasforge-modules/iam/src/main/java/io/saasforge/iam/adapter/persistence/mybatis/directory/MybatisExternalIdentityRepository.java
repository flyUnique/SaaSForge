package io.saasforge.iam.adapter.persistence.mybatis.directory;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;

import java.util.Objects;
import java.util.Optional;

public final class MybatisExternalIdentityRepository implements ExternalIdentityRepository {
    private final IamExternalIdentityMapper mapper;
    private final IamExternalIdentityConverter converter = new IamExternalIdentityConverter();

    public MybatisExternalIdentityRepository(IamExternalIdentityMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    public io.saasforge.iam.core.directory.DirectoryResultPage<IamExternalIdentity> pageBySource(
            Long tenantId, DirectorySourceKey key, String keyword, long offset, int limit) {
        requireTenant(tenantId);
        if (offset < 0 || limit < 1 || limit > 100 || keyword != null && keyword.length() > 100) { throw new IllegalArgumentException("Identity page bounds"); }
        var query = new QueryWrapper<IamExternalIdentityEntity>().eq("tenant_id", tenantId).eq("source_code", key.sourceCode())
                .eq("enterprise_namespace", key.enterpriseNamespace());
        if (keyword != null && !keyword.isBlank()) { query.like("external_user_uuid", keyword.trim()); }
        long total = mapper.selectCount(query);
        var rows = mapper.selectList(query.orderByAsc("id").last("LIMIT " + limit + " OFFSET " + offset));
        return new io.saasforge.iam.core.directory.DirectoryResultPage<>(rows.stream().map(converter::toDomain).toList(), total);
    }

    public void insert(IamExternalIdentity identity) {
        if (identity.versionNo() != 0) {
            throw new IllegalArgumentException("A new identity requires version zero");
        }
        mapper.insert(converter.toEntity(identity));
    }

    public boolean update(IamExternalIdentity identity, long expectedVersion) {
        if (expectedVersion < 0 || expectedVersion == Long.MAX_VALUE || identity.versionNo() != expectedVersion + 1) {
            throw new IllegalArgumentException("Identity update must advance one version");
        }
        return mapper.updateIdentity(converter.toEntity(identity), expectedVersion) == 1;
    }

    public Optional<IamExternalIdentity> findByKey(Long tenantId, DirectorySourceKey key, String uuid) {
        requireTenant(tenantId);
        return Optional.ofNullable(mapper.selectOne(new QueryWrapper<IamExternalIdentityEntity>()
                .eq("tenant_id", tenantId).eq("source_code", key.sourceCode()).eq("enterprise_namespace", key.enterpriseNamespace())
                .eq("external_user_uuid", uuid))).map(converter::toDomain);
    }

    public Optional<IamExternalIdentity> findByIdForUpdate(Long tenantId, Long identityId) {
        requireTenant(tenantId);
        return Optional.ofNullable(mapper.lockByTenantAndId(tenantId, identityId)).map(converter::toDomain);
    }

    public Optional<IamExternalIdentity> findById(Long tenantId, Long identityId) {
        requireTenant(tenantId);
        return Optional.ofNullable(mapper.selectOne(new QueryWrapper<IamExternalIdentityEntity>()
                .eq("tenant_id", tenantId).eq("id", identityId))).map(converter::toDomain);
    }

    private static void requireTenant(Long tenantId) {
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("Explicit identity tenant is required");
        }
    }
}
