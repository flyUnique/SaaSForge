package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.SqlOutputSchemaInferer;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeQuerySchemaInferenceServiceTest {

    private static final Long TENANT_ID = 101L;
    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-08-19T02:30:00Z");

    @Test
    void platformSchemaInferenceRequiresDedicatedPlatformDataPermissionBeforeInferer() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        SqlOutputSchemaInferer inferer = mock(SqlOutputSchemaInferer.class);
        ExchangeDataSourceVersion version = dataSourceVersion();
        when(dataSources.findAppSharedVersion(APP_ID, version.versionId())).thenReturn(Optional.of(version));
        ExchangeQuerySchemaInferenceService service = new ExchangeQuerySchemaInferenceService(
                dataSources,
                inferer
        );

        assertThatThrownBy(() -> service.infer(
                superAdmin(ExchangePermissionCodes.QUERY_PREVIEW),
                version.versionId(),
                QueryDataScope.PLATFORM,
                "select user_id from public.sys_user"
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode()).isEqualTo("EXCHANGE_CONFIGURATION_FORBIDDEN")
        );

        verify(dataSources, never()).findAppSharedVersion(any(), any());
        verify(inferer, never()).infer(any());
    }

    private static ExchangeDataSourceVersion dataSourceVersion() {
        return ExchangeDataSourceVersion.draft(
                3101L,
                3001L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "current-ref",
                "{\"database\":\"platform\",\"host\":\"localhost\",\"port\":5432}",
                "{\"schemas\":[\"public\"],\"tables\":[\"public.sys_user\"],"
                        + "\"statementTimeout\":30000,\"fetchSize\":500}",
                TenantIsolationMode.SQL_GUARD,
                7001L,
                NOW
        ).submit(7002L, NOW.plusSeconds(1)).approve(7003L, NOW.plusSeconds(2));
    }

    private static SecurityContext superAdmin(String... permissions) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(permissions),
                List.<SecurityDataScope>of(),
                "11111111111111111111111111111111"
        );
    }
}
