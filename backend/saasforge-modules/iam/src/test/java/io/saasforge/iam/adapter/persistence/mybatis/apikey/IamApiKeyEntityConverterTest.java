package io.saasforge.iam.adapter.persistence.mybatis.apikey;

import io.saasforge.iam.core.apikey.IamApiKey;
import io.saasforge.iam.core.apikey.IamApiKeyStatus;
import io.saasforge.iam.core.apikey.IamApiKeyType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class IamApiKeyEntityConverterTest {

    @Test
    void convertsApiKeyDomainEntityAndPermissions() {
        IamApiKey apiKey = new IamApiKey(
                1L,
                2L,
                9001L,
                1001L,
                "Channel sync",
                "lex_key_prefix",
                "last",
                "hash-value",
                IamApiKeyType.NO_EXPIRY,
                "CHANNEL_SYNC",
                "stable integration",
                IamApiKeyStatus.ACTIVE,
                Set.of("order:order:read", "billing:bill:read"),
                Set.of("203.0.113.10/32"),
                null,
                Instant.parse("2026-07-09T01:00:00Z"),
                "203.0.113.10",
                Instant.parse("2026-07-09T02:00:00Z"),
                Instant.parse("2026-07-09T03:00:00Z"),
                "LOW",
                "first unknown ip",
                2,
                1,
                Instant.parse("2026-07-09T04:00:00Z"),
                1001L,
                Instant.parse("2026-07-09T00:00:00Z"),
                Instant.parse("2026-07-09T04:00:00Z"),
                null,
                null
        );
        IamApiKeyEntityConverter converter = new IamApiKeyEntityConverter();

        IamApiKeyEntity entity = converter.toEntity(apiKey);
        IamApiKey converted = converter.toDomain(entity, apiKey.permissionCodes());
        IamApiKeyPermissionEntity permissionEntity = converter.toPermissionEntity(
                1L,
                9001L,
                "order:order:read",
                1001L,
                apiKey.updatedAt()
        );

        assertThat(entity.getKeyType()).isEqualTo("NO_EXPIRY");
        assertThat(entity.getAppId()).isEqualTo(2L);
        assertThat(entity.getAllowedIpCidrs()).isEqualTo("203.0.113.10/32");
        assertThat(converted).isEqualTo(apiKey);
        assertThat(permissionEntity.getPermissionCode()).isEqualTo("order:order:read");
        assertThat(permissionEntity.getTenantId()).isEqualTo(1L);
        assertThat(permissionEntity.getApiKeyId()).isEqualTo(9001L);
        assertThat(permissionEntity.getCreatedAt()).isEqualTo(apiKey.updatedAt());
    }
}
