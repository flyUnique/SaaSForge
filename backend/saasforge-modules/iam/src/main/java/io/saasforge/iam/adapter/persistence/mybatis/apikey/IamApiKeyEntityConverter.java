package io.saasforge.iam.adapter.persistence.mybatis.apikey;

import io.saasforge.iam.core.apikey.IamApiKey;
import io.saasforge.iam.core.apikey.IamApiKeyStatus;
import io.saasforge.iam.core.apikey.IamApiKeyType;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public class IamApiKeyEntityConverter {

    public IamApiKeyEntity toEntity(IamApiKey apiKey) {
        Objects.requireNonNull(apiKey, "apiKey must not be null");
        IamApiKeyEntity entity = new IamApiKeyEntity();
        entity.setId(apiKey.apiKeyId());
        entity.setTenantId(apiKey.tenantId());
        entity.setAppId(apiKey.appId());
        entity.setUserId(apiKey.userId());
        entity.setKeyName(apiKey.keyName());
        entity.setKeyPrefix(apiKey.keyPrefix());
        entity.setKeyLast4(apiKey.keyLast4());
        entity.setKeyHash(apiKey.keyHash());
        entity.setKeyType(apiKey.keyType().name());
        entity.setScenarioCode(apiKey.scenarioCode());
        entity.setNoExpiryReason(apiKey.noExpiryReason());
        entity.setStatus(apiKey.status().name());
        entity.setAllowedIpCidrs(join(apiKey.allowedIpCidrs()));
        entity.setExpiresAt(apiKey.expiresAt());
        entity.setLastUsedAt(apiKey.lastUsedAt());
        entity.setLastUsedIp(apiKey.lastUsedIp());
        entity.setLastFailedAt(apiKey.lastFailedAt());
        entity.setLastRiskAt(apiKey.lastRiskAt());
        entity.setRiskLevel(apiKey.riskLevel());
        entity.setRiskSummary(apiKey.riskSummary());
        entity.setFailureCount(apiKey.failureCount());
        entity.setResetCount(apiKey.resetCount());
        entity.setLastResetAt(apiKey.lastResetAt());
        entity.setCreatedBy(apiKey.createdBy());
        entity.setCreatedAt(apiKey.createdAt());
        entity.setUpdatedAt(apiKey.updatedAt());
        entity.setRevokedAt(apiKey.revokedAt());
        entity.setRevokedBy(apiKey.revokedBy());
        return entity;
    }

    public IamApiKey toDomain(IamApiKeyEntity entity, Set<String> permissionCodes) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new IamApiKey(
                entity.getTenantId(),
                entity.getAppId(),
                entity.getId(),
                entity.getUserId(),
                entity.getKeyName(),
                entity.getKeyPrefix(),
                entity.getKeyLast4(),
                entity.getKeyHash(),
                IamApiKeyType.valueOf(entity.getKeyType()),
                entity.getScenarioCode(),
                entity.getNoExpiryReason(),
                IamApiKeyStatus.valueOf(entity.getStatus()),
                permissionCodes,
                split(entity.getAllowedIpCidrs()),
                entity.getExpiresAt(),
                entity.getLastUsedAt(),
                entity.getLastUsedIp(),
                entity.getLastFailedAt(),
                entity.getLastRiskAt(),
                entity.getRiskLevel(),
                entity.getRiskSummary(),
                entity.getFailureCount() == null ? 0 : entity.getFailureCount(),
                entity.getResetCount() == null ? 0 : entity.getResetCount(),
                entity.getLastResetAt(),
                entity.getCreatedBy(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getRevokedAt(),
                entity.getRevokedBy()
        );
    }

    public IamApiKeyPermissionEntity toPermissionEntity(
            Long tenantId,
            Long apiKeyId,
            String permissionCode,
            Long createdBy,
            Instant createdAt
    ) {
        IamApiKeyPermissionEntity entity = new IamApiKeyPermissionEntity();
        entity.setTenantId(tenantId);
        entity.setApiKeyId(apiKeyId);
        entity.setPermissionCode(permissionCode);
        entity.setCreatedBy(createdBy);
        entity.setCreatedAt(Objects.requireNonNull(createdAt, "createdAt must not be null"));
        return entity;
    }

    private static String join(Set<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return String.join("\n", values);
    }

    private static Set<String> split(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(value.split("\\R"))
                .filter(item -> !item.isBlank())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
