package io.saasforge.dataexchange.application;

import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService.CreateDataSourceDraft;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService.CreateQueryDraft;
import io.saasforge.dataexchange.application.template.DirectWriteTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService;
import io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService.CreateTemplateDraft;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static io.saasforge.dataexchange.application.common.ExchangeResourceType.DATA_SOURCE;
import static io.saasforge.dataexchange.application.common.ExchangeResourceType.TEMPLATE;

class ExchangeConfigurationVisibilityTest {

    private static final Long TENANT_ID = 101L;
    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    @Test
    void tenantCannotCreateQueryDraftForPlatformSourceWithoutGrant() {
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeQuery query = ExchangeQuery.create(2001L, APP_ID, "record-export", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(10));
        when(queries.findForManagement(APP_ID, TENANT_ID, 2001L)).thenReturn(Optional.of(query));
        when(queries.nextVersionNo(APP_ID, 2001L)).thenReturn(1);
        when(dataSources.findVersion(APP_ID, TENANT_ID, 3101L)).thenReturn(Optional.empty());
        ExchangeQueryApplicationService service = queryService(queries, dataSources);

        assertThatThrownBy(() -> service.createDraft(
                admin(ExchangePermissionCodes.QUERY_CREATE),
                2001L,
                new CreateQueryDraft("select record_no from reporting_record", QueryDataScope.TENANT, 3101L, "{\"type\":\"object\"}", "{\"columns\":[{\"name\":\"record_no\"}]}", 1000, 30, new ExchangeQueryApplicationService.SecurityScopeContractDefinition("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), java.util.Set.of(), "first-phase-v1", null), null)
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode()).isEqualTo("EXCHANGE_CONFIGURATION_NOT_FOUND")
        );
        verify(queries, never()).createVersion(any(), any());
    }

    @Test
    void submittedVersionCannotBeEdited() {
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeQueryVersion pending = draftQuery().submit(7002L, NOW.minusSeconds(5));
        when(queries.findVersionForManagement(APP_ID, TENANT_ID, pending.versionId()))
                .thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> queryService(queries, dataSources).updateDraft(
                admin(ExchangePermissionCodes.QUERY_UPDATE),
                pending.versionId(),
                pending.contentDigest(),
                "select company_no from reporting_company"
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_STATE_CONFLICT")
        );
        verify(queries, never()).updateDraft(any(), any(), any());
    }

    @Test
    void directWriteValidationRejectsSpreadsheetModesWithoutMutatingDraft() {
        DirectWriteTemplateDefinitionValidator validator = new DirectWriteTemplateDefinitionValidator();
        ExchangeTemplate template = ExchangeTemplate.create(4001L, APP_ID, "record-export-template", ExchangeDirection.EXPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(10));
        ExchangeTemplateVersion directWrite = templateVersion(ExchangeProcessingMode.DIRECT_WRITE, null, 2101L);
        ExchangeTemplateVersion incompleteDirectWrite = templateVersion(
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                null
        );
        ExchangeTemplateVersion templateFill = templateVersion(
                ExchangeProcessingMode.TEMPLATE_FILL,
                "template-file-code",
                2101L
        );

        assertThatCode(() -> validator.validate(template, directWrite)).doesNotThrowAnyException();
        assertThatThrownBy(() -> validator.validate(template, incompleteDirectWrite))
                .isInstanceOfSatisfying(
                        ExchangeConfigurationException.class,
                        exception -> assertThat(exception.errorCode())
                                .isEqualTo("EXCHANGE_CONFIGURATION_INVALID_DEFINITION")
                );
        assertThatThrownBy(() -> validator.validate(template, templateFill))
                .isInstanceOfSatisfying(
                        ExchangeConfigurationException.class,
                        exception -> assertThat(exception.errorCode())
                                .isEqualTo("EXCHANGE_SPREADSHEET_ADAPTER_UNAVAILABLE")
                );
        assertThat(templateFill.status()).isEqualTo(io.saasforge.dataexchange.domain.common.ExchangeVersionStatus.DRAFT);
    }

    @Test
    void tenantScopedDataSourceCannotBeGranted() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeDataSource tenantSource = ExchangeDataSource.create(3001L, APP_ID, "tenant-reporting", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(10));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, 3001L)).thenReturn(Optional.of(tenantSource));
        DataSourceApplicationService service = new DataSourceApplicationService(
                dataSources,
                () -> 9001L,
                Clock.fixed(NOW, ZoneOffset.UTC)
                );

