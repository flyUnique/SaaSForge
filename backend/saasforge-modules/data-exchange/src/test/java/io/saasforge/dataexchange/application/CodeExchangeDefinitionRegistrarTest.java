package io.saasforge.dataexchange.application;

import io.saasforge.dataexchange.application.common.CodeExchangeDefinitionProvider;
import io.saasforge.dataexchange.application.common.CodeExchangeDefinitionRegistrar;
import io.saasforge.dataexchange.application.common.CodeQueryDefinition;
import io.saasforge.dataexchange.application.common.CodeTemplateDefinition;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.query.ExchangeQueryPage;
import io.saasforge.dataexchange.application.query.ExchangeQueryPageQuery;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.DataScopeType;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.application.template.ExchangeTemplatePage;
import io.saasforge.dataexchange.application.template.ExchangeTemplatePageQuery;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CodeExchangeDefinitionRegistrarTest {

    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    @Test
    void providerCollectionsAndDefinitionCodesAreValidatedBeforePersistence() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        CodeExchangeDefinitionRegistrar registrar = new CodeExchangeDefinitionRegistrar(
                dataSources,
                queries,
                templates,
                () -> 9001L,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        CodeExchangeDefinitionProvider nullQueries = new CodeExchangeDefinitionProvider() {
            @Override
            public Collection<CodeQueryDefinition> queries() {
                return null;
            }

            @Override
            public Collection<CodeTemplateDefinition> templates() {
                return List.of();
            }
        };

        assertThatThrownBy(() -> registrar.synchronize(APP_ID, List.of(nullQueries), "deployment:test-code-definitions"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("queries");
        assertThatThrownBy(() -> registrar.synchronize(APP_ID, List.of(
                provider(sqlDefinition("select record_no from reporting_record")),
                provider(sqlDefinition("select company_no from reporting_company"))
        ), "deployment:test-code-definitions"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate query code");
        verifyNoInteractions(dataSources, queries, templates);
    }

    @Test
    void codeDefinitionIsPublishedIdempotentlyByCanonicalDigestAndArchivesOldCurrent() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeDataSource dataSource = ExchangeDataSource.create(3001L, APP_ID, "platform-reporting", MetadataScope.APP, null, NOW.minusSeconds(100)).publish(3101L, NOW.minusSeconds(90));
        ExchangeDataSourceVersion dataSourceVersion = ExchangeDataSourceVersion.draft(
                3101L,
                3001L,
                1,
                ExchangeConfigSource.CODE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "platform-reporting-ref",
                "{\"database\":\"reporting\",\"host\":\"db.internal\",\"port\":5432}",
                "{\"schemas\":[\"reporting\"]}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                NOW.minusSeconds(100)
        ).submit(2L, NOW.minusSeconds(99)).approve(3L, NOW.minusSeconds(98));
        when(dataSources.findAppSharedByCode(APP_ID, "platform-reporting")).thenReturn(Optional.of(dataSource));
        when(dataSources.findAppSharedVersion(APP_ID, 3101L)).thenReturn(Optional.of(dataSourceVersion));
        InMemoryCodeQueryRepository queries = new InMemoryCodeQueryRepository();
        AtomicLong ids = new AtomicLong(9000L);
        CodeExchangeDefinitionRegistrar registrar = new CodeExchangeDefinitionRegistrar(
                dataSources,
                queries,
                mock(ExchangeTemplateRepository.class),
                ids::incrementAndGet,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        registrar.synchronize(APP_ID, List.of(provider(sqlDefinition("select record_no from reporting_record"))), "deployment:test-code-definitions");
        registrar.synchronize(APP_ID, List.of(provider(sqlDefinition("select record_no from reporting_record"))), "deployment:test-code-definitions");

        assertThat(queries.versions()).hasSize(1);
        assertThat(queries.current().source()).isEqualTo(ExchangeConfigSource.CODE);
        assertThat(queries.current().status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);

        registrar.synchronize(APP_ID, List.of(provider(sqlDefinition(
                "select record_no, company_no from reporting_record"
        ))), "deployment:test-code-definitions");

        assertThat(queries.versions()).hasSize(2);
        assertThat(queries.versions().getFirst().status()).isEqualTo(ExchangeVersionStatus.ARCHIVED);
        assertThat(queries.current().versionNo()).isEqualTo(2);

        assertThatThrownBy(() -> registrar.synchronize(APP_ID, List.of(provider(sqlDefinition(
                "select record_no from reporting_record"
        ))), "deployment:test-code-definitions")).isInstanceOfSatisfying(
                io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("EXCHANGE_CONFIGURATION_STATE_CONFLICT")
        );
        assertThat(queries.versions()).hasSize(2);
        assertThat(queries.current().versionNo()).isEqualTo(2);

        var securityContract = new QuerySecurityScopeContract("record:record", 1, QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.ALL, DataScopeType.SELF), List.of("reporting.record"),
                ExchangeDataSourceSecurityPolicyDigest.calculate(dataSourceVersion), Set.of(), "first-phase-v1");
        var secured = new CodeQueryDefinition("record-export", "select c.id from reporting.record c where "
                + "c.tenant_id = :__tenantId and (:__allScope = true or c.owner_id = :__principalId)",
                QueryDataScope.TENANT, "platform-reporting", "{\"type\":\"object\",\"properties\":{}}",
                "[{\"name\":\"id\",\"type\":\"integer\"}]", 1000, 30, securityContract);
        registrar.synchronize(APP_ID, List.of(provider(secured)), "deployment:test-code-definitions");
        registrar.synchronize(APP_ID, List.of(provider(secured)), "deployment:test-code-definitions");
        assertThat(queries.current().versionNo()).isEqualTo(3);
        assertThat(queries.current().securityScopeContract()).isEqualTo(securityContract);
        assertThat(queries.current().securityScopeContractDigest()).isEqualTo(securityContract.contentDigest());
        assertThat(queries.current().contentDigest()).isNotEqualTo(queries.versions().get(1).contentDigest());

        var installer = new io.saasforge.security.SecurityContext(
                new io.saasforge.security.TenantContext(1L, "admin", "ADMIN", "Admin", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app", "App", 1L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 77L, "Installer", "INTERNAL"),
                Set.of("SUPER_ADMIN"), Set.of(), List.of(), "install").withSessionId(88L);
        registrar.synchronizeQueries(installer, List.of(sqlDefinition("select changed from reporting_record")));
        assertThat(queries.current().audit().createdBy()).isEqualTo(77L);
        assertThat(queries.current().audit().approvedBy()).isNull();
        assertThat(queries.current().audit().submittedBy()).isNull();
        assertThat(queries.current().audit().codeAudit().publication().execution().actorId()).isEqualTo(77L);
        assertThat(queries.current().audit().codeAudit().publication().execution().executionRef()).isEqualTo("install");
        assertThatThrownBy(() -> registrar.synchronizeQueries(installer.withSessionId(null), List.of(secured)))
                .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);

    }

    @Test
    void codeTemplateIsPublishedIdempotentlyAndNewDigestArchivesOldVersion() {
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        ExchangeDataSource dataSource = ExchangeDataSource.create(3001L, APP_ID, "platform-reporting", MetadataScope.APP, null, NOW.minusSeconds(100)).publish(3101L, NOW.minusSeconds(90));
        ExchangeDataSourceVersion dataSourceVersion = ExchangeDataSourceVersion.draft(
                3101L,
                3001L,
                1,
                ExchangeConfigSource.CODE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "platform-reporting-ref",
                "{\"database\":\"reporting\",\"host\":\"db.internal\",\"port\":5432}",
                "{\"schemas\":[\"reporting\"]}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                NOW.minusSeconds(100)
        ).submit(2L, NOW.minusSeconds(99)).approve(3L, NOW.minusSeconds(98));
        when(dataSources.findAppSharedByCode(APP_ID, "platform-reporting")).thenReturn(Optional.of(dataSource));
        when(dataSources.findAppSharedVersion(APP_ID, 3101L)).thenReturn(Optional.of(dataSourceVersion));
        InMemoryCodeQueryRepository queries = new InMemoryCodeQueryRepository();
        InMemoryCodeTemplateRepository templates = new InMemoryCodeTemplateRepository();
        AtomicLong ids = new AtomicLong(9000L);
        CodeExchangeDefinitionRegistrar registrar = new CodeExchangeDefinitionRegistrar(
                dataSources,
                queries,
                templates,
                ids::incrementAndGet,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        CodeQueryDefinition query = sqlDefinition("select record_no from reporting_record");
        CodeTemplateDefinition first = directWriteTemplate(
                "{\"columns\":[{\"name\":\"record_no\"}]}"
        );

        registrar.synchronize(APP_ID, List.of(provider(query, first)), "deployment:test-code-definitions");
        registrar.synchronize(APP_ID, List.of(provider(query, first)), "deployment:test-code-definitions");

        assertThat(templates.versions()).hasSize(1);
        assertThat(templates.current().source()).isEqualTo(ExchangeConfigSource.CODE);
        assertThat(templates.current().status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);

        registrar.synchronize(APP_ID, List.of(provider(query, directWriteTemplate(
                "{\"columns\":[{\"name\":\"record_no\"},{\"name\":\"company_no\"}]}"
        ))), "deployment:test-code-definitions");

        assertThat(templates.versions()).hasSize(2);
        assertThat(templates.versions().getFirst().status()).isEqualTo(ExchangeVersionStatus.ARCHIVED);
        assertThat(templates.current().versionNo()).isEqualTo(2);
    }

    private static CodeTemplateDefinition directWriteTemplate(String definitionJson) {
        return new CodeTemplateDefinition(
                "record-export-template",
                ExchangeDirection.EXPORT,
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                "record-export",
                null,
                null,
                null,
                definitionJson,
                1000,
                60
        );
    }

    private static CodeQueryDefinition sqlDefinition(String sql) {
        return new CodeQueryDefinition("record-export", sql, QueryDataScope.PLATFORM, "platform-reporting", "{\"type\":\"object\",\"properties\":{}}", "{\"columns\":[{\"name\":\"record_no\"}]}", 1000, 30, null);
    }

    private static CodeExchangeDefinitionProvider provider(CodeQueryDefinition definition) {
        return provider(definition, null);
    }

    private static CodeExchangeDefinitionProvider provider(
            CodeQueryDefinition definition,
            CodeTemplateDefinition template
    ) {
        return new CodeExchangeDefinitionProvider() {
            @Override
            public Collection<CodeQueryDefinition> queries() {
                return List.of(definition);
            }

            @Override
            public Collection<io.saasforge.dataexchange.application.common.CodeTemplateDefinition> templates() {
                return template == null ? List.of() : List.of(template);
            }
        };
    }

    private static final class InMemoryCodeTemplateRepository implements ExchangeTemplateRepository {
        @Override public Optional<io.saasforge.metadata.installation.NativeMetadataOwner> findVersionOwner(Long appId, Long versionId) {
            throw new AssertionError("owned file discovery is exercised by dedicated native PostgreSQL tests");
        }

        @Override
        public boolean restoreSuperseded(Long appId, ExchangeTemplateVersion version,
                io.saasforge.dataexchange.domain.common.ExchangeVersionSupersession qualification) {
            throw new UnsupportedOperationException("CODE registration fixture does not restore ONLINE publications");
        }

        @Override public Optional<ExchangeTemplate> findOwnedByCode(io.saasforge.metadata.installation.NativeMetadataOwner owner, String code) {
            throw new AssertionError("exact source export is exercised by dedicated owned and PostgreSQL tests");
        }

        @Override public List<ExchangeTemplateVersion> pageExactVersions(Long appId, Long ownerTenantId, Long resourceId, int offset, int limit) {
            throw new UnsupportedOperationException("history is exercised by native PostgreSQL tests");
        }
        @Override public long countExactVersions(Long appId, Long ownerTenantId, Long resourceId) {
            throw new UnsupportedOperationException("history is exercised by native PostgreSQL tests");
        }
        @Override public Optional<ExchangeTemplateVersion> findExactRevision(Long appId, Long ownerTenantId, Long resourceId, int revisionNo) {
            throw new UnsupportedOperationException("source catalog is exercised by native PostgreSQL tests");
        }

        @Override public Optional<ExchangeTemplateVersion> findExactVersion(Long appId, Long ownerTenantId, Long resourceId, Long versionId) {
            throw new UnsupportedOperationException("history is exercised by native PostgreSQL tests");
        }

        private final List<ExchangeTemplateVersion> versions = new ArrayList<>();
        private ExchangeTemplate template;

        private List<ExchangeTemplateVersion> versions() {
            return List.copyOf(versions);
        }

        private ExchangeTemplateVersion current() {
            return versions.stream()
                    .filter(version -> Objects.equals(
                            version.versionId(),
                            template.currentPublishedVersionId()
                    ))
                    .findFirst()
                    .orElseThrow();
        }

        @Override
        public void saveTemplate(Long appId, ExchangeTemplate template) {
            this.template = template;
        }

        @Override
        public void createVersion(Long appId, ExchangeTemplateVersion version) {
            throw new AssertionError("registrar must not create an approval draft");
        }

        @Override
        public void createPublishedCodeVersion(Long appId, ExchangeTemplateVersion version) {
            versions.add(version);
        }

        @Override
        public boolean updateDraft(Long appId, ExchangeTemplateVersion version, String expectedContentDigest) {
            return false;
        }

        @Override
        public boolean transitionVersion(
                Long appId,
                ExchangeTemplateVersion version,
                ExchangeVersionStatus expectedStatus,
                String expectedContentDigest
        ) {
            for (int index = 0; index < versions.size(); index++) {
                ExchangeTemplateVersion current = versions.get(index);
                if (current.versionId().equals(version.versionId())
                        && current.status() == expectedStatus
                        && current.contentDigest().equals(expectedContentDigest)) {
                    versions.set(index, version);
                    return true;
                }
            }
            return false;
        }

        @Override
        public Optional<ExchangeTemplate> findForManagement(Long appId, Long tenantId, Long templateId) {
            return Optional.ofNullable(template).filter(value -> value.templateId().equals(templateId));
        }

        @Override
        public Optional<ExchangeTemplate> findAppShared(Long appId, Long templateId) {
            return findForManagement(appId, 1L, templateId);
        }

        @Override
        public Optional<ExchangeTemplateVersion> findVersionForManagement(
                Long appId,
                Long tenantId,
                Long versionId
        ) {
            return findAppSharedVersion(appId, versionId);
        }

        @Override
        public Optional<ExchangeTemplate> findAppSharedByCode(Long appId, String templateCode) {
            return Optional.ofNullable(template).filter(value -> value.templateCode().equals(templateCode));
        }

        @Override
        public Optional<ExchangeTemplateVersion> findAppSharedVersion(Long appId, Long versionId) {
            return versions.stream().filter(version -> version.versionId().equals(versionId)).findFirst();
        }

        @Override
        public Optional<ExchangeTemplateVersion> findVersionByDigest(
                Long appId,
                Long templateId,
                String contentDigest
        ) {
            return versions.stream()
                    .filter(version -> version.templateId().equals(templateId))
                    .filter(version -> version.contentDigest().equals(contentDigest))
                    .findFirst();
        }

        @Override
        public int nextVersionNo(Long appId, Long templateId) {
            return versions.size() + 1;
        }

        @Override
        public boolean compareAndSetCurrentPublishedVersion(
                Long appId,
                Long tenantId,
                Long templateId,
                Long expectedVersionId,
                Long newVersionId,
                Instant updatedAt
        ) {
            return false;
        }

        @Override
        public boolean compareAndSetAppSharedCurrentPublishedVersion(
                Long appId,
                Long templateId,
                Long expectedVersionId,
                Long newVersionId,
                Instant updatedAt
        ) {
            if (template == null
                    || !template.templateId().equals(templateId)
                    || !Objects.equals(template.currentPublishedVersionId(), expectedVersionId)) {
                return false;
            }
            template = template.publish(newVersionId, updatedAt);
            return true;
        }

        @Override
        public boolean updateEnabled(Long appId, Long tenantId, Long templateId, boolean enabled, Instant updatedAt) {
            return false;
        }

        @Override
        public boolean updateAppSharedEnabled(Long appId, Long templateId, boolean enabled, Instant updatedAt) {
            return false;
        }

        @Override
        public Optional<ExchangeTemplate> findVisibleByCode(Long appId, Long tenantId, String templateCode) {
            return Optional.empty();
        }

        @Override
        public Optional<ExchangeTemplateVersion> findVersion(Long appId, Long tenantId, Long versionId) {
            return Optional.empty();
        }

        @Override
        public ExchangeTemplatePage page(ExchangeTemplatePageQuery query) {
            return new ExchangeTemplatePage(List.of(), 0, query.pageNo(), query.pageSize());
        }
    }

    private static final class InMemoryCodeQueryRepository implements ExchangeQueryRepository {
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

        private final List<ExchangeQueryVersion> versions = new ArrayList<>();
        private ExchangeQuery query;

        private List<ExchangeQueryVersion> versions() {
            return List.copyOf(versions);
        }

        private ExchangeQueryVersion current() {
            return versions.stream()
                    .filter(version -> Objects.equals(version.versionId(), query.currentPublishedVersionId()))
                    .findFirst()
                    .orElseThrow();
        }

        @Override
        public void saveQuery(Long appId, ExchangeQuery query) {
            this.query = query;
        }

        @Override
        public void createVersion(Long appId, ExchangeQueryVersion version) {
            throw new AssertionError("registrar must not create an approval draft");
        }

        @Override
        public void createPublishedCodeVersion(Long appId, ExchangeQueryVersion version) {
            versions.add(version);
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
            for (int index = 0; index < versions.size(); index++) {
                ExchangeQueryVersion current = versions.get(index);
                if (current.versionId().equals(version.versionId())
                        && current.status() == expectedStatus
                        && current.contentDigest().equals(expectedContentDigest)) {
                    versions.set(index, version);
                    return true;
                }
            }
            return false;
        }

        @Override
        public Optional<ExchangeQuery> findForManagement(Long appId, Long tenantId, Long queryId) {
            return Optional.ofNullable(query).filter(value -> value.queryId().equals(queryId));
        }

        @Override
        public Optional<ExchangeQuery> findAppShared(Long appId, Long queryId) {
            return findForManagement(appId, 1L, queryId);
        }

        @Override
        public Optional<ExchangeQueryVersion> findVersionForManagement(Long appId, Long tenantId, Long versionId) {
            return findAppSharedVersion(appId, versionId);
        }

        @Override
        public Optional<Long> findLatestOpenVersionIdForManagement(Long appId, Long tenantId, Long queryId) {
            return Optional.empty();
        }

        @Override
        public Optional<ExchangeQuery> findAppSharedByCode(Long appId, String queryCode) {
            return Optional.ofNullable(query).filter(value -> value.queryCode().equals(queryCode));
        }

        @Override
        public Optional<ExchangeQueryVersion> findAppSharedVersion(Long appId, Long versionId) {
            return versions.stream().filter(version -> version.versionId().equals(versionId)).findFirst();
        }

        @Override
        public Optional<ExchangeQueryVersion> findVersionByDigest(Long appId, Long queryId, String contentDigest) {
            return versions.stream()
                    .filter(version -> version.queryId().equals(queryId))
                    .filter(version -> version.contentDigest().equals(contentDigest))
                    .findFirst();
        }

        @Override
        public int nextVersionNo(Long appId, Long queryId) {
            return versions.size() + 1;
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
            if (query == null || !Objects.equals(query.currentPublishedVersionId(), expectedVersionId)) {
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
            return compareAndSetCurrentPublishedVersion(
                    appId,
                    1L,
                    queryId,
                    expectedVersionId,
                    newVersionId,
                    updatedAt
            );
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
        public boolean tightenExecutionPolicy(Long appId, io.saasforge.dataexchange.domain.query.ExchangeQueryVersion version, String expectedArchiveReason) {
            throw new AssertionError("Unused repository capability: tightenExecutionPolicy");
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
