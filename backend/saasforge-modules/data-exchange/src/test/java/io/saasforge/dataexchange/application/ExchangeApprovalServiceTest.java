package io.saasforge.dataexchange.application;

import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.query.ExchangeQueryPage;
import io.saasforge.dataexchange.application.query.ExchangeQueryPageQuery;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static io.saasforge.dataexchange.application.common.ExchangeResourceType.QUERY;
import static io.saasforge.dataexchange.application.common.ExchangeResourceType.DATA_SOURCE;
import static io.saasforge.dataexchange.domain.common.ExchangeVersionStatus.ARCHIVED;
import static io.saasforge.dataexchange.domain.common.ExchangeVersionStatus.PENDING_REVIEW;
import static io.saasforge.dataexchange.domain.common.ExchangeVersionStatus.PUBLISHED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeApprovalServiceTest {

    private static final Long TENANT_ID = 101L;
    private static final Long QUERY_ID = 2001L;
    private static final Long PREVIOUS_VERSION_ID = 2101L;
    private static final Long CANDIDATE_VERSION_ID = 2102L;
    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @ParameterizedTest
    @EnumSource(ExchangeResourceType.class)
    void exactPublicationChecksEveryResourceDigestBeforeAnyStateTransition(ExchangeResourceType type) {
        var sources = mock(ExchangeDataSourceRepository.class);
        var queries = mock(ExchangeQueryRepository.class);
        var templates = mock(ExchangeTemplateRepository.class);
        switch (type) {
            case DATA_SOURCE -> {
                var version = mock(ExchangeDataSourceVersion.class);
                when(version.contentDigest()).thenReturn("current");
                when(sources.findVersionForManagement(APP_ID, TENANT_ID, CANDIDATE_VERSION_ID)).thenReturn(Optional.of(version));
            }
            case QUERY -> {
                var version = mock(ExchangeQueryVersion.class);
                when(version.contentDigest()).thenReturn("current");
                when(queries.findVersionForManagement(APP_ID, TENANT_ID, CANDIDATE_VERSION_ID)).thenReturn(Optional.of(version));
            }
            case TEMPLATE -> {
                var version = mock(ExchangeTemplateVersion.class);
                when(version.contentDigest()).thenReturn("current");
                when(templates.findVersionForManagement(APP_ID, TENANT_ID, CANDIDATE_VERSION_ID)).thenReturn(Optional.of(version));
            }
        }
        var service = new ExchangeApprovalService(sources, queries, templates,
                mock(ExchangeTemplateDefinitionValidator.class), CLOCK);
        String prefix = "data-exchange:" + type.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-') + ":";
        for (boolean approve : List.of(false, true)) {
            var caller = admin(8001L, prefix + (approve ? "approve" : "submit"));
            assertThatThrownBy(() -> {
                if (approve) service.approveExact(caller, type, CANDIDATE_VERSION_ID, "stale");
                else service.submitExact(caller, type, CANDIDATE_VERSION_ID, "stale");
            }).isInstanceOfSatisfying(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo("EXCHANGE_CONFIGURATION_CONCURRENT_MODIFICATION"));
        }
        org.mockito.Mockito.verify(sources, org.mockito.Mockito.never()).transitionVersion(any(), any(), any(), any());
        org.mockito.Mockito.verify(queries, org.mockito.Mockito.never()).transitionVersion(any(), any(), any(), any());
        org.mockito.Mockito.verify(templates, org.mockito.Mockito.never()).transitionVersion(any(), any(), any(), any());
    }

    @Test
    void exactSubmitRejectsStaleContentBeforeAdvancingDraft() {
        InMemoryQueryRepository queries = new InMemoryQueryRepository();
        queries.addQuery(ExchangeQuery.create(QUERY_ID, APP_ID, "record-export", MetadataScope.TENANT, TENANT_ID, NOW));
        var draft = version(CANDIDATE_VERSION_ID, 1, 7001L, NOW);
        queries.addVersion(draft);
        assertThatThrownBy(() -> service(queries).submitExact(
                admin(7002L, ExchangePermissionCodes.QUERY_SUBMIT), QUERY, CANDIDATE_VERSION_ID, "stale"))
                .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
        assertThat(queries.requireVersion(CANDIDATE_VERSION_ID).status()).isEqualTo(ExchangeVersionStatus.DRAFT);
    }

    @Test
    void exactApprovalRejectsStaleContentWithoutArchivingCurrentVersion() {
        InMemoryQueryRepository queries = new InMemoryQueryRepository();
        queries.addQuery(new ExchangeQuery(QUERY_ID, APP_ID, "record-export", MetadataScope.TENANT, TENANT_ID, PREVIOUS_VERSION_ID, true, NOW, NOW));
        queries.addVersion(publishedVersion());
        queries.addVersion(candidateVersion());
        assertThatThrownBy(() -> service(queries).approveExact(
                otherAdmin(), QUERY, CANDIDATE_VERSION_ID, "stale"))
                .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
        assertThat(queries.requireVersion(PREVIOUS_VERSION_ID).status()).isEqualTo(PUBLISHED);
        assertThat(queries.requireVersion(CANDIDATE_VERSION_ID).status()).isEqualTo(PENDING_REVIEW);
    }

    @Test
    void exactApprovalRetainsIndependentReviewerRequirement() {
        InMemoryQueryRepository queries = new InMemoryQueryRepository();
        queries.addQuery(ExchangeQuery.create(QUERY_ID, APP_ID, "record-export", MetadataScope.TENANT, TENANT_ID, NOW));
        var candidate = candidateVersion();
        queries.addVersion(candidate);
        assertThatThrownBy(() -> service(queries).approveExact(
                admin(7001L), QUERY, CANDIDATE_VERSION_ID, candidate.contentDigest()))
                .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
        assertThat(queries.requireVersion(CANDIDATE_VERSION_ID).status()).isEqualTo(PENDING_REVIEW);
    }

    @Test
    void submitTransitionConflictPreservesDraft() {
        InMemoryQueryRepository queries = new InMemoryQueryRepository();
        queries.addQuery(ExchangeQuery.create(QUERY_ID, APP_ID, "record-export", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(300)));
        queries.addVersion(version(CANDIDATE_VERSION_ID, 1, 7001L, NOW.minusSeconds(60)));
        queries.rejectTransitions = true;

        assertThatThrownBy(() -> service(queries).submit(
                admin(7002L, ExchangePermissionCodes.QUERY_SUBMIT),
                QUERY,
                CANDIDATE_VERSION_ID
        )).isInstanceOfSatisfying(
                io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_CONCURRENT_MODIFICATION")
        );
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void approvalPublishesCandidateAndArchivesPreviousCurrentVersion(boolean exact) {
        InMemoryQueryRepository queries = new InMemoryQueryRepository();
        queries.addQuery(new ExchangeQuery(QUERY_ID, APP_ID, "record-export", MetadataScope.TENANT, TENANT_ID, PREVIOUS_VERSION_ID, true, NOW.minusSeconds(300), NOW.minusSeconds(100)));
        queries.addVersion(publishedVersion());
        queries.addVersion(candidateVersion());
        ExchangeApprovalService service = service(queries);

        VersionView published = exact
                ? service.approveExact(otherAdmin(), QUERY, CANDIDATE_VERSION_ID, candidateVersion().contentDigest())
                : service.approve(otherAdmin(), QUERY, CANDIDATE_VERSION_ID);

        assertThat(published.status()).isEqualTo(PUBLISHED);
        assertThat(queries.requireQuery().currentPublishedVersionId()).isEqualTo(CANDIDATE_VERSION_ID);
        assertThat(queries.requireVersion(PREVIOUS_VERSION_ID).status()).isEqualTo(ARCHIVED);
        assertThat(queries.requireVersion(CANDIDATE_VERSION_ID).status()).isEqualTo(PUBLISHED);
    }

    @Test
    void platformQueryUsesItsExplicitNullSecurityContract() {
        InMemoryQueryRepository queries = new InMemoryQueryRepository();
        queries.addQuery(ExchangeQuery.create(QUERY_ID, APP_ID, "record-export", MetadataScope.APP, null, NOW.minusSeconds(300)));
        queries.addVersion(candidateVersion());

        VersionView approved = service(queries).approve(platformAdmin(), QUERY, CANDIDATE_VERSION_ID);

        assertThat(approved.status()).isEqualTo(PUBLISHED);
        assertThat(queries.requireQuery().currentPublishedVersionId()).isEqualTo(CANDIDATE_VERSION_ID);
    }

    @Test
    void securityContractPolicyDriftIsStateConflictNotSelfApproval() {
        InMemoryQueryRepository queries = new InMemoryQueryRepository();
        queries.addQuery(ExchangeQuery.create(QUERY_ID, APP_ID, "record-export", MetadataScope.APP, null, NOW.minusSeconds(300)));
        ExchangeDataSourceVersion dataSource = publishedDataSourceVersion();
        QuerySecurityScopeContract staleContract = new QuerySecurityScopeContract(
                "record:record", 1, QueryScopeEnforcementMode.DATABASE_POLICY,
                Set.of(DataScopeType.DEPARTMENT), List.of("reporting.record_fact"),
                io.saasforge.dataexchange.domain.common.ExchangeContentDigest.sha256("previous-policy"),
                Set.of("app.tenant_id"), null
        );
        ExchangeQueryVersion candidate = ExchangeQueryVersion.draft(
                CANDIDATE_VERSION_ID, QUERY_ID, 1, ExchangeConfigSource.ONLINE,
                "select record_no from reporting_record where tenant_id = :tenantId", QueryDataScope.TENANT,
                dataSource.dataSourceId(), dataSource.versionId(), dataSource.contentDigest(), staleContract,
                "{\"type\":\"object\"}", "{\"type\":\"array\"}", 1000, 30, 7001L,
                NOW.minusSeconds(60)
        ).submit(7002L, NOW.minusSeconds(50));
        queries.addVersion(candidate);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        when(dataSources.findAppSharedVersion(APP_ID, dataSource.versionId())).thenReturn(Optional.of(dataSource));
        ExchangeApprovalService service = new ExchangeApprovalService(
                dataSources, queries, mock(ExchangeTemplateRepository.class),
                mock(ExchangeTemplateDefinitionValidator.class), CLOCK
        );

        assertThatThrownBy(() -> service.approve(platformAdmin(), QUERY, CANDIDATE_VERSION_ID))
                .isInstanceOfSatisfying(
                        io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class,
                        exception -> assertThat(exception.errorCode())
                                .isEqualTo("EXCHANGE_CONFIGURATION_STATE_CONFLICT")
                );
        assertThat(queries.requireVersion(CANDIDATE_VERSION_ID).status()).isEqualTo(PENDING_REVIEW);
    }

    @Test
    void creatorEditorAndSubmitterCannotApprove() {
        for (long reviewerId : List.of(7001L, 7002L, 7003L)) {
            InMemoryQueryRepository queries = new InMemoryQueryRepository();
            queries.addQuery(new ExchangeQuery(QUERY_ID, APP_ID, "record-export", MetadataScope.TENANT, TENANT_ID, null, true, NOW.minusSeconds(300), NOW.minusSeconds(100)));
            Instant createdAt = NOW.minusSeconds(60);
            ExchangeQueryVersion pending = version(CANDIDATE_VERSION_ID, 1, 7001L, createdAt)
                    .editSql(
                            "select record_no from reporting_record where tenant_id = :tenantId",
                            7002L,
                            createdAt.plusSeconds(5)
                    )
                    .submit(7003L, createdAt.plusSeconds(10));
            queries.addVersion(pending);

            assertThatThrownBy(() -> service(queries).approve(
                    admin(reviewerId),
                    QUERY,
                    CANDIDATE_VERSION_ID
            )).isInstanceOfSatisfying(
                    io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class,
                    exception -> assertThat(exception.errorCode())
                            .isEqualTo("EXCHANGE_SELF_APPROVAL_FORBIDDEN")
            );

            assertThat(queries.requireVersion(CANDIDATE_VERSION_ID).status()).isEqualTo(PENDING_REVIEW);
        }
    }

    @Test
    void rejectedVersionsRemainTerminalAndCannotBecomeExecutableArchivedHistory() {
        InMemoryQueryRepository queries = new InMemoryQueryRepository();
        queries.addQuery(ExchangeQuery.create(QUERY_ID, APP_ID, "record-export", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(300)));
        queries.addVersion(version(CANDIDATE_VERSION_ID, 1, 7001L, NOW.minusSeconds(60)));
        ExchangeApprovalService service = service(queries);

        VersionView submitted = service.submit(
                admin(7002L, ExchangePermissionCodes.QUERY_SUBMIT),
                QUERY,
                CANDIDATE_VERSION_ID
        );
        VersionView rejected = service.reject(
                admin(8001L, ExchangePermissionCodes.QUERY_APPROVE),
                QUERY,
                CANDIDATE_VERSION_ID,
                "requires indexed filter"
        );
        assertThatThrownBy(() -> service.archive(
                admin(8001L, ExchangePermissionCodes.QUERY_ARCHIVE),
                QUERY,
                CANDIDATE_VERSION_ID
        )).isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);

        assertThat(submitted.status()).isEqualTo(PENDING_REVIEW);
        assertThat(rejected.status()).isEqualTo(ExchangeVersionStatus.REJECTED);
    }

    @Test
    void securityRevocationTightensAnArchivedQueryExecutionPolicy() {
        InMemoryQueryRepository queries = new InMemoryQueryRepository();
        queries.addQuery(ExchangeQuery.create(QUERY_ID, APP_ID, "record-export", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(300)));
        ExchangeQueryVersion retired = publishedVersion().archive(
                ExchangeArchiveReason.RETIRED, 8001L, NOW.minusSeconds(1)
        );
        queries.addVersion(retired);

        VersionView revoked = service(queries).securityRevoke(
                admin(8001L, ExchangePermissionCodes.QUERY_APPROVE), QUERY, PREVIOUS_VERSION_ID
        );

        assertThat(revoked.status()).isEqualTo(ARCHIVED);
        assertThat(queries.requireVersion(PREVIOUS_VERSION_ID).archiveReason())
                .isEqualTo(ExchangeArchiveReason.SECURITY_REVOKED);
        assertThat(queries.requireVersion(PREVIOUS_VERSION_ID).isExecutableWhenPinned()).isFalse();
        assertThat(queries.tightenedExecutionPolicy).isTrue();
    }

    @Test
    void securityRevocationTightensAnArchivedDataSourceExecutionPolicy() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeDataSource source = ExchangeDataSource.create(3001L, APP_ID, "record-reporting", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(300));
        ExchangeDataSourceVersion retired = ExchangeDataSourceVersion.draft(
                3101L, source.dataSourceId(), 1, ExchangeConfigSource.ONLINE,
                "POSTGRESQL", CredentialMode.CONFIG_REF, "record-reporting-ref",
                "{\"database\":\"reporting\",\"host\":\"db.internal\",\"port\":5432}",
                "{}", TenantIsolationMode.SQL_GUARD, 6001L, NOW.minusSeconds(300)
        ).submit(6002L, NOW.minusSeconds(290)).approve(6003L, NOW.minusSeconds(280))
                .archive(ExchangeArchiveReason.RETIRED, 8001L, NOW.minusSeconds(1));
        when(dataSources.findVersionForManagement(APP_ID, TENANT_ID, retired.versionId()))
                .thenReturn(Optional.of(retired));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, source.dataSourceId()))
                .thenReturn(Optional.of(source));
        when(dataSources.tightenExecutionPolicy(
                eq(APP_ID),
                any(ExchangeDataSourceVersion.class),
                eq(ExchangeArchiveReason.RETIRED.name())
        )).thenReturn(true);
        ExchangeApprovalService service = new ExchangeApprovalService(
                dataSources, mock(ExchangeQueryRepository.class), mock(ExchangeTemplateRepository.class),
                mock(ExchangeTemplateDefinitionValidator.class), CLOCK
        );

        VersionView revoked = service.securityRevoke(
                admin(8001L, ExchangePermissionCodes.DATA_SOURCE_APPROVE), DATA_SOURCE, retired.versionId()
        );

        assertThat(revoked.status()).isEqualTo(ARCHIVED);
        org.mockito.ArgumentCaptor<ExchangeDataSourceVersion> version =
                org.mockito.ArgumentCaptor.forClass(ExchangeDataSourceVersion.class);
        verify(dataSources).tightenExecutionPolicy(
                eq(APP_ID),
                version.capture(),
                eq(ExchangeArchiveReason.RETIRED.name())
        );
        assertThat(version.getValue().archiveReason()).isEqualTo(ExchangeArchiveReason.SECURITY_REVOKED);
        assertThat(version.getValue().isExecutableWhenPinned()).isFalse();
    }

    private static ExchangeApprovalService service(
            InMemoryQueryRepository queries
        ) {
        return new ExchangeApprovalService(
                mock(ExchangeDataSourceRepository.class),
                queries,
                mock(ExchangeTemplateRepository.class),
                mock(ExchangeTemplateDefinitionValidator.class),

               CLOCK
        );
    }

    private static ExchangeQueryVersion publishedVersion() {
        Instant createdAt = NOW.minusSeconds(300);
        return version(PREVIOUS_VERSION_ID, 1, 6001L, createdAt)
                .submit(6002L, createdAt.plusSeconds(10))
                .approve(6003L, createdAt.plusSeconds(20));
    }

    private static ExchangeQueryVersion candidateVersion() {
        Instant createdAt = NOW.minusSeconds(60);
        ExchangeQueryVersion candidate = version(CANDIDATE_VERSION_ID, 2, 7001L, createdAt)
                .submit(7002L, createdAt.plusSeconds(10));
        assertThat(candidate.status()).isEqualTo(PENDING_REVIEW);
        return candidate;
    }

    private static ExchangeDataSourceVersion publishedDataSourceVersion() {
        Instant createdAt = NOW.minusSeconds(100);
        return ExchangeDataSourceVersion.draft(
                3101L, 3001L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, "record-reporting-ref",
                "{\"database\":\"reporting\",\"host\":\"db.internal\",\"port\":5432}",
                "{\"tables\":[\"reporting.record_fact\"]}", TenantIsolationMode.DATABASE_POLICY,
                6001L, createdAt
        ).submit(6002L, createdAt.plusSeconds(10)).approve(6003L, createdAt.plusSeconds(20));
    }

    private static ExchangeQueryVersion version(
            Long versionId,
            int versionNo,
            Long creatorId,
            Instant createdAt
    ) {
        return ExchangeQueryVersion.draft(versionId, QUERY_ID, versionNo, ExchangeConfigSource.ONLINE, "select record_no from reporting_record where tenant_id = :tenantId", QueryDataScope.PLATFORM, 3001L, 3101L, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", null, "{\"type\":\"object\"}", "{\"type\":\"array\"}", 1000, 30, creatorId, createdAt);
    }

    private static SecurityContext otherAdmin() {
        return admin(8001L);
    }

    private static SecurityContext platformAdmin() {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 8001L, "Platform reviewer", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(ExchangePermissionCodes.QUERY_APPROVE),
                List.<SecurityDataScope>of(),
                "11111111111111111111111111111111"
        );
    }

    private static SecurityContext admin(Long principalId) {
        return admin(principalId, ExchangePermissionCodes.QUERY_APPROVE);
    }

    private static SecurityContext admin(Long principalId, String permission) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "Reviewer", "INTERNAL"),
                Set.of(),
                Set.of(permission),
                List.<SecurityDataScope>of(),
                "11111111111111111111111111111111"
        );
    }

    private static final class InMemoryQueryRepository implements ExchangeQueryRepository {
        @Override public Optional<ExchangeQuery> findOwnedByCode(io.saasforge.metadata.installation.NativeMetadataOwner owner, String code) {
            throw new AssertionError("exact source export is exercised by dedicated owned and PostgreSQL tests");
        }

        @Override public List<ExchangeQueryVersion> pageExactVersions(Long appId, Long ownerTenantId, Long resourceId, int offset, int limit) {
            throw new UnsupportedOperationException("history is exercised by native PostgreSQL tests");
        }
        @Override public long countExactVersions(Long appId, Long ownerTenantId, Long resourceId) {
            throw new UnsupportedOperationException("history is exercised by native PostgreSQL tests");
        }
        @Override public Optional<ExchangeQueryVersion> findExactRevision(Long appId, Long ownerTenantId, Long resourceId, int revisionNo) {
            throw new UnsupportedOperationException("source catalog is exercised by native PostgreSQL tests");
        }

        @Override public Optional<ExchangeQueryVersion> findExactVersion(Long appId, Long ownerTenantId, Long resourceId, Long versionId) {
            throw new UnsupportedOperationException("history is exercised by native PostgreSQL tests");
        }

        private final Map<Long, ExchangeQueryVersion> versions = new LinkedHashMap<>();
        private ExchangeQuery query;
        private boolean rejectTransitions;
        private boolean tightenedExecutionPolicy;

        private void addQuery(ExchangeQuery query) {
            this.query = query;
        }

        private void addVersion(ExchangeQueryVersion version) {
            versions.put(version.versionId(), version);
        }

        private ExchangeQuery requireQuery() {
            return Optional.ofNullable(query).orElseThrow();
        }

        private ExchangeQueryVersion requireVersion(Long versionId) {
            return Optional.ofNullable(versions.get(versionId)).orElseThrow();
        }

        @Override
        public void saveQuery(Long appId, ExchangeQuery query) {
            this.query = query;
        }

        @Override
        public void createVersion(Long appId, ExchangeQueryVersion version) {
            addVersion(version);
        }

        @Override
        public void createPublishedCodeVersion(Long appId, ExchangeQueryVersion version) {
            addVersion(version);
        }

        @Override
        public boolean updateDraft(Long appId, ExchangeQueryVersion version, String expectedContentDigest) {
            return false;
        }

        @Override
        public boolean transitionVersion(
                Long appId,
                ExchangeQueryVersion version,
                ExchangeVersionStatus expectedStatus,
                String expectedContentDigest
        ) {
            if (rejectTransitions) {
                return false;
            }
            ExchangeQueryVersion existing = versions.get(version.versionId());
            if (existing == null
                    || existing.status() != expectedStatus
                    || !existing.contentDigest().equals(expectedContentDigest)) {
                return false;
            }
            versions.put(version.versionId(), version);
            return true;
        }

        @Override
        public boolean tightenExecutionPolicy(
                Long appId,
                ExchangeQueryVersion version,
                String expectedArchiveReason
        ) {
            ExchangeQueryVersion existing = versions.get(version.versionId());
            if (existing == null
                    || existing.status() != ARCHIVED
                    || existing.archiveReason() == null
                    || !existing.archiveReason().name().equals(expectedArchiveReason)
                    || !existing.pinnedExecutionAllowed()) {
                return false;
            }
            versions.put(version.versionId(), version);
            tightenedExecutionPolicy = true;
            return true;
        }

        @Override
        public Optional<ExchangeQuery> findForManagement(Long appId, Long tenantId, Long queryId) {
            if (query == null || !query.queryId().equals(queryId)) {
                return Optional.empty();
            }
            return query.scope() == MetadataScope.APP || tenantId.equals(query.tenantId())
                    ? Optional.of(query)
                    : Optional.empty();
        }

        @Override
        public Optional<ExchangeQuery> findAppShared(Long appId, Long queryId) {
            return Optional.ofNullable(query)
                    .filter(value -> value.scope() == MetadataScope.APP)
                    .filter(value -> value.queryId().equals(queryId));
        }

        @Override
        public Optional<ExchangeQueryVersion> findVersionForManagement(Long appId, Long tenantId, Long versionId) {
            if (findForManagement(appId, tenantId, QUERY_ID).isEmpty()) {
                return Optional.empty();
            }
            return Optional.ofNullable(versions.get(versionId));
        }

        @Override
        public Optional<Long> findLatestOpenVersionIdForManagement(Long appId, Long tenantId, Long queryId) {
            return Optional.empty();
        }

        @Override
        public Optional<ExchangeQuery> findAppSharedByCode(Long appId, String queryCode) {
            return Optional.empty();
        }

        @Override
        public Optional<ExchangeQueryVersion> findAppSharedVersion(Long appId, Long versionId) {
            return Optional.ofNullable(query)
                    .filter(value -> value.scope() == MetadataScope.APP)
                    .flatMap(value -> Optional.ofNullable(versions.get(versionId)));
        }

        @Override
        public Optional<ExchangeQueryVersion> findVersionByDigest(Long appId, Long queryId, String contentDigest) {
            return Optional.empty();
        }

        @Override
        public int nextVersionNo(Long appId, Long queryId) {
            return 1;
        }

        @Override
        public boolean compareAndSetCurrentPublishedVersion(
                Long appId,
                Long tenantId,
                Long queryId,
                Long expectedVersionId,
                Long newVersionId,
                Instant updatedAt
        ) {
            if (findForManagement(appId, tenantId, queryId).isEmpty()
                    || !java.util.Objects.equals(query.currentPublishedVersionId(), expectedVersionId)) {
                return false;
            }
            query = query.publish(newVersionId, updatedAt);
            return true;
        }

        @Override
        public boolean compareAndSetAppSharedCurrentPublishedVersion(
                Long appId,
                Long queryId,
                Long expectedVersionId,
                Long newVersionId,
                Instant updatedAt
        ) {
            if (query == null || query.scope() != MetadataScope.APP
                    || !query.queryId().equals(queryId)
                    || !java.util.Objects.equals(query.currentPublishedVersionId(), expectedVersionId)) {
                return false;
            }
            query = query.publish(newVersionId, updatedAt);
            return true;
        }

        @Override
        public boolean updateEnabled(Long appId, Long tenantId, Long queryId, boolean enabled, Instant updatedAt) {
            return false;
        }

        @Override
        public boolean updateAppSharedEnabled(Long appId, Long queryId, boolean enabled, Instant updatedAt) {
            return false;
        }

        @Override
        public Optional<ExchangeQuery> findVisibleByCode(Long appId, Long tenantId, String queryCode) {
            return Optional.empty();
        }

        @Override
        public Optional<ExchangeQueryVersion> findVersion(Long appId, Long tenantId, Long versionId) {
            return Optional.empty();
        }

        @Override
        public ExchangeQueryPage page(ExchangeQueryPageQuery query) {
            return new ExchangeQueryPage(List.of(), 0, query.pageNo(), query.pageSize());
        }

        @Override
        public boolean lockExecutionVersion(Long appId, Long tenantId, Long queryVersionId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.Optional<io.saasforge.dataexchange.domain.query.ExchangeQuery> lockPlatform(Long appId, Long queryId) {
            throw new AssertionError("Unused repository capability: lockPlatform");
        }

        @Override
        public String openVersionsDigest(Long appId, Long queryId) {
            throw new AssertionError("Unused repository capability: openVersionsDigest");
        }

        @Override
        public boolean restoreSuperseded(Long appId, io.saasforge.dataexchange.domain.query.ExchangeQueryVersion version) {
            throw new AssertionError("Unused repository capability: restoreSuperseded");
        }

        @Override
        public java.util.List<io.saasforge.dataexchange.domain.query.ExchangeQuery> listPlatformPublishedForTenant(Long appId, Long tenantId, int limit) {
            throw new AssertionError("Unused repository capability: listPlatformPublishedForTenant");
        }

        @Override
        public java.util.Optional<io.saasforge.dataexchange.domain.query.ExchangeQueryVersion> findAppSharedVersionByRevision(
            Long appId, Long queryId, int revisionNo
    ) {
            throw new AssertionError("Unused repository capability: findAppSharedVersionByRevision");
        }
}
}
