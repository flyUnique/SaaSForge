package io.saasforge.dataexchange.application;

import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.security.DataScopeType;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeManagementMutationTest {

    private static final Long TENANT_ID = 101L;
    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void managementServicesCreateAndReadResourcesUsingTrustedContext() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        DataSourceApplicationService sourceService = new DataSourceApplicationService(
                dataSources, () -> 3001L, CLOCK
        );
        ExchangeQueryApplicationService queryService = new ExchangeQueryApplicationService(
                queries, dataSources, () -> 2001L, CLOCK,
        () -> org.mockito.Mockito.mock(io.saasforge.dataexchange.application.query.QueryVersionBindingService.class));
        ExchangeTemplateApplicationService templateService = new ExchangeTemplateApplicationService(
                templates, queries, () -> 4001L, CLOCK
        );
        when(dataSources.page(any())).thenReturn(new io.saasforge.dataexchange.application.datasource.ExchangeDataSourcePage(
                List.of(platformDataSource()), 1, 1, 20
        ));
        when(queries.page(any())).thenReturn(new io.saasforge.dataexchange.application.query.ExchangeQueryPage(
                List.of(platformQuery()), 1, 1, 20
        ));
        when(templates.page(any())).thenReturn(new io.saasforge.dataexchange.application.template.ExchangeTemplatePage(
                List.of(platformTemplate()), 1, 1, 20
        ));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, 3001L)).thenReturn(Optional.of(
                io.saasforge.dataexchange.domain.datasource.ExchangeDataSource.create(3001L, APP_ID, "tenant-source", MetadataScope.TENANT, TENANT_ID, NOW)
        ));
        when(queries.findForManagement(APP_ID, TENANT_ID, 2001L)).thenReturn(Optional.of(
                ExchangeQuery.create(2001L, APP_ID, "tenant-query", MetadataScope.TENANT, TENANT_ID, NOW)
        ));
        when(templates.findForManagement(APP_ID, TENANT_ID, 4001L)).thenReturn(Optional.of(
                ExchangeTemplate.create(4001L, APP_ID, "tenant-template", ExchangeDirection.EXPORT, MetadataScope.TENANT, TENANT_ID, NOW)
        ));

        var source = sourceService.create(
                admin(ExchangePermissionCodes.DATA_SOURCE_CREATE),
                new DataSourceApplicationService.CreateDataSourceCommand(
                        "tenant-source",
                        MetadataScope.TENANT
                )
        );
        var query = queryService.create(
                admin(ExchangePermissionCodes.QUERY_CREATE),
                new ExchangeQueryApplicationService.CreateQueryCommand(
                        "tenant-query",
                        MetadataScope.TENANT
                )
        );
        var template = templateService.create(
                admin(ExchangePermissionCodes.TEMPLATE_CREATE),
                new ExchangeTemplateApplicationService.CreateTemplateCommand(
                        "tenant-template",
                        ExchangeDirection.EXPORT,
                        MetadataScope.TENANT
                )
        );

        assertThat(source.tenantId()).isEqualTo(TENANT_ID);
        assertThat(query.tenantId()).isEqualTo(TENANT_ID);
        assertThat(template.tenantId()).isEqualTo(TENANT_ID);
        sourceService.page(admin(ExchangePermissionCodes.DATA_SOURCE_READ), "source", true, 1, 20);
        queryService.page(admin(ExchangePermissionCodes.QUERY_READ), "query", true, 1, 20);
        templateService.page(admin(ExchangePermissionCodes.TEMPLATE_READ), "template", true, 1, 20);
        sourceService.get(admin(ExchangePermissionCodes.DATA_SOURCE_READ), 3001L);
        queryService.get(admin(ExchangePermissionCodes.QUERY_READ), 2001L);
        templateService.get(admin(ExchangePermissionCodes.TEMPLATE_READ), 4001L);

        verify(dataSources).saveDataSource(eq(APP_ID), org.mockito.ArgumentMatchers.argThat(value ->
                value.tenantId().equals(TENANT_ID)
                        && value.scope() == MetadataScope.TENANT
                        && value.dataSourceCode().equals("tenant-source")
        ));
        verify(queries).saveQuery(eq(APP_ID), org.mockito.ArgumentMatchers.argThat(value ->
                value.tenantId().equals(TENANT_ID)
                        && value.scope() == MetadataScope.TENANT
                        && value.queryCode().equals("tenant-query")
        ));
        verify(templates).saveTemplate(eq(APP_ID), org.mockito.ArgumentMatchers.argThat(value ->
                value.tenantId().equals(TENANT_ID)
                        && value.scope() == MetadataScope.TENANT
                        && value.templateCode().equals("tenant-template")
        ));
    }

    @Test
    void platformDataSourceCreateReturnsExistingResourceForTheSameCode() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        when(dataSources.findAppSharedByCode(APP_ID, "CURRENT_APP_DB")).thenReturn(Optional.of(platformDataSource()));
        DataSourceApplicationService sourceService = new DataSourceApplicationService(
                dataSources, () -> 9001L, CLOCK
        );

        var dataSource = sourceService.create(
                superAdmin(ExchangePermissionCodes.DATA_SOURCE_CREATE),
                new DataSourceApplicationService.CreateDataSourceCommand(
                        "CURRENT_APP_DB",
                        MetadataScope.APP
                )
        );

        assertThat(dataSource).isEqualTo(platformDataSource());
        verify(dataSources, never()).saveDataSource(any(), any());
    }

    @Test
    void superAdminDataSourcePageIncludesUngraftedPlatformSourcesForManagementRecovery() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        DataSourceApplicationService sourceService = new DataSourceApplicationService(
                dataSources, () -> 9001L, CLOCK
        );
        when(dataSources.page(any())).thenReturn(new io.saasforge.dataexchange.application.datasource.ExchangeDataSourcePage(
                List.of(platformDataSource()), 1, 1, 20
        ));

        sourceService.page(superAdmin(ExchangePermissionCodes.DATA_SOURCE_READ), null, null, 1, 20);

        ArgumentCaptor<io.saasforge.dataexchange.application.datasource.ExchangeDataSourcePageQuery> captor =
                ArgumentCaptor.forClass(io.saasforge.dataexchange.application.datasource.ExchangeDataSourcePageQuery.class);
        verify(dataSources).page(captor.capture());
        assertThat(captor.getValue().includePlatformForManagement()).isTrue();
    }

    @Test
    void queryDraftBuildsSecurityPolicyDigestFromPinnedDataSourceVersion() {
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeQuery query = ExchangeQuery.create(2001L, APP_ID, "tenant-query", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(10));
        ExchangeDataSourceVersion sourceVersion = ExchangeDataSourceVersion.draft(
                3101L, 3001L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, "reporting-ref",
                "{\"database\":\"reporting\",\"host\":\"db.internal\",\"port\":5432}",
                "{\"tables\":[\"reporting.record_fact\"]}", TenantIsolationMode.DATABASE_POLICY,
                7001L, NOW.minusSeconds(10)
        ).submit(7002L, NOW.minusSeconds(9)).approve(7003L, NOW.minusSeconds(8));
        when(queries.findForManagement(APP_ID, TENANT_ID, query.queryId())).thenReturn(Optional.of(query));
        when(queries.nextVersionNo(APP_ID, query.queryId())).thenReturn(1);
        when(dataSources.findVersion(APP_ID, TENANT_ID, sourceVersion.versionId()))
                .thenReturn(Optional.of(sourceVersion));
        ExchangeQueryApplicationService service = new ExchangeQueryApplicationService(
                queries, dataSources, () -> 2101L, CLOCK,
        () -> org.mockito.Mockito.mock(io.saasforge.dataexchange.application.query.QueryVersionBindingService.class));

        service.createDraft(
                admin(ExchangePermissionCodes.QUERY_CREATE), query.queryId(),
                new ExchangeQueryApplicationService.CreateQueryDraft("select record_no from reporting_record where tenant_id = :tenantId", QueryDataScope.TENANT, sourceVersion.versionId(), "{\"type\":\"object\"}", "[{\"name\":\"recordNo\",\"type\":\"string\"}]", 1000, 30, new ExchangeQueryApplicationService.SecurityScopeContractDefinition("record:record", 1, QueryScopeEnforcementMode.DATABASE_POLICY, Set.of(DataScopeType.DEPARTMENT), List.of("reporting.record_fact"), Set.of("app.tenant_id"), null, null), null)
        );

        ArgumentCaptor<io.saasforge.dataexchange.domain.query.ExchangeQueryVersion> created =
                ArgumentCaptor.forClass(io.saasforge.dataexchange.domain.query.ExchangeQueryVersion.class);
        verify(queries).createVersion(eq(APP_ID), created.capture());
        assertThat(created.getValue().securityScopeContract().dataSourceSecurityPolicyDigest())
                .isEqualTo(ExchangeDataSourceSecurityPolicyDigest.calculate(sourceVersion));
    }

    @Test
    void platformQueryDraftRequiresDedicatedPlatformDataPermissionBeforeCreatingVersion() {
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeQuery query = ExchangeQuery.create(2001L, APP_ID, "platform-query", MetadataScope.APP, null, NOW.minusSeconds(10));
        ExchangeDataSourceVersion sourceVersion = ExchangeDataSourceVersion.draft(
                3101L, 3001L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, "current-ref",
                "{\"database\":\"platform\",\"host\":\"localhost\",\"port\":5432}",
                "{\"schemas\":[\"public\"],\"tables\":[\"public.sys_user\"],"
                        + "\"statementTimeout\":30000,\"fetchSize\":500}",
                TenantIsolationMode.SQL_GUARD,
                7001L, NOW.minusSeconds(10)
        ).submit(7002L, NOW.minusSeconds(9)).approve(7003L, NOW.minusSeconds(8));
        when(queries.findAppShared(APP_ID, query.queryId())).thenReturn(Optional.of(query));
        when(dataSources.findAppSharedVersion(APP_ID, sourceVersion.versionId())).thenReturn(Optional.of(sourceVersion));
        ExchangeQueryApplicationService service = new ExchangeQueryApplicationService(
                queries, dataSources, () -> 2101L, CLOCK,
        () -> org.mockito.Mockito.mock(io.saasforge.dataexchange.application.query.QueryVersionBindingService.class));

        assertForbidden(() -> service.createDraft(
                superAdmin(ExchangePermissionCodes.QUERY_CREATE),
                query.queryId(),
                new ExchangeQueryApplicationService.CreateQueryDraft("select user_id from public.sys_user", QueryDataScope.PLATFORM, sourceVersion.versionId(), "{\"type\":\"object\"}", "[{\"name\":\"user_id\",\"type\":\"integer\"}]", 1000, 30, null, null)
        ));

        verify(queries, never()).nextVersionNo(any(), any());
        verify(queries, never()).createVersion(any(), any());
    }

    @Test
    void importTemplateDraftDoesNotRequireAnExportQueryVersion() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeTemplate template = ExchangeTemplate.create(4001L, APP_ID, "record-import-template", ExchangeDirection.IMPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(10));
        when(templates.findForManagement(APP_ID, TENANT_ID, 4001L)).thenReturn(Optional.of(template));
        when(templates.nextVersionNo(APP_ID, 4001L)).thenReturn(1);
        ExchangeTemplateApplicationService service = templateService(templates, queries);

        service.createDraft(
                admin(ExchangePermissionCodes.TEMPLATE_CREATE),
                4001L,
                new ExchangeTemplateApplicationService.CreateTemplateDraft(
                        ExchangeProcessingMode.STRICT_TEMPLATE,
                        "FILE-TEMPLATE-1",
                        null,
                        "record-import",
                        ImportCommitMode.ATOMIC,
                        ImportExecutionMode.REQUIRE_CONFIRMATION,
                        "{\"sheet\":\"Records\"}",
                        100_000,
                        300
                )
        );

        org.mockito.ArgumentCaptor<ExchangeTemplateVersion> captor =
                org.mockito.ArgumentCaptor.forClass(ExchangeTemplateVersion.class);
        verify(templates).createVersion(eq(APP_ID), captor.capture());
        assertThat(captor.getValue().queryVersionId()).isNull();
        verify(queries, never()).findVersion(any(), any(), any());
    }

    @Test
    void templateUpdateUsesExpectedDigestAndSubmittedVersionRemainsImmutable() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeTemplateVersion draft = templateDraft();
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, 4101L))
                .thenReturn(Optional.of(draft));
        when(templates.updateDraft(any(), any(), any())).thenReturn(true);
        ExchangeTemplateApplicationService service = templateService(templates, queries);

        service.updateDraft(
                admin(ExchangePermissionCodes.TEMPLATE_UPDATE),
                4101L,
                draft.contentDigest(),
                "{\"columns\":[{\"name\":\"company_no\"}]}"
        );
        verify(templates).updateDraft(eq(APP_ID), any(), eq(draft.contentDigest()));

        ExchangeTemplateVersion submitted = draft.submit(7002L, NOW.minusSeconds(5));
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, 4101L))
                .thenReturn(Optional.of(submitted));
        assertThatThrownBy(() -> service.updateDraft(
                admin(ExchangePermissionCodes.TEMPLATE_UPDATE),
                4101L,
                submitted.contentDigest(),
                "{\"columns\":[]}"
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_STATE_CONFLICT")
        );
    }

    @Test
    void enableDisableAndPlatformGrantRevocationRequirePermission() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        var platformSource = io.saasforge.dataexchange.domain.datasource.ExchangeDataSource.create(3001L, APP_ID, "platform-reporting", MetadataScope.APP, null, NOW.minusSeconds(10));
        ExchangeQuery query = ExchangeQuery.create(2001L, APP_ID, "record-export", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(10));
        ExchangeTemplate template = ExchangeTemplate.create(4001L, APP_ID, "record-export-template", ExchangeDirection.EXPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(10));
        when(dataSources.findAppShared(APP_ID, 3001L)).thenReturn(Optional.of(platformSource));
        when(queries.findForManagement(APP_ID, TENANT_ID, 2001L)).thenReturn(Optional.of(query));
        when(templates.findForManagement(APP_ID, TENANT_ID, 4001L)).thenReturn(Optional.of(template));
        when(dataSources.updateAppSharedEnabled(APP_ID, 3001L, false, NOW)).thenReturn(true);
        when(dataSources.deleteGrant(APP_ID, 3001L, 202L)).thenReturn(true);
        when(queries.updateEnabled(APP_ID, TENANT_ID, 2001L, false, NOW)).thenReturn(true);
        when(templates.updateEnabled(APP_ID, TENANT_ID, 4001L, false, NOW)).thenReturn(true);
        DataSourceApplicationService sourceService = new DataSourceApplicationService(
                dataSources, () -> 9001L, CLOCK
        );
        ExchangeQueryApplicationService queryService = new ExchangeQueryApplicationService(
                queries, dataSources, () -> 9002L, CLOCK,
        () -> org.mockito.Mockito.mock(io.saasforge.dataexchange.application.query.QueryVersionBindingService.class));
        ExchangeTemplateApplicationService templateService = new ExchangeTemplateApplicationService(
                templates, queries, () -> 9003L, CLOCK
        );

        sourceService.setEnabled(
                superAdmin(ExchangePermissionCodes.DATA_SOURCE_DISABLE),
                3001L,
                false
        );
        sourceService.revokePlatformDataSource(
                superAdmin(ExchangePermissionCodes.DATA_SOURCE_GRANT),
                3001L,
                202L
        );
        queryService.setEnabled(admin(ExchangePermissionCodes.QUERY_DISABLE), 2001L, false);
        templateService.setEnabled(admin(ExchangePermissionCodes.TEMPLATE_DISABLE), 4001L, false);

        verify(dataSources).updateAppSharedEnabled(APP_ID, 3001L, false, NOW);
        verify(dataSources).deleteGrant(APP_ID, 3001L, 202L);
        verify(queries).updateEnabled(APP_ID, TENANT_ID, 2001L, false, NOW);
        verify(templates).updateEnabled(APP_ID, TENANT_ID, 4001L, false, NOW);
    }

    @Test
    void superAdminCreatesAndUpdatesPlatformDataSourceDraftThroughExplicitPlatformPaths() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        when(dataSources.findAppShared(APP_ID, 3001L)).thenReturn(Optional.of(platformDataSource()));
        when(dataSources.nextVersionNo(APP_ID, 3001L)).thenReturn(1);
        when(dataSources.updateDraft(any(), any(), any())).thenReturn(true);
        DataSourceApplicationService service = new DataSourceApplicationService(
                dataSources,
                () -> 3101L,
                CLOCK
                );

        service.createDraft(
                superAdmin(ExchangePermissionCodes.DATA_SOURCE_CREATE),
                3001L,
                new DataSourceApplicationService.CreateDataSourceDraft(
                        "POSTGRESQL",
                        io.saasforge.dataexchange.domain.datasource.CredentialMode.CONFIG_REF,
                        "saasforge.data-exchange.sources.current",
                        null,
                        "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                        "{\"schemas\":[\"reporting\"]}",
                        io.saasforge.dataexchange.domain.datasource.TenantIsolationMode.SQL_GUARD
                )
        );
        org.mockito.ArgumentCaptor<ExchangeDataSourceVersion> versionCaptor =
                org.mockito.ArgumentCaptor.forClass(ExchangeDataSourceVersion.class);
        verify(dataSources).createVersion(eq(APP_ID), versionCaptor.capture());
        var draft = versionCaptor.getValue();
        when(dataSources.findAppSharedVersion(APP_ID, 3101L)).thenReturn(Optional.of(draft));

        VersionView updated = service.updateDraft(
                superAdmin(ExchangePermissionCodes.DATA_SOURCE_UPDATE),
                3101L,
                draft.contentDigest(),
                "{\"host\":\"db-replica.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"schemas\":[\"reporting\"]}"
        );

        assertThat(updated.contentDigest()).isNotEqualTo(draft.contentDigest());
        verify(dataSources).findAppSharedVersion(APP_ID, 3101L);
        verify(dataSources, never()).findVersionForManagement(APP_ID, TENANT_ID, 3101L);
        verify(dataSources).updateDraft(eq(APP_ID), any(), eq(draft.contentDigest()));
    }

    @Test
    void dataSourceConnectionTestUsesManagementVersionAndTesterPort() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        io.saasforge.dataexchange.domain.datasource.ExchangeDataSource source = platformDataSource();
        ExchangeDataSourceVersion version = ExchangeDataSourceVersion.draft(
                3101L, 3001L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.current",
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"schemas\":[\"public\"],\"tables\":[\"public.sys_user\"],"
                        + "\"statementTimeout\":30000,\"fetchSize\":500}",
                TenantIsolationMode.SQL_GUARD,
                7001L, NOW.minusSeconds(10)
        ).submit(7002L, NOW.minusSeconds(9));
        ExchangeDataSourceConnectionTester tester = mock(ExchangeDataSourceConnectionTester.class);
        when(dataSources.findAppSharedVersion(APP_ID, 3101L)).thenReturn(Optional.of(version));
        when(dataSources.findAppShared(APP_ID, 3001L)).thenReturn(Optional.of(source));
        when(tester.test(org.mockito.ArgumentMatchers.any(io.saasforge.dataexchange.application.port.JdbcCredentialExecution.class),
                org.mockito.ArgumentMatchers.eq(source), org.mockito.ArgumentMatchers.eq(version))).thenReturn(
                io.saasforge.dataexchange.application.datasource.DataSourceConnectionTestResult.succeeded(
                        3101L,
                        "连接测试成功"
                )
        );
        DataSourceApplicationService service = new DataSourceApplicationService(
                dataSources,
                () -> 3102L,
                CLOCK,
                tester,
                null
        );

        var result = service.testConnection(
                superAdmin(ExchangePermissionCodes.DATA_SOURCE_TEST),
                3101L
        );

        assertThat(result.status()).isEqualTo("SUCCEEDED");
        assertThat(result.message()).isEqualTo("连接测试成功");
        verify(tester).test(org.mockito.ArgumentMatchers.argThat(
                        (io.saasforge.dataexchange.application.port.JdbcCredentialExecution execution) ->
                                execution.context().appId().equals(APP_ID)
                                    && execution.operation() == io.saasforge.dataexchange.application.port.JdbcCredentialExecution.Operation.PROBE),
                org.mockito.ArgumentMatchers.eq(source), org.mockito.ArgumentMatchers.eq(version));
    }

    @Test
    void draftCreationRefusesExternalLegacyReferencesAndEnvelopes() {
        var dataSources = mock(ExchangeDataSourceRepository.class);
        when(dataSources.findAppShared(APP_ID, 3001L)).thenReturn(Optional.of(platformDataSource()));
        when(dataSources.nextVersionNo(APP_ID, 3001L)).thenReturn(2);
        var service = new DataSourceApplicationService(dataSources, () -> 3102L, CLOCK);
        var context = superAdmin(ExchangePermissionCodes.DATA_SOURCE_CREATE);
        var legacy = new DataSourceApplicationService.CreateDataSourceDraft("POSTGRESQL", CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.legacy-report", null, "{}", "{}", TenantIsolationMode.SQL_GUARD);
        assertThatThrownBy(() -> service.createDraft(context, 3001L, legacy))
                .hasMessage("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
        verify(dataSources, never()).createVersion(any(), any());
    }

    @Test
    void ordinaryTenantCannotCreateUpdateOrEnableAnyPlatformConfigurationEvenWithPermissions() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        when(dataSources.findAppShared(APP_ID, 3001L)).thenReturn(Optional.of(platformDataSource()));
        when(queries.findAppShared(APP_ID, 2001L)).thenReturn(Optional.of(platformQuery()));
        when(templates.findAppShared(APP_ID, 4001L)).thenReturn(Optional.of(platformTemplate()));
        DataSourceApplicationService sourceService = new DataSourceApplicationService(
                dataSources, () -> 9001L, CLOCK
        );
        ExchangeQueryApplicationService queryService = new ExchangeQueryApplicationService(
                queries, dataSources, () -> 9002L, CLOCK,
        () -> org.mockito.Mockito.mock(io.saasforge.dataexchange.application.query.QueryVersionBindingService.class));
        ExchangeTemplateApplicationService templateService = new ExchangeTemplateApplicationService(
                templates, queries, () -> 9003L, CLOCK
        );

        assertNotFound(() -> sourceService.createDraft(
                admin(ExchangePermissionCodes.DATA_SOURCE_CREATE),
                3001L,
                new DataSourceApplicationService.CreateDataSourceDraft(
                        "POSTGRESQL",
                        io.saasforge.dataexchange.domain.datasource.CredentialMode.CONFIG_REF,
                        "saasforge.data-exchange.sources.current",
                        null,
                        "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                        "{\"schemas\":[\"reporting\"]}",
                        io.saasforge.dataexchange.domain.datasource.TenantIsolationMode.SQL_GUARD
                )
        ));
        assertNotFound(() -> sourceService.updateDraft(
                admin(ExchangePermissionCodes.DATA_SOURCE_UPDATE), 3101L, "digest", "{}", "{}"
        ));
        assertNotFound(() -> sourceService.setEnabled(
                admin(ExchangePermissionCodes.DATA_SOURCE_DISABLE), 3001L, false
        ));
        assertNotFound(() -> queryService.createDraft(
                admin(ExchangePermissionCodes.QUERY_CREATE),
                2001L,
                new ExchangeQueryApplicationService.CreateQueryDraft("select 1", io.saasforge.dataexchange.domain.query.QueryDataScope.PLATFORM, 3101L, "{\"type\":\"object\"}", "{\"type\":\"array\"}", 1000, 30, null, null)
        ));
        assertNotFound(() -> queryService.updateDraft(
                admin(ExchangePermissionCodes.QUERY_UPDATE), 2101L, "digest", "select 2"
        ));
        assertNotFound(() -> queryService.setEnabled(
                admin(ExchangePermissionCodes.QUERY_DISABLE), 2001L, false
        ));
        assertNotFound(() -> templateService.createDraft(
                admin(ExchangePermissionCodes.TEMPLATE_CREATE),
                4001L,
                new ExchangeTemplateApplicationService.CreateTemplateDraft(
                        ExchangeProcessingMode.DIRECT_WRITE,
                        null,
                        2101L,
                        null,
                        null,
                        null,
                        "{\"columns\":[]}",
                        1000,
                        60
                )
        ));
        assertNotFound(() -> templateService.updateDraft(
                admin(ExchangePermissionCodes.TEMPLATE_UPDATE), 4101L, "digest", "{}"
        ));
        assertNotFound(() -> templateService.setEnabled(
                admin(ExchangePermissionCodes.TEMPLATE_DISABLE), 4001L, false
        ));

        verify(dataSources, never()).findAppShared(any(), any());
        verify(dataSources, never()).findAppSharedVersion(any(), any());
        verify(queries, never()).findAppShared(any(), any());
        verify(queries, never()).findAppSharedVersion(any(), any());
        verify(templates, never()).findAppShared(any(), any());
        verify(templates, never()).findAppSharedVersion(any(), any());
        verify(dataSources, never()).updateAppSharedEnabled(any(), any(), anyBoolean(), any());
        verify(queries, never()).updateAppSharedEnabled(any(), any(), anyBoolean(), any());
        verify(templates, never()).updateAppSharedEnabled(any(), any(), anyBoolean(), any());
    }

    @Test
    void grantRevokeAndEnableFailuresPreserveErrorContracts() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        when(dataSources.findAppShared(APP_ID, 3001L)).thenReturn(Optional.of(platformDataSource()));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, 3002L)).thenReturn(Optional.of(
                io.saasforge.dataexchange.domain.datasource.ExchangeDataSource.create(3002L, APP_ID, "tenant-source", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(10))
        ));
        when(dataSources.updateEnabled(APP_ID, TENANT_ID, 3002L, false, NOW))
                .thenThrow(new IllegalStateException("repository unavailable"));
        when(dataSources.deleteGrant(APP_ID, 3001L, 202L)).thenReturn(false);
        when(templates.findForManagement(APP_ID, TENANT_ID, 4001L)).thenReturn(Optional.of(tenantTemplate()));
        when(templates.updateEnabled(APP_ID, TENANT_ID, 4001L, false, NOW)).thenReturn(false);

        DataSourceApplicationService sourceService = new DataSourceApplicationService(
                dataSources, () -> 9001L, CLOCK
        );
        ExchangeQueryApplicationService queryService = new ExchangeQueryApplicationService(
                queries, dataSources, () -> 9002L, CLOCK,
        () -> org.mockito.Mockito.mock(io.saasforge.dataexchange.application.query.QueryVersionBindingService.class));
        ExchangeTemplateApplicationService templateService = new ExchangeTemplateApplicationService(
                templates, queries, () -> 9003L, CLOCK
        );

        assertForbidden(() -> sourceService.grantPlatformDataSource(
                admin(ExchangePermissionCodes.DATA_SOURCE_GRANT), 3001L, 202L
        ));
        assertThatThrownBy(() -> sourceService.grantPlatformDataSource(
                superAdmin(ExchangePermissionCodes.DATA_SOURCE_GRANT), 3002L, 202L
        )).isInstanceOf(ExchangeConfigurationException.class);
        assertThatThrownBy(() -> sourceService.revokePlatformDataSource(
                superAdmin(ExchangePermissionCodes.DATA_SOURCE_GRANT), 3001L, 202L
        )).isInstanceOf(ExchangeConfigurationException.class);
        assertThatThrownBy(() -> queryService.setEnabled(
                admin(ExchangePermissionCodes.QUERY_DISABLE), 9999L, false
        )).isInstanceOf(ExchangeConfigurationException.class);
        assertForbidden(() -> queryService.setEnabled(admin(), 9999L, false));
        assertThatThrownBy(() -> templateService.setEnabled(
                admin(ExchangePermissionCodes.TEMPLATE_DISABLE), 4001L, false
        )).isInstanceOf(ExchangeConfigurationException.class);
        assertThatThrownBy(() -> sourceService.setEnabled(
                admin(ExchangePermissionCodes.DATA_SOURCE_DISABLE), 3002L, false
        )).isInstanceOf(IllegalStateException.class)
                .hasMessage("repository unavailable");

    }

    @Test
    void grantingAlreadyGrantedPlatformDataSourceIsIdempotent() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        when(dataSources.findAppShared(APP_ID, 3001L)).thenReturn(Optional.of(platformDataSource()));
        when(dataSources.hasActiveGrant(APP_ID, 3001L, 202L)).thenReturn(true);
        DataSourceApplicationService service = new DataSourceApplicationService(
                dataSources,
                () -> 9001L,
                CLOCK
                );

        service.grantPlatformDataSource(
                superAdmin(ExchangePermissionCodes.DATA_SOURCE_GRANT),
                3001L,
                202L
        );

        verify(dataSources, never()).saveGrant(any());
    }

    @Test
    void crossTenantAndMissingPermissionMutationsAreIndistinguishableOrForbidden() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        DataSourceApplicationService service = new DataSourceApplicationService(
                dataSources,
                () -> 9001L,
                CLOCK
                );

        assertThatThrownBy(() -> service.setEnabled(
                admin(ExchangePermissionCodes.DATA_SOURCE_DISABLE),
                9999L,
                false
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_NOT_FOUND")
        );
        assertThatThrownBy(() -> service.revokePlatformDataSource(
                admin(),
                3001L,
                202L
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_FORBIDDEN")
        );
        verify(dataSources, never()).deleteGrant(any(), any(), any());
    }

    private static final class RecordingTransactionManager implements PlatformTransactionManager {

        private final List<Integer> propagationBehaviors = new ArrayList<>();
        private int commitCount;

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            propagationBehaviors.add(definition.getPropagationBehavior());
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            commitCount++;
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }

    private static ExchangeTemplateApplicationService templateService(
            ExchangeTemplateRepository templates,
            ExchangeQueryRepository queries
    ) {
        return new ExchangeTemplateApplicationService(
                templates,
                queries,
                () -> 4102L,
                CLOCK
                );
    }

    private static ExchangeTemplateVersion templateDraft() {
        return ExchangeTemplateVersion.draft(
                4101L,
                4001L,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                2101L,
                null,
                null,
                null,
                "{\"columns\":[{\"name\":\"record_no\"}]}",
                1000,
                60,
                7001L,
                NOW.minusSeconds(10)
        );
    }

    private static SecurityContext admin(String... permissions) {
        return adminWithRoles(Set.of(), permissions);
    }

    private static SecurityContext superAdmin(String... permissions) {
        return adminWithRoles(Set.of(SecurityRoles.SUPER_ADMIN), permissions);
    }

    private static SecurityContext adminWithRoles(Set<String> roles, String... permissions) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                roles,
                Set.of(permissions),
                List.<SecurityDataScope>of(),
                "11111111111111111111111111111111"
        );
    }

    private static io.saasforge.dataexchange.domain.datasource.ExchangeDataSource platformDataSource() {
        return io.saasforge.dataexchange.domain.datasource.ExchangeDataSource.create(3001L, APP_ID, "platform-reporting", MetadataScope.APP, null, NOW.minusSeconds(10));
    }

    private static ExchangeQuery platformQuery() {
        return ExchangeQuery.create(2001L, APP_ID, "platform-query", MetadataScope.APP, null, NOW.minusSeconds(10));
    }

    private static ExchangeTemplate platformTemplate() {
        return ExchangeTemplate.create(4001L, APP_ID, "platform-template", ExchangeDirection.EXPORT, MetadataScope.APP, null, NOW.minusSeconds(10));
    }

    private static ExchangeTemplate tenantTemplate() {
        return ExchangeTemplate.create(4001L, APP_ID, "tenant-template", ExchangeDirection.EXPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(10));
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_FORBIDDEN")
        );
    }

    private static void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_NOT_FOUND")
        );
    }

}