        assertThatThrownBy(() -> service.grantPlatformDataSource(
                admin(ExchangePermissionCodes.DATA_SOURCE_GRANT),
                3001L,
                202L
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_FORBIDDEN")
        );
        verify(dataSources, never()).saveGrant(any());
    }

    @Test
    void dataSourceAndTemplateSubmissionsUseTheirOwnValidationAndTransitions() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSource source = ExchangeDataSource.create(3001L, APP_ID, "tenant-reporting", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(20));
        ExchangeDataSourceVersion sourceDraft = ExchangeDataSourceVersion.draft(
                3101L,
                3001L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "tenant-reporting-ref",
                "{\"database\":\"reporting\",\"host\":\"db.internal\",\"port\":5432}",
                "{\"schemas\":[\"reporting\"]}",
                TenantIsolationMode.SQL_GUARD,
                7001L,
                NOW.minusSeconds(10)
        );
        when(dataSources.findVersionForManagement(APP_ID, TENANT_ID, 3101L))
                .thenReturn(Optional.of(sourceDraft));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, 3001L)).thenReturn(Optional.of(source));
        when(dataSources.transitionVersion(any(), any(), any(), any())).thenReturn(true);
        ExchangeTemplate template = ExchangeTemplate.create(4001L, APP_ID, "record-export-template", ExchangeDirection.EXPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(20));
        ExchangeTemplateVersion templateDraft = templateVersion(
                ExchangeProcessingMode.TEMPLATE_FILL,
                "template-file-code",
                2101L
        );
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, 4101L))
                .thenReturn(Optional.of(templateDraft));
        when(templates.findForManagement(APP_ID, TENANT_ID, 4001L)).thenReturn(Optional.of(template));
        DirectWriteTemplateDefinitionValidator validator = new DirectWriteTemplateDefinitionValidator();
        ExchangeApprovalService approvals = new ExchangeApprovalService(
                dataSources,
                queries,
                templates,
                validator,

               Clock.fixed(NOW, ZoneOffset.UTC)
        );

        VersionView submitted = approvals.submit(
                admin(ExchangePermissionCodes.DATA_SOURCE_SUBMIT),
                DATA_SOURCE,
                3101L
        );
        assertThat(submitted.status()).isEqualTo(ExchangeVersionStatus.PENDING_REVIEW);
        assertThatThrownBy(() -> approvals.submit(
                admin(ExchangePermissionCodes.TEMPLATE_SUBMIT),
                TEMPLATE,
                4101L
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_SPREADSHEET_ADAPTER_UNAVAILABLE")
        );
        verify(templates, never()).transitionVersion(any(), any(), any(), any());
    }

    @Test
    void templateDraftCannotReferenceInvisibleQueryVersion() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeTemplate template = ExchangeTemplate.create(4001L, APP_ID, "record-export-template", ExchangeDirection.EXPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(10));
        when(templates.findForManagement(APP_ID, TENANT_ID, 4001L)).thenReturn(Optional.of(template));
        when(queries.findVersion(APP_ID, TENANT_ID, 2101L)).thenReturn(Optional.empty());
        ExchangeTemplateApplicationService service = new ExchangeTemplateApplicationService(
                templates,
                queries,
                () -> 4101L,
                Clock.fixed(NOW, ZoneOffset.UTC)
                );

        assertThatThrownBy(() -> service.createDraft(
                admin(ExchangePermissionCodes.TEMPLATE_CREATE),
                4001L,
                new CreateTemplateDraft(
                        ExchangeProcessingMode.DIRECT_WRITE,
                        null,
                        2101L,
                        null,
                        null,
                        null,
                        "{\"columns\":[{\"name\":\"record_no\"}]}",
                        1000,
                        60
                )
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_NOT_FOUND")
        );
        verify(templates, never()).createVersion(any(), any());
    }

    @Test
    void dataSourceDraftCreationAndUpdateUseVersionCasContracts() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeDataSource source = ExchangeDataSource.create(3001L, APP_ID, "tenant-reporting", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(20));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, 3001L)).thenReturn(Optional.of(source));
        when(dataSources.nextVersionNo(APP_ID, 3001L)).thenReturn(1);
        when(dataSources.updateDraft(any(), any(), any())).thenReturn(true);
        DataSourceApplicationService service = new DataSourceApplicationService(
                dataSources,
                () -> 3101L,
                Clock.fixed(NOW, ZoneOffset.UTC)
                );

        VersionView created = service.createDraft(
                admin(ExchangePermissionCodes.DATA_SOURCE_CREATE),
                3001L,
                new CreateDataSourceDraft(
                        "POSTGRESQL",
                        CredentialMode.CONFIG_REF,
                        "saasforge.data-exchange.sources.current",
                        null,
                        "{}",
                        "{\"schemas\":[\"reporting\"]}",
                        TenantIsolationMode.SQL_GUARD
                )
        );
        org.mockito.ArgumentCaptor<ExchangeDataSourceVersion> captor =
                org.mockito.ArgumentCaptor.forClass(ExchangeDataSourceVersion.class);
        verify(dataSources).createVersion(eq(APP_ID), captor.capture());
        ExchangeDataSourceVersion draft = captor.getValue();
        when(dataSources.findVersionForManagement(APP_ID, TENANT_ID, 3101L))
                .thenReturn(Optional.of(draft));
        VersionView updated = service.updateDraft(
                admin(ExchangePermissionCodes.DATA_SOURCE_UPDATE),
                3101L,
                draft.contentDigest(),
                "{}",
                "{\"schemas\":[\"reporting\"],\"fetchSize\":50}"
        );

        assertThat(created.status()).isEqualTo(ExchangeVersionStatus.DRAFT);
        assertThat(updated.contentDigest()).isNotEqualTo(draft.contentDigest());
        verify(dataSources).updateDraft(eq(APP_ID), any(), eq(draft.contentDigest()));
    }

    @Test
    void dataSourceAndTemplateApprovalsPublishWithCurrentPointerCas() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeDataSourceVersion previousSource = ExchangeDataSourceVersion.draft(
                3101L,
                3001L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "tenant-reporting-ref",
                "{\"database\":\"reporting\",\"host\":\"db.internal\",\"port\":5432}",
                "{\"schemas\":[\"reporting\"]}",
                TenantIsolationMode.SQL_GUARD,
                6001L,
                NOW.minusSeconds(100)
        ).submit(6002L, NOW.minusSeconds(90)).approve(6003L, NOW.minusSeconds(80));
        ExchangeDataSourceVersion sourceCandidate = ExchangeDataSourceVersion.draft(
                3102L,
                3001L,
                2,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "tenant-reporting-ref",
                "{\"database\":\"reporting\",\"host\":\"db-replica.internal\",\"port\":5432}",
                "{\"schemas\":[\"reporting\"]}",
                TenantIsolationMode.SQL_GUARD,
                7001L,
                NOW.minusSeconds(20)
        ).submit(7002L, NOW.minusSeconds(10));
        ExchangeDataSource source = ExchangeDataSource.create(3001L, APP_ID, "tenant-reporting", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(100)).publish(3101L, NOW.minusSeconds(80));
        when(dataSources.findVersionForManagement(APP_ID, TENANT_ID, 3102L))
                .thenReturn(Optional.of(sourceCandidate));
        when(dataSources.findVersionForManagement(APP_ID, TENANT_ID, 3101L))
                .thenReturn(Optional.of(previousSource));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, 3001L)).thenReturn(Optional.of(source));
        when(dataSources.transitionVersion(any(), any(), any(), any())).thenReturn(true);
        when(dataSources.compareAndSetCurrentPublishedVersion(
                APP_ID,
                TENANT_ID,
                3001L,
                3101L,
                3102L,
                NOW
        )).thenReturn(true);
        ExchangeTemplateVersion templateCandidate = templateVersion(
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                2101L
        ).submit(7002L, NOW.minusSeconds(5));
        ExchangeTemplate template = ExchangeTemplate.create(4001L, APP_ID, "record-export-template", ExchangeDirection.EXPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(20));
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, 4101L))
                .thenReturn(Optional.of(templateCandidate));
        when(templates.findForManagement(APP_ID, TENANT_ID, 4001L)).thenReturn(Optional.of(template));
        when(templates.transitionVersion(any(), any(), any(), any())).thenReturn(true);
        when(templates.compareAndSetCurrentPublishedVersion(
                APP_ID,
                TENANT_ID,
                4001L,
                null,
                4101L,
                NOW
        )).thenReturn(true);
        ExchangeApprovalService approvals = new ExchangeApprovalService(
                dataSources,
                queries,
                templates,
                new DirectWriteTemplateDefinitionValidator(),

               Clock.fixed(NOW, ZoneOffset.UTC)
        );

        VersionView approvedSource = approvals.approve(
                admin(ExchangePermissionCodes.DATA_SOURCE_APPROVE, 8001L),
                DATA_SOURCE,
                3102L
        );
        VersionView approvedTemplate = approvals.approve(
                admin(ExchangePermissionCodes.TEMPLATE_APPROVE, 8001L),
                TEMPLATE,
                4101L
        );

        assertThat(approvedSource.status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
        assertThat(approvedTemplate.status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
        verify(dataSources).compareAndSetCurrentPublishedVersion(
                APP_ID, TENANT_ID, 3001L, 3101L, 3102L, NOW
        );
        verify(templates).compareAndSetCurrentPublishedVersion(
                APP_ID, TENANT_ID, 4001L, null, 4101L, NOW
        );
    }

    private static ExchangeQueryApplicationService queryService(
            ExchangeQueryRepository queries,
            ExchangeDataSourceRepository dataSources
    ) {
        return new ExchangeQueryApplicationService(
                queries,
                dataSources,
                () -> 2201L,
                Clock.fixed(NOW, ZoneOffset.UTC),

        () -> org.mockito.Mockito.mock(io.saasforge.dataexchange.application.query.QueryVersionBindingService.class));
    }

    private static ExchangeQueryVersion draftQuery() {
        return ExchangeQueryVersion.draft(2101L, 2001L, 1, ExchangeConfigSource.ONLINE, "select record_no from reporting_record", QueryDataScope.TENANT, 3001L, 3101L, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "{\"columns\":[{\"name\":\"record_no\"}]}", 1000, 30, 7001L, NOW.minusSeconds(10));
    }

    private static ExchangeTemplateVersion templateVersion(
            ExchangeProcessingMode mode,
            String templateFileCode,
            Long queryVersionId
    ) {
        return ExchangeTemplateVersion.draft(
                4101L,
                4001L,
                1,
                ExchangeConfigSource.ONLINE,
                mode,
                templateFileCode,
                queryVersionId,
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

    private static SecurityContext admin(String permission) {
        return admin(permission, 7001L);
    }

    private static SecurityContext admin(String permission, Long principalId) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "Editor", "INTERNAL"),
                Set.of(),
                Set.of(permission),
                List.<SecurityDataScope>of(),
                "11111111111111111111111111111111"
        );
    }
}
