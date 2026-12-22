package io.saasforge.dataexchange.application.query;

import io.saasforge.security.DataScopeType;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.RowBatchConsumer;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlQueryRequest;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.port.SqlValidationResult;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeQueryPreviewServiceTest {

    private static final Long TENANT_ID = 101L;
    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    @Test
    void queryConstructorsAlwaysReceiveCurrentBindingResolver() {
        for (var type : List.of(ExchangeQueryApplicationService.class, ExchangeQueryPreviewService.class)) {
            assertThat(type.getConstructors()).allSatisfy(constructor ->
                    assertThat(constructor.getParameterTypes()).contains(java.util.function.Supplier.class));
            // The preview contract also requires the supplier; the query service has a separate ID supplier.
            assertThat(type.getConstructors()).hasSize(1);
        }
    }

    @Test
    void tenantQueryPreviewAcquiresOnlyAnEnabledGrantedSharedExactSourceVersion() {
        var queries = mock(ExchangeQueryRepository.class);
        var dataSources = mock(ExchangeDataSourceRepository.class);
        var safety = mock(SqlSafetyValidator.class);
        var executor = mock(SqlQueryExecutor.class);
        var published = dataSourceVersion().submit(7001L, NOW).approveByPrivilegedReviewer(7001L, NOW);
        var pinned = published.archive(7001L, NOW);
        var query = queryVersion(pinned);
        var shared = new io.saasforge.dataexchange.domain.datasource.ExchangeDataSource(pinned.dataSourceId(), APP_ID,
                "shared-source", io.saasforge.metadata.MetadataScope.APP, null, 999L, true, NOW, NOW);
        when(queries.findVersionForManagement(APP_ID, TENANT_ID, 301L)).thenReturn(Optional.of(query));
        when(dataSources.findForAcquisition(APP_ID, shared.dataSourceId())).thenReturn(Optional.of(shared));
        when(dataSources.findActiveGrant(APP_ID, shared.dataSourceId(), TENANT_ID)).thenReturn(Optional.of(
                new io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant(41L, shared.dataSourceId(), TENANT_ID, 7001L, NOW)));
        when(dataSources.findVersionForAcquisition(APP_ID, shared.dataSourceId(), pinned.versionId(), pinned.contentDigest()))
                .thenReturn(Optional.of(pinned));
        when(safety.validate(any())).thenReturn(SqlValidationResult.accepted());
        var service = new ExchangeQueryPreviewService(queries, dataSources, safety, executor,
                new DataExchangeProperties(), new tools.jackson.databind.json.JsonMapper(),
                io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry.firstPhase(),
                () -> mock(QueryVersionBindingService.class));
        assertThat(service.validate(admin(ExchangePermissionCodes.QUERY_PREVIEW), 301L).valid()).isTrue();
        service.preview(admin(ExchangePermissionCodes.QUERY_PREVIEW), 301L, Map.of());
        ArgumentCaptor<SqlQueryRequest> request = ArgumentCaptor.forClass(SqlQueryRequest.class);
        verify(executor).stream(request.capture(), any());
        assertThat(request.getValue().dataSourceVersion().versionId()).isEqualTo(pinned.versionId());
        assertThat(request.getValue().appId()).isEqualTo(APP_ID);
        assertThat(request.getValue().tenantId()).isEqualTo(TENANT_ID);
        when(dataSources.findForAcquisition(APP_ID, shared.dataSourceId())).thenReturn(Optional.of(
                new io.saasforge.dataexchange.domain.datasource.ExchangeDataSource(shared.dataSourceId(), APP_ID + 1,
                        "other-app-source", io.saasforge.metadata.MetadataScope.APP, null, 999L, true, NOW, NOW)));
        assertThatThrownBy(() -> service.validate(admin(ExchangePermissionCodes.QUERY_PREVIEW), 301L))
                .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
        when(dataSources.findForAcquisition(APP_ID, shared.dataSourceId())).thenReturn(Optional.of(shared.disable(NOW)));
        assertThatThrownBy(() -> service.validate(admin(ExchangePermissionCodes.QUERY_PREVIEW), 301L))
                .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
        when(dataSources.findForAcquisition(APP_ID, shared.dataSourceId())).thenReturn(Optional.of(shared));
        when(dataSources.findActiveGrant(APP_ID, shared.dataSourceId(), TENANT_ID)).thenReturn(Optional.of(
                new io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant(42L, shared.dataSourceId(), TENANT_ID + 1, 7001L, NOW)));
        assertThatThrownBy(() -> service.validate(admin(ExchangePermissionCodes.QUERY_PREVIEW), 301L))
                .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
        when(dataSources.findActiveGrant(APP_ID, shared.dataSourceId(), TENANT_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.validate(admin(ExchangePermissionCodes.QUERY_PREVIEW), 301L))
                .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
    }

    @Test
    void previewRejectsMissingBindingResolverBeforeExecutingSql() {
        var queries = mock(ExchangeQueryRepository.class);
        var dataSources = mock(ExchangeDataSourceRepository.class);
        var safety = mock(SqlSafetyValidator.class);
        var executor = mock(SqlQueryExecutor.class);
        var source = dataSourceVersion();
        when(queries.findVersionForManagement(APP_ID, TENANT_ID, 301L)).thenReturn(Optional.of(queryVersion(source)));
        when(dataSources.findVersionForManagement(APP_ID, TENANT_ID, source.versionId())).thenReturn(Optional.of(source));
        when(safety.validate(any())).thenReturn(SqlValidationResult.accepted());
        var service = new ExchangeQueryPreviewService(queries, dataSources, safety, executor,
                new DataExchangeProperties(), new tools.jackson.databind.json.JsonMapper(),
                io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry.firstPhase(), () -> null);
        assertThatThrownBy(() -> service.preview(admin(ExchangePermissionCodes.QUERY_PREVIEW), 301L, Map.of()))
                .isInstanceOf(NullPointerException.class).hasMessageContaining("versionBindings");
        verify(executor, never()).stream(any(), any());
    }

    @Test
    void previewUsesTrustedTenantAndReturnsAtMostOneHundredMaskedRows() throws Exception {
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        SqlSafetyValidator safetyValidator = mock(SqlSafetyValidator.class);
        SqlQueryExecutor executor = mock(SqlQueryExecutor.class);
        DataExchangeProperties properties = new DataExchangeProperties();
        ExchangeDataSourceVersion dataSourceVersion = dataSourceVersion();
        ExchangeQueryVersion queryVersion = queryVersion(dataSourceVersion);
        when(queries.findVersionForManagement(APP_ID, TENANT_ID, 301L)).thenReturn(Optional.of(queryVersion));
        when(dataSources.findVersionForManagement(APP_ID, TENANT_ID, dataSourceVersion.versionId()))
                .thenReturn(Optional.of(dataSourceVersion));
        when(safetyValidator.validate(any())).thenReturn(SqlValidationResult.accepted());
        doAnswer(invocation -> {
            RowBatchConsumer consumer = invocation.getArgument(1);
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int index = 0; index < 120; index++) {
                rows.add(new LinkedHashMap<>(Map.of(
                        "identityNumber", "A123456" + index,
                        "recordName", "Record " + index
                )));
            }
            consumer.accept(rows);
            return null;
        }).when(executor).stream(any(), any());
        QueryVersionBindingService bindings = mock(QueryVersionBindingService.class);
        when(bindings.resolve(any(), any())).thenAnswer(invocation -> Optional.of(
                new io.saasforge.dataexchange.application.port.SqlConnectionBinding(invocation.getArgument(0),
                        401L, "a".repeat(64))));
        ExchangeQueryPreviewService service = new ExchangeQueryPreviewService(
                queries, dataSources, safetyValidator, executor, properties, new tools.jackson.databind.json.JsonMapper(),
                io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry.firstPhase(), () -> bindings);


        QueryPreviewResult result = service.preview(
                admin(ExchangePermissionCodes.QUERY_PREVIEW),
                301L,
                Map.of("status", "ACTIVE")
        );

        assertThat(result.rows()).hasSize(100);
        assertThat(result.rows().getFirst())
                .containsEntry("identityNumber", "****")
                .containsEntry("recordName", "Record 0");
        assertThat(result.columns()).extracting(QueryPreviewColumn::name)
                .containsExactly("identityNumber", "recordName");
        ArgumentCaptor<SqlQueryRequest> captor = ArgumentCaptor.forClass(SqlQueryRequest.class);
        verify(executor).stream(captor.capture(), any());
        assertThat(captor.getValue().appId()).isEqualTo(APP_ID);
        assertThat(captor.getValue().tenantId()).isEqualTo(TENANT_ID);
        assertThat(captor.getValue().maxRows()).isEqualTo(100);
        assertThat(captor.getValue().connectionBinding().configRevisionId()).isEqualTo(401L);
        assertThat(captor.getValue().userParameters()).containsEntry("status", "ACTIVE");
        assertThat(captor.getValue().systemParameters()).isEmpty();
        assertThat(captor.getValue().dataScopes().resourceCode()).isEqualTo("test:records");
    }

    @Test
    void platformPreviewRequiresDedicatedPlatformDataPermissionBeforeValidationOrExecution() {
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        SqlSafetyValidator safetyValidator = mock(SqlSafetyValidator.class);
        SqlQueryExecutor executor = mock(SqlQueryExecutor.class);
        ExchangeDataSourceVersion dataSourceVersion = dataSourceVersion();
        ExchangeQueryVersion queryVersion = platformQueryVersion(dataSourceVersion);
        when(queries.findAppSharedVersion(APP_ID, queryVersion.versionId())).thenReturn(Optional.of(queryVersion));
        when(dataSources.findAppSharedVersion(APP_ID, dataSourceVersion.versionId())).thenReturn(Optional.of(dataSourceVersion));
        ExchangeQueryPreviewService service = new ExchangeQueryPreviewService(
                queries,
                dataSources,
                safetyValidator,
                executor,
                new DataExchangeProperties()
        , new tools.jackson.databind.json.JsonMapper(), io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry.firstPhase(), () -> org.mockito.Mockito.mock(io.saasforge.dataexchange.application.query.QueryVersionBindingService.class));

        assertThatThrownBy(() -> service.preview(
                superAdmin(ExchangePermissionCodes.QUERY_PREVIEW),
                queryVersion.versionId(),
                Map.of()
        )).isInstanceOfSatisfying(
                io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode()).isEqualTo("EXCHANGE_CONFIGURATION_FORBIDDEN")
        );

        verify(safetyValidator, never()).validate(any());
        verify(executor, never()).stream(any(), any());
    }

    @Test
    void platformPreviewDoesNotInjectTenantSystemParameterWhenAuthorized() throws Exception {
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        SqlSafetyValidator safetyValidator = mock(SqlSafetyValidator.class);
        SqlQueryExecutor executor = mock(SqlQueryExecutor.class);
        ExchangeDataSourceVersion dataSourceVersion = dataSourceVersion();
        ExchangeQueryVersion queryVersion = platformQueryVersion(dataSourceVersion);
        when(queries.findAppSharedVersion(APP_ID, queryVersion.versionId())).thenReturn(Optional.of(queryVersion));
        when(dataSources.findAppSharedVersion(APP_ID, dataSourceVersion.versionId())).thenReturn(Optional.of(dataSourceVersion));
        when(safetyValidator.validate(any())).thenReturn(SqlValidationResult.accepted());
        ExchangeQueryPreviewService service = new ExchangeQueryPreviewService(
                queries,
                dataSources,
                safetyValidator,
                executor,
                new DataExchangeProperties()
        , new tools.jackson.databind.json.JsonMapper(), io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry.firstPhase(), () -> org.mockito.Mockito.mock(io.saasforge.dataexchange.application.query.QueryVersionBindingService.class));

        service.preview(
                superAdmin(ExchangePermissionCodes.QUERY_PREVIEW, ExchangePermissionCodes.QUERY_PLATFORM),
                queryVersion.versionId(),
                Map.of()
        );

        ArgumentCaptor<SqlQueryRequest> captor = ArgumentCaptor.forClass(SqlQueryRequest.class);
        verify(executor).stream(captor.capture(), any());
        assertThat(captor.getValue().appId()).isEqualTo(APP_ID);
        assertThat(captor.getValue().tenantId()).isEqualTo(TENANT_ID);
        assertThat(captor.getValue().systemParameters()).isEmpty();
    }

    private static ExchangeDataSourceVersion dataSourceVersion() {
        return ExchangeDataSourceVersion.draft(
                201L,
                101L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "reporting-ref",
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"tables\":[\"record\"]}",
                TenantIsolationMode.SQL_GUARD,
                7001L,
                NOW
        );
    }

    private static ExchangeQueryVersion queryVersion(ExchangeDataSourceVersion dataSourceVersion) {
        return ExchangeQueryVersion.draft(301L, 3001L, 1, ExchangeConfigSource.ONLINE, "select identity_number as identityNumber, record_name as recordName "
                        + "from record where tenant_id = :__tenantId", QueryDataScope.TENANT, dataSourceVersion.dataSourceId(), dataSourceVersion.versionId(), dataSourceVersion.contentDigest(), new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", """
                        [
                          {"name":"identityNumber","type":"string","sensitive":true},
                          {"name":"recordName","type":"string","sensitive":false}
                        ]
                        """, 1000, 30, 7001L, NOW);
    }

    private static ExchangeQueryVersion platformQueryVersion(ExchangeDataSourceVersion dataSourceVersion) {
        return ExchangeQueryVersion.draft(302L, 3002L, 1, ExchangeConfigSource.ONLINE, "select user_id from public.sys_user", QueryDataScope.PLATFORM, dataSourceVersion.dataSourceId(), dataSourceVersion.versionId(), dataSourceVersion.contentDigest(), null, "{\"type\":\"object\"}", """
                        [
                          {"name":"user_id","type":"integer","sensitive":false}
                        ]
                        """, 1000, 30, 7001L, NOW);
    }

    private static SecurityContext admin(String... permissions) {
        return context(Set.of(), permissions);
    }

    private static SecurityContext superAdmin(String... permissions) {
        return context(Set.of(SecurityRoles.SUPER_ADMIN), permissions);
    }

    private static SecurityContext context(Set<String> roles, String... permissions) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                roles,
                Set.of(permissions),
                List.of(new SecurityDataScope("test:records", DataScopeType.ALL, null)),
                "11111111111111111111111111111111"
        );
    }
}
