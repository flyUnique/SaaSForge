package io.saasforge.iam.adapter.persistence.mybatis.app;

import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MybatisPlusIamAppClientRepositoryTest {

    @Test
    void findsClientWithJoinedAppDetailsAndNormalizedOrigins() {
        IamAppClientMapper appClientMapper = mock(IamAppClientMapper.class);
        IamTenantAppMapper tenantAppMapper = mock(IamTenantAppMapper.class);
        when(appClientMapper.selectByClientCode("app-b-web")).thenReturn(appClientEntity());
        MybatisPlusIamAppClientRepository repository = new MybatisPlusIamAppClientRepository(
                appClientMapper,
                tenantAppMapper
        );

        assertThat(repository.findByClientCode("app-b-web")).contains(new IamAppClient(
                202608191600004L,
                2L,
                "app-b",
                "Secondary App",
                "app-b-web",
                "Secondary App Web",
                IamAppClientType.BUSINESS_WEB,
                IamAppClientStatus.ACTIVE,
                IamAppClientStatus.ACTIVE,
                java.util.Set.of("https://app-b.example.com", "http://localhost:5175"),
                "{}"
        ));
    }

    @Test
    void checksOnlyActiveTenantAppMappings() {
        IamAppClientMapper appClientMapper = mock(IamAppClientMapper.class);
        IamTenantAppMapper tenantAppMapper = mock(IamTenantAppMapper.class);
        when(tenantAppMapper.countActiveByTenantIdAndAppId(1L, 2L)).thenReturn(1L);
        MybatisPlusIamAppClientRepository repository = new MybatisPlusIamAppClientRepository(
                appClientMapper,
                tenantAppMapper
        );

        assertThat(repository.isTenantAppActive(1L, 2L)).isTrue();
        assertThat(repository.isTenantAppActive(null, 2L)).isFalse();
        assertThat(repository.isTenantAppActive(1L, null)).isFalse();
        verify(tenantAppMapper).countActiveByTenantIdAndAppId(1L, 2L);
    }

    @Test
    void filtersTenantsToActiveAppMappingsWhilePreservingTenantOrder() {
        IamAppClientMapper appClientMapper = mock(IamAppClientMapper.class);
        IamTenantAppMapper tenantAppMapper = mock(IamTenantAppMapper.class);
        List<TenantContext> tenants = List.of(
                tenant(1L, "platform"),
                tenant(2L, "app-b"),
                tenant(3L, "disabled")
        );
        when(tenantAppMapper.selectActiveTenantIdsByAppId(2L, List.of(1L, 2L, 3L)))
                .thenReturn(List.of(2L, 1L));
        MybatisPlusIamAppClientRepository repository = new MybatisPlusIamAppClientRepository(
                appClientMapper,
                tenantAppMapper
        );

        assertThat(repository.filterTenantsWithActiveApp(tenants, 2L))
                .extracting(TenantContext::tenantId)
                .containsExactly(1L, 2L);
        assertThat(repository.filterTenantsWithActiveApp(tenants, null)).isEmpty();
        verify(tenantAppMapper).selectActiveTenantIdsByAppId(2L, List.of(1L, 2L, 3L));
    }

    @Test
    void invalidClientAndEmptyTenantListAvoidDatabaseAccess() {
        IamAppClientMapper appClientMapper = mock(IamAppClientMapper.class);
        IamTenantAppMapper tenantAppMapper = mock(IamTenantAppMapper.class);
        MybatisPlusIamAppClientRepository repository = new MybatisPlusIamAppClientRepository(
                appClientMapper,
                tenantAppMapper
        );

        assertThat(repository.findByClientCode(" ")).isEmpty();
        assertThat(repository.filterTenantsWithActiveApp(List.of(), 2L)).isEmpty();
        verifyNoInteractions(appClientMapper, tenantAppMapper);
    }

    private static IamAppClientEntity appClientEntity() {
        IamAppClientEntity entity = new IamAppClientEntity();
        entity.setId(202608191600004L);
        entity.setAppId(2L);
        entity.setAppCode("app-b");
        entity.setAppName("Secondary App");
        entity.setAppStatus("ACTIVE");
        entity.setClientCode("app-b-web");
        entity.setClientName("Secondary App Web");
        entity.setClientType("BUSINESS_WEB");
        entity.setStatus("ACTIVE");
        entity.setAllowedOrigins("[\" https://app-b.example.com \", \"http://localhost:5175\", \"\", \"http://localhost:5175\"]");
        entity.setConfigPayload("{}");
        return entity;
    }

    private static TenantContext tenant(Long tenantId, String tenantCode) {
        return new TenantContext(tenantId, tenantCode, "BUSINESS", tenantCode, 1L);
    }
}
