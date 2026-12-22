package io.saasforge.iam.adapter.persistence.mybatis.menu;

import io.saasforge.iam.core.menu.IamMenu;
import io.saasforge.iam.core.menu.IamMenuStatus;
import io.saasforge.iam.core.menu.IamMenuType;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class IamMenuEntityConverterTest {

    private final IamMenuEntityConverter converter = new IamMenuEntityConverter();

    @Test
    void convertsMenuEntityAndDomain() {
        IamMenu menu = new IamMenu(
                1L,
                2L,
                5002L,
                5001L,
                "menu:billing",
                "账单回单",
                IamMenuType.MENU,
                "menu:billing",
                "/billing/payment-proofs",
                "billing/payment-proof-list",
                "/billing/payment-proofs",
                "receipt",
                20,
                true,
                true,
                null,
                IamMenuStatus.ACTIVE,
                Instant.parse("2026-07-07T00:00:00Z"),
                Instant.parse("2026-07-07T00:00:00Z")
        );

        IamMenuEntity entity = converter.toEntity(menu);
        IamMenu restored = converter.toDomain(entity);

        assertThat(entity.getId()).isEqualTo(5002L);
        assertThat(entity.getTenantId()).isEqualTo(1L);
        assertThat(entity.getAppId()).isEqualTo(2L);
        assertThat(entity.getMenuType()).isEqualTo("MENU");
        assertThat(entity.isKeepAlive()).isTrue();
        assertThat(restored).isEqualTo(menu);
    }
}
