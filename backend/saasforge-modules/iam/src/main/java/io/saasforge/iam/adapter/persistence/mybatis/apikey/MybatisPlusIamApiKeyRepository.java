package io.saasforge.iam.adapter.persistence.mybatis.apikey;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.iam.core.apikey.IamApiKey;
import io.saasforge.iam.core.apikey.IamApiKeyStatus;
import io.saasforge.iam.port.IamApiKeyRepository;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public class MybatisPlusIamApiKeyRepository implements IamApiKeyRepository {

    private final IamApiKeyMapper apiKeyMapper;
    private final IamApiKeyPermissionMapper permissionMapper;
    private final IamApiKeyEntityConverter converter;

    public MybatisPlusIamApiKeyRepository(
            IamApiKeyMapper apiKeyMapper,
            IamApiKeyPermissionMapper permissionMapper
    ) {
        this.apiKeyMapper = Objects.requireNonNull(apiKeyMapper, "apiKeyMapper must not be null");
        this.permissionMapper = Objects.requireNonNull(permissionMapper, "permissionMapper must not be null");
        this.converter = new IamApiKeyEntityConverter();
    }

    @Override
    public void save(IamApiKey apiKey) {
        Objects.requireNonNull(apiKey, "apiKey must not be null");
        MybatisPlusRepositorySupport.upsertById(apiKeyMapper, converter.toEntity(apiKey));
        permissionMapper.delete(Wrappers.lambdaQuery(IamApiKeyPermissionEntity.class)
                .eq(IamApiKeyPermissionEntity::getTenantId, apiKey.tenantId())
                .eq(IamApiKeyPermissionEntity::getApiKeyId, apiKey.apiKeyId()));
        apiKey.permissionCodes().stream()
                .map(permission -> converter.toPermissionEntity(
                        apiKey.tenantId(),
                        apiKey.apiKeyId(),
                        permission,
                        apiKey.createdBy(),
                        apiKey.updatedAt()
                ))
                .forEach(permissionMapper::insert);
    }

    @Override
    public boolean recordSuccessfulUse(IamApiKey used) {
        Objects.requireNonNull(used.lastUsedAt(), "lastUsedAt must not be null");
        return apiKeyMapper.recordSuccessfulUse(used) == 1;
    }

    @Override
    public void recordFailedUse(IamApiKey failed) {
        Objects.requireNonNull(failed.lastFailedAt(), "lastFailedAt must not be null");
        apiKeyMapper.recordFailedUse(failed);
    }

    @Override
    public void markExpired(IamApiKey expired) {
        if (expired.status() != IamApiKeyStatus.EXPIRED) {
            throw new IllegalArgumentException("expired credential observation is required");
        }
        apiKeyMapper.markExpired(expired);
    }

    @Override
    public Optional<IamApiKey> findById(Long appId, Long tenantId, Long apiKeyId) {
        return findById(appId, tenantId, apiKeyId, false);
    }

    @Override
    public Optional<IamApiKey> findByIdForUpdate(Long appId, Long tenantId, Long apiKeyId) {
        return findById(appId, tenantId, apiKeyId, true);
    }

    private Optional<IamApiKey> findById(Long appId, Long tenantId, Long apiKeyId, boolean forUpdate) {
        if (appId == null || tenantId == null || apiKeyId == null) {
            return Optional.empty();
        }
        return apiKeyMapper.selectList(Wrappers.lambdaQuery(IamApiKeyEntity.class)
                        .eq(IamApiKeyEntity::getAppId, appId)
                        .eq(IamApiKeyEntity::getTenantId, tenantId)
                        .eq(IamApiKeyEntity::getId, apiKeyId)
                        .last(forUpdate, "FOR UPDATE"))
                .stream()
                .findFirst()
                .map(entity -> converter.toDomain(entity, loadPermissions(tenantId, entity.getId())));
    }

    @Override
    public List<IamApiKey> findByUser(Long appId, Long tenantId, Long userId) {
        if (appId == null || tenantId == null || userId == null) {
            return List.of();
        }
        return apiKeyMapper.selectList(Wrappers.lambdaQuery(IamApiKeyEntity.class)
                        .eq(IamApiKeyEntity::getAppId, appId)
                        .eq(IamApiKeyEntity::getTenantId, tenantId)
                        .eq(IamApiKeyEntity::getUserId, userId)
                        .orderByDesc(IamApiKeyEntity::getCreatedAt))
                .stream()
                .map(entity -> converter.toDomain(entity, loadPermissions(tenantId, entity.getId())))
                .toList();
    }

    @Override
    public Optional<IamApiKey> findByKeyPrefix(String keyPrefix) {
        if (keyPrefix == null || keyPrefix.isBlank()) {
            return Optional.empty();
        }
        return apiKeyMapper.selectList(Wrappers.lambdaQuery(IamApiKeyEntity.class)
                        .eq(IamApiKeyEntity::getKeyPrefix, keyPrefix))
                .stream()
                .findFirst()
                .map(entity -> converter.toDomain(entity, loadPermissions(entity.getTenantId(), entity.getId())));
    }

    private Set<String> loadPermissions(Long tenantId, Long apiKeyId) {
        return permissionMapper.selectList(Wrappers.lambdaQuery(IamApiKeyPermissionEntity.class)
                        .eq(IamApiKeyPermissionEntity::getTenantId, tenantId)
                        .eq(IamApiKeyPermissionEntity::getApiKeyId, apiKeyId)
                        .orderByAsc(IamApiKeyPermissionEntity::getPermissionCode))
                .stream()
                .map(IamApiKeyPermissionEntity::getPermissionCode)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
