package io.saasforge.iam.adapter.persistence.mybatis.user;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class IamUserEntityConverterTest {

    private final IamUserEntityConverter converter = new IamUserEntityConverter();

    @Test
    void convertsUserEntityAndDomain() {
        IamUser user = new IamUser(
                1001L,
                IamUserType.INTERNAL,
                "finance",
                "13800000000",
                "finance@example.com",
                "hash",
                "Finance User",
                IamUserStatus.ACTIVE,
                true,
                Instant.parse("2026-07-07T01:00:00Z"),
                Instant.parse("2026-07-07T00:00:00Z"),
                Instant.parse("2026-07-07T00:00:00Z"),
                MetadataMaintenanceActor.system("test:IamUserEntityConverterTest"),
                MetadataMaintenanceActor.system("test:IamUserEntityConverterTest"),
                0L);

        IamUserEntity entity = converter.toEntity(user);
        IamUser restored = converter.toDomain(entity);

        assertThat(entity.getId()).isEqualTo(1001L);
        assertThat(entity.getUserType()).isEqualTo("INTERNAL");
        assertThat(entity.getStatus()).isEqualTo("ACTIVE");
        assertThat(entity.isMfaEnabled()).isTrue();
        assertThat(restored).isEqualTo(user);
    }
}
