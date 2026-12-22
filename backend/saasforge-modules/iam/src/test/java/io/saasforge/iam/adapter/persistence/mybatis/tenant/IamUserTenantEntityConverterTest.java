package io.saasforge.iam.adapter.persistence.mybatis.tenant;

import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class IamUserTenantEntityConverterTest {

    private final IamUserTenantEntityConverter converter = new IamUserTenantEntityConverter();

    @Test
    void convertsMembershipEntityAndDomain() {
        IamUserTenant membership = new IamUserTenant(
                2001L,
                1002L,
                1L,
                IamUserTenantStatus.ACTIVE,
                Instant.parse("2026-07-10T00:00:00Z"),
                Instant.parse("2026-07-10T01:00:00Z")
        );

        IamUserTenantEntity entity = converter.toEntity(membership);
        IamUserTenant restored = converter.toDomain(entity);

        assertThat(entity.getId()).isEqualTo(2001L);
        assertThat(entity.getUserId()).isEqualTo(1002L);
        assertThat(entity.getTenantId()).isEqualTo(1L);
        assertThat(entity.getStatus()).isEqualTo("ACTIVE");
        assertThat(restored).isEqualTo(membership);
        assertThat(restored.active()).isTrue();
    }

    @Test
    void disabledMembershipIsNotActive() {
        IamUserTenant membership = new IamUserTenant(
                2002L,
                1002L,
                2L,
                IamUserTenantStatus.DISABLED,
                Instant.parse("2026-07-10T00:00:00Z"),
                Instant.parse("2026-07-10T01:00:00Z")
        );

        assertThat(membership.active()).isFalse();
    }
}
