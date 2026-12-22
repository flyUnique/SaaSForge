package io.saasforge.iam.adapter.persistence.mybatis.permission;

import io.saasforge.iam.application.IamPermissionCatalog;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamPermissionType;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MybatisIamPermissionCatalogTest {

    @Test
    void returnsTrueOnlyForActiveGlobalOrSameAppPermission() {
        IamPermissionMapper mapper = mock(IamPermissionMapper.class);
        IamPermissionCatalog catalog = new MybatisIamPermissionCatalog(mapper);
        when(mapper.existsActiveForApp(1L, "bi:dashboard:export")).thenReturn(true);
        when(mapper.existsActiveForApp(1L, "bi:dashboard:disabled")).thenReturn(false);
        when(mapper.existsActiveForApp(2L, "bi:dashboard:export")).thenReturn(false);

        assertThat(catalog.isEnabledForApp(1L, "bi:dashboard:export")).isTrue();
        assertThat(catalog.isEnabledForApp(1L, "bi:dashboard:disabled")).isFalse();
        assertThat(catalog.isEnabledForApp(2L, "bi:dashboard:export")).isFalse();
    }

    @Test
    void ignoresBlankInputWithoutQueryingMapper() {
        IamPermissionMapper mapper = mock(IamPermissionMapper.class);
        IamPermissionCatalog catalog = new MybatisIamPermissionCatalog(mapper);

        assertThat(catalog.isEnabledForApp(null, "bi:dashboard:export")).isFalse();
        assertThat(catalog.isEnabledForApp(1L, " ")).isFalse();
    }

    @SuppressWarnings("unused")
    private static IamPermissionEntity permission(
            Long appId,
            String code,
            IamPermissionStatus status
    ) {
        IamPermissionEntity entity = new IamPermissionEntity();
        entity.setId(1L);
        entity.setTenantId(null);
        entity.setAppId(appId);
        entity.setPermissionCode(code);
        entity.setPermissionName(code);
        entity.setPermissionType(IamPermissionType.BUTTON.name());
        entity.setResourceCode("bi_dashboard");
        entity.setActionCode("export");
        entity.setStatus(status.name());
        entity.setCreatedAt(Instant.parse("2026-08-13T10:10:00Z"));
        entity.setUpdatedAt(entity.getCreatedAt());
        return entity;
    }
}
