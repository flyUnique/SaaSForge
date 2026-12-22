package io.saasforge.iam.adapter.persistence.mybatis.tenant;

import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class IamTenantEntityConverterTest {

    private final IamTenantEntityConverter converter = new IamTenantEntityConverter();

    @Test
    void convertsTenantEntityAndDomain() {
        IamTenant tenant = new IamTenant(
                1L,
                "admin",
                "内置租户",
                IamTenantType.ADMIN,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                Instant.parse("2026-07-07T00:00:00Z"),
                Instant.parse("2026-07-07T00:00:00Z")
        );

        IamTenantEntity entity = converter.toEntity(tenant);
        IamTenant restored = converter.toDomain(entity);

        assertThat(entity.getId()).isEqualTo(1L);
        assertThat(entity.getTenantCode()).isEqualTo("admin");
        assertThat(entity.getTenantType()).isEqualTo("ADMIN");
        assertThat(entity.getStatus()).isEqualTo("ACTIVE");
        assertThat(entity.getIsolationMode()).isEqualTo("SHARED_SCHEMA");
        assertThat(restored).isEqualTo(tenant);
    }
}
