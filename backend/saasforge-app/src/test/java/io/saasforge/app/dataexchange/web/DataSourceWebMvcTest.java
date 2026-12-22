package io.saasforge.app.dataexchange.web;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.datasource.DataSourceConnectionTestResult;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.datasource.ExchangeDataSourcePage;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DataSourceWebMvcTest extends AbstractDataExchangeWebMvcTest {

    @Test
    void rejectsLegacyResourceScopeBeforeCreatingDataSource() throws Exception {
        for (String body : List.of(
                "{\"dataSourceCode\":\"current\",\"scope\":\"APP\"}",
                "{\"dataSourceCode\":\"current\",\"metadataScope\":\"APP\",\"scope\":\"TENANT\"}",
                "{\"dataSourceCode\":\"current\",\"metadataScope\":\"PLATFORM\"}")) {
            mockMvc.perform(post("/api/v1/data-exchange/data-sources")
                            .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(dataSourceApplicationService);
    }

    @Test
    void createsCurrentAppResourceAndKeepsOmittedScopeTenantDefault() throws Exception {
        when(dataSourceApplicationService.create(any(), any())).thenAnswer(invocation -> {
            var context = invocation.getArgument(0, io.saasforge.security.SecurityContext.class);
            var command = invocation.getArgument(1, DataSourceApplicationService.CreateDataSourceCommand.class);
            return ExchangeDataSource.create(9007199254740993L, context.appId(), command.dataSourceCode(), command.scope(),
                    command.scope() == MetadataScope.TENANT ? context.tenantId() : null, Instant.parse("2026-07-15T08:00:00Z"));
        });
        mockMvc.perform(post("/api/v1/data-exchange/data-sources").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dataSourceCode\":\"app-source\",\"metadataScope\":\"APP\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.metadataScope").value("APP"))
                .andExpect(jsonPath("$.data.id").value("9007199254740993"))
                .andExpect(jsonPath("$.data.scope").doesNotExist());
        mockMvc.perform(post("/api/v1/data-exchange/data-sources").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"dataSourceCode\":\"tenant-source\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.metadataScope").value("TENANT"));
    }

    @Test
    void capturesTargetConfigurationRevisionWithoutExposingConnectionSecrets() throws Exception {
        when(configurationRevisionService.capture(any(), eq(3102L))).thenReturn(9007199254740993L);

        mockMvc.perform(post("/api/v1/data-exchange/data-source-versions/3102/configuration-revisions")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revisionId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.connectionConfig").doesNotExist())
                .andExpect(jsonPath("$.data.password").doesNotExist());
        verify(configurationRevisionService).capture(any(), eq(3102L));
    }

    @Test
    void deniedCallerCannotCaptureConfigurationRevision() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/data-exchange/data-source-versions/3102/configuration-revisions")
                        .header("Authorization", bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(configurationRevisionService);
    }

    @Test
    void listsDataSourcesAsPagedResponseWithStringIds() throws Exception {
        when(dataSourceApplicationService.page(any(), eq("report"), eq(true), eq(1), eq(20)))
                .thenReturn(new ExchangeDataSourcePage(List.of(unpublishedDataSource()), 1, 1, 20));
        when(dataSourceApplicationService.latestPendingReviewVersion(any(), eq(3001L)))
                .thenReturn(Optional.of(new VersionView(
                        ExchangeResourceType.DATA_SOURCE,
                        3001L,
                        3102L,
                        2,
                        ExchangeConfigSource.ONLINE,
                        ExchangeVersionStatus.PENDING_REVIEW,
                        "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
                )));

        mockMvc.perform(get("/api/v1/data-exchange/data-sources?pageNo=1&pageSize=20&keyword=report&enabled=true")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("3001"))
                .andExpect(jsonPath("$.data.items[0].tenantId").value("1"))
                .andExpect(jsonPath("$.data.items[0].currentPublishedVersionId").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].pendingReviewVersionId").value("3102"))
                .andExpect(jsonPath("$.data.items[0].pendingReviewStatus").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.data.total").value("1"));
    }

    @Test
    void ordinaryVisibleCatalogDoesNotLoadAppSharedAuthoringDrafts() throws Exception {
        var shared = new ExchangeDataSource(3002L, 1L, "shared-reporting", MetadataScope.APP, null, 3103L,
                true, Instant.parse("2026-07-15T08:00:00Z"), Instant.parse("2026-07-15T08:00:00Z"));
        when(dataSourceApplicationService.page(any(), eq(null), eq(true), eq(1), eq(20)))
                .thenReturn(new ExchangeDataSourcePage(List.of(shared, unpublishedDataSource()), 2, 1, 20));
        when(dataSourceApplicationService.latestPendingReviewVersion(any(), eq(3002L)))
                .thenThrow(io.saasforge.dataexchange.application.common.ExchangeConfigurationException
                        .notFound(ExchangeResourceType.DATA_SOURCE, 3002L));
        when(dataSourceApplicationService.latestPendingReviewVersion(any(), eq(3001L))).thenReturn(Optional.empty());
        var base = adminContext();
        var writer = new io.saasforge.security.SecurityContext(base.tenantContext(), base.appContext(), base.actor(),
                java.util.Set.of(), java.util.Set.of("data-exchange:data-source:read"), base.dataScopes(), base.traceId());
        mockMvc.perform(get("/api/v1/data-exchange/data-sources?pageNo=1&pageSize=20&enabled=true")
                        .header("Authorization", bearer(writer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value("2"))
                .andExpect(jsonPath("$.data.items[0].currentPublishedVersionId").value("3103"))
                .andExpect(jsonPath("$.data.items[0].pendingReviewVersionId").doesNotExist());
        verify(dataSourceApplicationService, never()).latestPendingReviewVersion(any(), eq(3002L));
        verify(dataSourceApplicationService).latestPendingReviewVersion(any(), eq(3001L));
    }

    @Test
    void readsTenantSourceWithItsPendingVersionUsingReadPermission() throws Exception {
        when(dataSourceApplicationService.get(any(), eq(3001L))).thenReturn(dataSource());
        when(dataSourceApplicationService.latestPendingReviewVersion(any(), eq(3001L)))
                .thenReturn(Optional.of(new VersionView(
                        ExchangeResourceType.DATA_SOURCE, 3001L, 9007199254740993L, 2,
                        ExchangeConfigSource.ONLINE, ExchangeVersionStatus.PENDING_REVIEW, "a".repeat(64)
                )));

        mockMvc.perform(get("/api/v1/data-exchange/data-sources/3001")
                        .header("Authorization", bearer(sourceReader())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("3001"))
                .andExpect(jsonPath("$.data.tenantId").value("1"))
                .andExpect(jsonPath("$.data.currentPublishedVersionId").value("3101"))
                .andExpect(jsonPath("$.data.pendingReviewVersionId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.pendingReviewStatus").value("PENDING_REVIEW"));
    }

    @Test
    void deniesCrossOwnerAndOrdinaryAppManagementBeforeLookingUpPendingVersion() throws Exception {
        var repository = mock(ExchangeDataSourceRepository.class);
        var service = new DataSourceApplicationService(repository, () -> 1L, Clock.systemUTC());
        var shared = ExchangeDataSource.create(3002L, 1L, "shared-reporting", MetadataScope.APP, null,
                Instant.parse("2026-07-15T08:00:00Z"));
        when(repository.findForManagement(1L, 1L, 3002L)).thenReturn(Optional.of(shared));
        when(dataSourceApplicationService.get(any(), any())).thenAnswer(invocation -> service.get(
                invocation.getArgument(0), invocation.getArgument(1)));

        mockMvc.perform(get("/api/v1/data-exchange/data-sources/3001")
                        .header("Authorization", bearer(sourceReader())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data.pendingReviewVersionId").doesNotExist());
        mockMvc.perform(get("/api/v1/data-exchange/data-sources/3002")
                        .header("Authorization", bearer(sourceReader())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.pendingReviewVersionId").doesNotExist());
        verify(dataSourceApplicationService, never()).latestPendingReviewVersion(any(), any());
    }

    private static SecurityContext sourceReader() {
        var base = adminContext();
        return new SecurityContext(base.tenantContext(), base.appContext(), base.actor(), Set.of(),
                Set.of(ExchangePermissionCodes.DATA_SOURCE_READ), base.dataScopes(), base.traceId());
    }

    @Test
    void createsDataSourceVersionWithoutReturningCredentialSecrets() throws Exception {
        when(dataSourceApplicationService.createDraft(any(), eq(3001L), any()))
                .thenReturn(new VersionView(
                        ExchangeResourceType.DATA_SOURCE,
                        3001L,
                        3102L,
                        2,
                        ExchangeConfigSource.ONLINE,
                        ExchangeVersionStatus.DRAFT,
                        "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                        true
                ));

        mockMvc.perform(post("/api/v1/data-exchange/data-sources/3001/versions")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "databaseType": "POSTGRESQL",
                                  "credentialMode": "CONFIG_REF",
                                  "configRef": "reporting-ref",
                                  "connectionConfig": {
                                    "host": "db.internal",
                                    "port": 5432,
                                    "database": "reporting"
                                  },
                                  "resourcePolicy": {
                                    "tables": ["customer"]
                                  },
                                  "tenantIsolationMode": "SQL_GUARD"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("3102"))
                .andExpect(jsonPath("$.data.credentialsConfigured").value(true))
                .andExpect(jsonPath("$.data.username").doesNotExist())
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.secretCiphertext").doesNotExist())
                .andExpect(jsonPath("$.data.secretIv").doesNotExist());

        ArgumentCaptor<DataSourceApplicationService.CreateDataSourceDraft> captor =
                ArgumentCaptor.forClass(DataSourceApplicationService.CreateDataSourceDraft.class);
        verify(dataSourceApplicationService).createDraft(any(), eq(3001L), captor.capture());
        assertThat(captor.getValue().configRef()).isEqualTo("reporting-ref");
        assertThat(captor.getValue().connectionConfigJson()).contains("\"host\":\"db.internal\"");
    }

    @Test
    void createsManagedDatabaseVersionWithLosslessCredentialReferenceWithoutReturningSecrets() throws Exception {
        when(dataSourceApplicationService.createDraft(any(), eq(3001L), any(), eq(9007199254740993L)))
                .thenReturn(new VersionView(
                        ExchangeResourceType.DATA_SOURCE,
                        3001L,
                        3105L,
                        3,
                        ExchangeConfigSource.ONLINE,
                        ExchangeVersionStatus.DRAFT,
                        "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
                        true
                ));

        mockMvc.perform(post("/api/v1/data-exchange/data-sources/3001/versions")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "databaseType": "POSTGRESQL",
                                  "credentialMode": "MANAGED",
                                  "credentialId": "9007199254740993",
                                  "connectionConfig": {
                                    "host": "db.internal",
                                    "port": 5432,
                                    "database": "reporting",
                                    "sslMode": "DISABLE"
                                  },
                                  "resourcePolicy": {
                                    "schemas": ["public"],
                                    "statementTimeout": 30000,
                                    "fetchSize": 500
                                  },
                                  "tenantIsolationMode": "SQL_GUARD"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("3105"))
                .andExpect(jsonPath("$.data.credentialsConfigured").value(true))
                .andExpect(jsonPath("$.data.username").doesNotExist())
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.credentialPlaintext").doesNotExist())
                .andExpect(jsonPath("$.data.secretCiphertext").doesNotExist())
                .andExpect(jsonPath("$.data.secretIv").doesNotExist());

        ArgumentCaptor<DataSourceApplicationService.CreateDataSourceDraft> captor =
                ArgumentCaptor.forClass(DataSourceApplicationService.CreateDataSourceDraft.class);
        verify(dataSourceApplicationService).createDraft(any(), eq(3001L), captor.capture(), eq(9007199254740993L));
        assertThat(captor.getValue().credentialMode()).isEqualTo(CredentialMode.MANAGED);
        assertThat(captor.getValue().credentialEnvelope()).isNull();
        assertThat(captor.getValue().connectionConfigJson()).contains("\"host\":\"db.internal\"");
    }

    @Test
    void rejectsLegacyPlaintextAndNumericCredentialId() throws Exception {
        mockMvc.perform(post("/api/v1/data-exchange/data-sources/3001/versions")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"databaseType":"POSTGRESQL","credentialMode":"ENCRYPTED_DB",
                                "credentialPlaintext":{"username":"synthetic","password":"synthetic"},
                                "tenantIsolationMode":"SQL_GUARD"}
                                """))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/data-exchange/data-sources/3001/versions")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"databaseType":"POSTGRESQL","credentialMode":"MANAGED","credentialId":9007199254740993,
                                "tenantIsolationMode":"SQL_GUARD"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listsDataSourceConfigRefsWithoutExposingConnectionSecrets() throws Exception {
        mockMvc.perform(get("/api/v1/data-exchange/data-source-config-refs")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].label").value("当前系统数据库"))
                .andExpect(jsonPath("$.data[0].configRef").value("saasforge.data-exchange.sources.current"))
                .andExpect(jsonPath("$.data[0].current").value(true))
                .andExpect(jsonPath("$.data[0].databaseType").value("POSTGRESQL"))
                .andExpect(jsonPath("$.data[0].host").doesNotExist())
                .andExpect(jsonPath("$.data[0].username").doesNotExist())
                .andExpect(jsonPath("$.data[0].password").doesNotExist());
    }

    @Test
    void readsSanitizedDataSourceVersionDetailForPrefillAndInspection() throws Exception {
        when(dataSourceApplicationService.getVersionDetail(any(), eq(3101L)))
                .thenReturn(new DataSourceApplicationService.VersionDetail(publishedConfigRefVersion(), true));

        mockMvc.perform(get("/api/v1/data-exchange/data-source-versions/3101")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("3101"))
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.data.databaseType").value("POSTGRESQL"))
                .andExpect(jsonPath("$.data.credentialMode").value("CONFIG_REF"))
                .andExpect(jsonPath("$.data.configRef").value("saasforge.data-exchange.sources.current"))
                .andExpect(jsonPath("$.data.connectionConfig.host").value("db.internal"))
                .andExpect(jsonPath("$.data.resourcePolicy.tables[0]").value("public.sys_user"))
                .andExpect(jsonPath("$.data.resourcePolicy.views[0]").value("public.active_user"))
                .andExpect(jsonPath("$.data.tenantIsolationMode").value("SQL_GUARD"))
                .andExpect(jsonPath("$.data.credentialEnvelope").doesNotExist())
                .andExpect(jsonPath("$.data.username").doesNotExist())
                .andExpect(jsonPath("$.data.password").doesNotExist());

        verify(dataSourceApplicationService).getVersionDetail(any(), eq(3101L));
    }

    @Test
    void testsDataSourceVersionThroughApplicationServiceWithResultMessage() throws Exception {
        when(dataSourceApplicationService.testConnection(any(), eq(3101L))).thenReturn(
                DataSourceConnectionTestResult.succeeded(3101L, "连接测试成功")
        );

        mockMvc.perform(post("/api/v1/data-exchange/data-source-versions/3101/test")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("3101"))
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.message").value("连接测试成功"));

        verify(dataSourceApplicationService).testConnection(any(), eq(3101L));
    }

    @Test
    void retiresAndSecurityRevokesDataSourceVersionsThroughBearerOnlyApprovalActions() throws Exception {
        VersionView archived = new VersionView(
                ExchangeResourceType.DATA_SOURCE,
                3001L,
                3101L,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeVersionStatus.ARCHIVED,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        );
        when(approvalService.retire(any(), eq(ExchangeResourceType.DATA_SOURCE), eq(3101L), eq("offline")))
                .thenReturn(archived);
        when(approvalService.securityRevoke(any(), eq(ExchangeResourceType.DATA_SOURCE), eq(3101L)))
                .thenReturn(archived);

        mockMvc.perform(post("/api/v1/data-exchange/data-source-versions/3101/retire")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"offline\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("3101"));
        mockMvc.perform(post("/api/v1/data-exchange/data-source-versions/3101/security-revoke")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("3101"));
        mockMvc.perform(post("/api/v1/data-exchange/data-source-versions/3101/security-revoke"))
                .andExpect(status().isUnauthorized());

        verify(approvalService).retire(any(), eq(ExchangeResourceType.DATA_SOURCE), eq(3101L), eq("offline"));
        verify(approvalService).securityRevoke(any(), eq(ExchangeResourceType.DATA_SOURCE), eq(3101L));
    }

    @Test
    void grantsPlatformDataSourceToCurrentTenantForBiCatalogVisibility() throws Exception {
        mockMvc.perform(post("/api/v1/data-exchange/data-sources/3001/grants/current-tenant")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());

        verify(dataSourceApplicationService).grantPlatformDataSource(any(), eq(3001L), eq(1L));
    }

    private static ExchangeDataSource dataSource() {
        return new ExchangeDataSource(3001L, 1L, "tenant-reporting", MetadataScope.TENANT, 1L, 3101L, true, Instant.parse("2026-07-15T08:00:00Z"), Instant.parse("2026-07-15T08:00:00Z"));
    }

    private static ExchangeDataSource unpublishedDataSource() {
        return new ExchangeDataSource(3001L, 1L, "tenant-reporting", MetadataScope.TENANT, 1L, null, true, Instant.parse("2026-07-15T08:00:00Z"), Instant.parse("2026-07-15T08:00:00Z"));
    }

    private static ExchangeDataSourceVersion publishedConfigRefVersion() {
        return ExchangeDataSourceVersion.draft(
                3101L,
                3001L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.current",
                "{\"database\":\"reporting\",\"host\":\"db.internal\",\"port\":5432}",
                "{\"schemas\":[\"public\"],\"tables\":[\"public.sys_user\"],"
                        + "\"views\":[\"public.active_user\"],\"statementTimeout\":30000,\"fetchSize\":500}",
                TenantIsolationMode.SQL_GUARD,
                7001L,
                Instant.parse("2026-07-15T08:00:00Z")
        ).submit(7002L, Instant.parse("2026-07-15T08:01:00Z"))
                .approve(7003L, Instant.parse("2026-07-15T08:02:00Z"));
    }
}
