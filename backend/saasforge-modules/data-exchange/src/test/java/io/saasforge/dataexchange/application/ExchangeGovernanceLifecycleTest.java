package io.saasforge.dataexchange.application;

import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.template.DirectWriteTemplateDefinitionValidator;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static io.saasforge.dataexchange.application.common.ExchangeResourceType.DATA_SOURCE;
import static io.saasforge.dataexchange.application.common.ExchangeResourceType.QUERY;
import static io.saasforge.dataexchange.application.common.ExchangeResourceType.TEMPLATE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeGovernanceLifecycleTest {

    private static final Long TENANT_ID = 101L;
    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    @Test
    void queryApprovalCasFailurePreservesPendingVersion() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        io.saasforge.dataexchange.domain.query.ExchangeQueryVersion pending =
                io.saasforge.dataexchange.domain.query.ExchangeQueryVersion.draft(2101L, 2001L, 1, ExchangeConfigSource.ONLINE, "select record_no from reporting_record", QueryDataScope.PLATFORM, 3001L, 3101L, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", null, "{\"type\":\"object\"}", "{\"columns\":[{\"name\":\"record_no\"}]}", 1000, 30, 7001L, NOW.minusSeconds(20)).submit(7002L, NOW.minusSeconds(5));
        io.saasforge.dataexchange.domain.query.ExchangeQuery query =
                io.saasforge.dataexchange.domain.query.ExchangeQuery.create(2001L, APP_ID, "record-export", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(30));
        when(queries.findVersionForManagement(APP_ID, TENANT_ID, 2101L))
                .thenReturn(Optional.of(pending));
        when(queries.findForManagement(APP_ID, TENANT_ID, 2001L)).thenReturn(Optional.of(query));
        when(queries.transitionVersion(any(), any(), any(), any())).thenReturn(true);
        ExchangeApprovalService service = new ExchangeApprovalService(
                dataSources,
                queries,
                templates,
                new DirectWriteTemplateDefinitionValidator(),

               Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> service.approve(
                admin(8001L, ExchangePermissionCodes.QUERY_APPROVE),
                QUERY,
                2101L
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_CONCURRENT_MODIFICATION")
        );
    }

    @Test
    void dataSourceAndTemplateParticipantsCannotApprove() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeDataSourceVersion sourcePending = sourceDraft().submit(7002L, NOW.minusSeconds(5));
        ExchangeTemplateVersion templatePending = templateDraft(
                ExchangeProcessingMode.DIRECT_WRITE
        ).submit(7002L, NOW.minusSeconds(5));
        when(dataSources.findVersionForManagement(APP_ID, TENANT_ID, 3101L))
                .thenReturn(Optional.of(sourcePending));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, 3001L))
                .thenReturn(Optional.of(source(null)));
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, 4101L))
                .thenReturn(Optional.of(templatePending));
        when(templates.findForManagement(APP_ID, TENANT_ID, 4001L))
                .thenReturn(Optional.of(template(null)));
        ExchangeApprovalService service = service(dataSources, templates);

        assertThatThrownBy(() -> service.approve(
                admin(7001L, ExchangePermissionCodes.DATA_SOURCE_APPROVE),
                DATA_SOURCE,
                3101L
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_SELF_APPROVAL_FORBIDDEN")
        );
        assertThatThrownBy(() -> service.approve(
                admin(7002L, ExchangePermissionCodes.TEMPLATE_APPROVE),
                TEMPLATE,
                4101L
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_SELF_APPROVAL_FORBIDDEN")
        );
    }

    @Test
    void superAdminCanApproveOwnSubmittedDataSource() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeDataSourceVersion sourcePending = sourceDraft().submit(7001L, NOW.minusSeconds(5));
        when(dataSources.findVersionForManagement(APP_ID, TENANT_ID, 3101L))
                .thenReturn(Optional.of(sourcePending));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, 3001L))
                .thenReturn(Optional.of(source(null)));
        when(dataSources.transitionVersion(any(), any(), any(), any())).thenReturn(true);
        when(dataSources.compareAndSetCurrentPublishedVersion(
                APP_ID,
                TENANT_ID,
                3001L,
                null,
                3101L,
                NOW
        )).thenReturn(true);

        VersionView published = service(dataSources, templates).approve(
                superAdmin(7001L),
                DATA_SOURCE,
                3101L
        );

        assertThat(published.status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
    }

    @Test
    void rejectedDataSourceAndTemplateVersionsRemainTerminal() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeDataSourceVersion sourcePending = sourceDraft().submit(7002L, NOW.minusSeconds(5));
        ExchangeDataSourceVersion sourceRejected = sourcePending.reject(8001L, NOW);
        ExchangeTemplateVersion templatePending = templateDraft(
                ExchangeProcessingMode.DIRECT_WRITE
        ).submit(7002L, NOW.minusSeconds(5));
        ExchangeTemplateVersion templateRejected = templatePending.reject(8001L, NOW);
        when(dataSources.findVersionForManagement(APP_ID, TENANT_ID, 3101L))
                .thenReturn(Optional.of(sourcePending), Optional.of(sourceRejected));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, 3001L))
                .thenReturn(Optional.of(source(null)));
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, 4101L))
                .thenReturn(Optional.of(templatePending), Optional.of(templateRejected));
        when(templates.findForManagement(APP_ID, TENANT_ID, 4001L))
                .thenReturn(Optional.of(template(null)));
        when(dataSources.transitionVersion(any(), any(), any(), any())).thenReturn(true);
        when(templates.transitionVersion(any(), any(), any(), any())).thenReturn(true);
        ExchangeApprovalService service = service(dataSources, templates);

        VersionView rejectedSource = service.reject(
                admin(8001L, ExchangePermissionCodes.DATA_SOURCE_APPROVE),
                DATA_SOURCE,
                3101L,
                "credential reference must be rotated"
        );
        VersionView rejectedTemplate = service.reject(
                admin(8001L, ExchangePermissionCodes.TEMPLATE_APPROVE),
                TEMPLATE,
                4101L,
                "file mapping needs correction"
        );
        assertThat(rejectedSource.status()).isEqualTo(ExchangeVersionStatus.REJECTED);
        assertThat(rejectedTemplate.status()).isEqualTo(ExchangeVersionStatus.REJECTED);
        assertThatThrownBy(() -> service.archive(
                admin(8001L, ExchangePermissionCodes.DATA_SOURCE_ARCHIVE), DATA_SOURCE, 3101L
        )).isInstanceOf(ExchangeConfigurationException.class);
        assertThatThrownBy(() -> service.archive(
                admin(8001L, ExchangePermissionCodes.TEMPLATE_ARCHIVE), TEMPLATE, 4101L
        )).isInstanceOf(ExchangeConfigurationException.class);
    }

    @Test
    void archivingCurrentTemplateClearsCurrentPointerAtomically() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeTemplateVersion published = templateDraft(ExchangeProcessingMode.DIRECT_WRITE)
                .submit(7002L, NOW.minusSeconds(10))
                .approve(8001L, NOW.minusSeconds(5));
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, 4101L))
                .thenReturn(Optional.of(published));
        when(templates.findForManagement(APP_ID, TENANT_ID, 4001L))
                .thenReturn(Optional.of(template(4101L)));
        when(templates.transitionVersion(any(), any(), any(), any())).thenReturn(true);
        when(templates.compareAndSetCurrentPublishedVersion(
                APP_ID,
                TENANT_ID,
                4001L,
                4101L,
                null,
                NOW
        )).thenReturn(true);

        VersionView archived = service(
                dataSources,
                templates
                ).archive(
                admin(9001L, ExchangePermissionCodes.TEMPLATE_ARCHIVE),
                TEMPLATE,
                4101L
        );

        assertThat(archived.status()).isEqualTo(ExchangeVersionStatus.ARCHIVED);
        verify(templates).compareAndSetCurrentPublishedVersion(
                APP_ID,
                TENANT_ID,
                4001L,
                4101L,
                null,
                NOW
        );
    }

    @Test
    void approvalCasFailurePreservesPendingVersion() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeDataSourceVersion pending = sourceDraft().submit(7002L, NOW.minusSeconds(5));
        when(dataSources.findVersionForManagement(APP_ID, TENANT_ID, 3101L))
                .thenReturn(Optional.of(pending));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, 3001L))
                .thenReturn(Optional.of(source(null)));
        when(dataSources.transitionVersion(any(), any(), any(), any())).thenReturn(true);

        assertThatThrownBy(() -> service(dataSources, templates).approve(
                admin(8001L, ExchangePermissionCodes.DATA_SOURCE_APPROVE),
                DATA_SOURCE,
                3101L
        )).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_CONCURRENT_MODIFICATION")
        );
    }

    @Test
    void templateValidationFailurePreservesDraft() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeTemplateVersion draft = templateDraft(ExchangeProcessingMode.TEMPLATE_FILL);
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, 4101L))
                .thenReturn(Optional.of(draft));
        when(templates.findForManagement(APP_ID, TENANT_ID, 4001L))
                .thenReturn(Optional.of(template(null)));

        assertThatThrownBy(() -> service(dataSources, templates).submit(
                admin(7002L, ExchangePermissionCodes.TEMPLATE_SUBMIT),
                TEMPLATE,
                4101L
        )).isInstanceOf(ExchangeConfigurationException.class);
    }

    @Test
    void ordinaryTenantCannotReachPlatformQueryLifecycleThroughGuessedVersionIds() {
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        when(queries.findAppSharedVersion(any(), any())).thenReturn(Optional.of(queryDraft(2101L)));
        when(queries.findAppShared(any(), any())).thenReturn(Optional.of(platformQuery(null)));
        ExchangeApprovalService service = new ExchangeApprovalService(
                mock(ExchangeDataSourceRepository.class),
                queries,
                mock(ExchangeTemplateRepository.class),
                new DirectWriteTemplateDefinitionValidator(),

               Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertNotFound(() -> service.submit(
                admin(8001L, ExchangePermissionCodes.QUERY_SUBMIT), QUERY, 2101L
        ));
        assertNotFound(() -> service.approve(
                admin(8001L, ExchangePermissionCodes.QUERY_APPROVE), QUERY, 2102L
        ));
        assertNotFound(() -> service.reject(
                admin(8001L, ExchangePermissionCodes.QUERY_APPROVE), QUERY, 2103L, "reject"
        ));
        assertNotFound(() -> service.archive(
                admin(8001L, ExchangePermissionCodes.QUERY_ARCHIVE), QUERY, 2104L
        ));

        verify(queries, never()).findAppSharedVersion(any(), any());
        verify(queries, never()).findAppShared(any(), any());
    }

    @Test
    void superAdminUsesExplicitPlatformPathsForAllQueryLifecycleMutations() {
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        var draft = queryDraft(2101L);
        var approvalCandidate = queryDraft(2102L).submit(7002L, NOW.minusSeconds(5));
        var rejectionCandidate = queryDraft(2103L).submit(7002L, NOW.minusSeconds(5));
        var published = queryDraft(2104L)
                .submit(7002L, NOW.minusSeconds(10))
                .approve(8001L, NOW.minusSeconds(5));
        when(queries.findAppSharedVersion(APP_ID, 2101L)).thenReturn(Optional.of(draft));
        when(queries.findAppSharedVersion(APP_ID, 2102L)).thenReturn(Optional.of(approvalCandidate));
        when(queries.findAppSharedVersion(APP_ID, 2103L)).thenReturn(Optional.of(rejectionCandidate));
        when(queries.findAppSharedVersion(APP_ID, 2104L)).thenReturn(Optional.of(published));
        when(queries.findAppShared(APP_ID, 2001L)).thenReturn(
                Optional.of(platformQuery(null)),
                Optional.of(platformQuery(null)),
                Optional.of(platformQuery(null)),
                Optional.of(platformQuery(2104L))
        );
        when(queries.transitionVersion(any(), any(), any(), any())).thenReturn(true);
        when(queries.compareAndSetAppSharedCurrentPublishedVersion(
                APP_ID,
                2001L, null, 2102L, NOW
        )).thenReturn(true);
        when(queries.compareAndSetAppSharedCurrentPublishedVersion(
                APP_ID,
                2001L, 2104L, null, NOW
        )).thenReturn(true);
        ExchangeApprovalService service = new ExchangeApprovalService(
                mock(ExchangeDataSourceRepository.class),
                queries,
                mock(ExchangeTemplateRepository.class),
                new DirectWriteTemplateDefinitionValidator(),

               Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThat(service.submit(superAdmin(8001L), QUERY, 2101L).status())
                .isEqualTo(ExchangeVersionStatus.PENDING_REVIEW);
        assertThat(service.approve(superAdmin(8001L), QUERY, 2102L).status())
                .isEqualTo(ExchangeVersionStatus.PUBLISHED);
        assertThat(service.reject(superAdmin(8001L), QUERY, 2103L, "reject").status())
                .isEqualTo(ExchangeVersionStatus.REJECTED);
        assertThat(service.archive(superAdmin(9001L), QUERY, 2104L).status())
                .isEqualTo(ExchangeVersionStatus.ARCHIVED);

        verify(queries, never()).findVersionForManagement(any(), any(), any());
        verify(queries, never()).findForManagement(any(), any(), any());
        verify(queries).compareAndSetAppSharedCurrentPublishedVersion(APP_ID, 2001L, null, 2102L, NOW);
        verify(queries).compareAndSetAppSharedCurrentPublishedVersion(APP_ID, 2001L, 2104L, null, NOW);
    }

    private static ExchangeApprovalService service(
            ExchangeDataSourceRepository dataSources,
            ExchangeTemplateRepository templates
        ) {
        return new ExchangeApprovalService(
                dataSources,
                mock(ExchangeQueryRepository.class),
                templates,
                new DirectWriteTemplateDefinitionValidator(),

               Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    private static ExchangeDataSourceVersion sourceDraft() {
        return ExchangeDataSourceVersion.draft(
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
                NOW.minusSeconds(20)
        );
    }

    private static ExchangeTemplateVersion templateDraft(ExchangeProcessingMode mode) {
        return ExchangeTemplateVersion.draft(
                4101L,
                4001L,
                1,
                ExchangeConfigSource.ONLINE,
                mode,
                mode == ExchangeProcessingMode.DIRECT_WRITE
                        ? null
                        : "classpath:/templates/record.xlsx",
                2101L,
                null,
                null,
                null,
                "{\"columns\":[{\"name\":\"record_no\"}]}",
                1000,
                60,
                7001L,
                NOW.minusSeconds(20)
        );
    }

    private static ExchangeDataSource source(Long currentVersionId) {
        ExchangeDataSource source = ExchangeDataSource.create(3001L, APP_ID, "tenant-reporting", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(30));
        return currentVersionId == null ? source : source.publish(currentVersionId, NOW.minusSeconds(5));
    }

    private static ExchangeTemplate template(Long currentVersionId) {
        ExchangeTemplate template = ExchangeTemplate.create(4001L, APP_ID, "record-export-template", ExchangeDirection.EXPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(30));
        return currentVersionId == null
                ? template
                : template.publish(currentVersionId, NOW.minusSeconds(5));
    }

    private static SecurityContext admin(Long principalId, String permission) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(permission),
                List.<SecurityDataScope>of(),
                "11111111111111111111111111111111"
        );
    }

    private static SecurityContext superAdmin(Long principalId) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "Super Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(),
                List.<SecurityDataScope>of(),
                "11111111111111111111111111111111"
        );
    }

    private static io.saasforge.dataexchange.domain.query.ExchangeQuery platformQuery(
            Long currentVersionId
    ) {
        var query = io.saasforge.dataexchange.domain.query.ExchangeQuery.create(2001L, APP_ID, "platform-query", MetadataScope.APP, null, NOW.minusSeconds(30));
        return currentVersionId == null ? query : query.publish(currentVersionId, NOW.minusSeconds(5));
    }

    private static io.saasforge.dataexchange.domain.query.ExchangeQueryVersion queryDraft(
            Long versionId
    ) {
        return io.saasforge.dataexchange.domain.query.ExchangeQueryVersion.draft(versionId, 2001L, versionId.intValue(), ExchangeConfigSource.ONLINE, "select record_no from reporting_record", io.saasforge.dataexchange.domain.query.QueryDataScope.PLATFORM, 3001L, 3101L, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", null, "{\"type\":\"object\"}", "{\"columns\":[{\"name\":\"record_no\"}]}", 1000, 30, 7001L, NOW.minusSeconds(20));
    }

    private static void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(
                ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_NOT_FOUND")
        );
    }
}
