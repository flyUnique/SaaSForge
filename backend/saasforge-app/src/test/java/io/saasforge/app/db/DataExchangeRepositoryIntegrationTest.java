package io.saasforge.app.db;

import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceTenantGrantMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceVersionMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExchangeDataSourceRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExchangeQueryRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExchangeTemplateRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateVersionMapper;
import io.saasforge.dataexchange.application.datasource.ExchangeDataSourcePageQuery;
import io.saasforge.dataexchange.application.query.ExchangeQueryPageQuery;
import io.saasforge.dataexchange.application.template.ExchangeTemplatePageQuery;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.CodeVersionExecution;
import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.security.DataScopeType;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(DataExchangeRepositoryIntegrationTest.DataExchangeMapperConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class DataExchangeRepositoryIntegrationTest {

    private static final Long TENANT_ID = 9L;
    private static final Long APP_ID = 2L;
    private static final Long OTHER_TENANT_ID = 10L;
    private static final Instant CREATED_AT = Instant.parse("2026-07-15T01:02:03Z");
    private static final Instant SUBMITTED_AT = Instant.parse("2026-07-15T01:03:03Z");
    private static final Instant DECIDED_AT = Instant.parse("2026-07-15T01:04:03Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired private io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository ownedCandidates;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSourceMapper dataSourceMapper;

    @Autowired
    private DataSourceVersionMapper dataSourceVersionMapper;

    @Autowired
    private DataSourceTenantGrantMapper grantMapper;

    @Autowired
    private QueryMapper queryMapper;

    @Autowired
    private QueryVersionMapper queryVersionMapper;

    @Autowired
    private TemplateMapper templateMapper;

    @Autowired
    private TemplateVersionMapper templateVersionMapper;

    private MybatisExchangeDataSourceRepository dataSources;
    private MybatisExchangeQueryRepository queries;
    private MybatisExchangeTemplateRepository templates;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) throws java.sql.SQLException {
        // Published CODE facts remain immutable for the lifetime of each test database.
        String databaseName = "exchange_repository_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = java.sql.DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("create database " + databaseName);
        }
        String jdbcUrl = POSTGRES.getJdbcUrl().replace(
                "/" + POSTGRES.getDatabaseName(), "/" + databaseName);
        registry.add("spring.datasource.url", () -> jdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUpRepositories() throws java.sql.SQLException {
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbcTemplate.getDataSource(), APP_ID, TENANT_ID);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbcTemplate.getDataSource(), 1L, OTHER_TENANT_ID);
        dataSources = new MybatisExchangeDataSourceRepository(
                dataSourceMapper,
                dataSourceVersionMapper,
                grantMapper
        );
        queries = new MybatisExchangeQueryRepository(queryMapper, queryVersionMapper);
        templates = new MybatisExchangeTemplateRepository(templateMapper, templateVersionMapper);
    }

    @Test
    void publishedSelectorUsesGrantedVisibilityRatherThanAdministrativeVersionAccess() throws Exception {
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbcTemplate.getDataSource(), 1L, TENANT_ID);
        var executor = org.mockito.Mockito.mock(io.saasforge.dataexchange.application.port.SqlQueryExecutor.class);
        var reader = new io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService(
                queries, dataSources, request -> io.saasforge.dataexchange.application.port.SqlValidationResult.accepted(),
                executor, new io.saasforge.dataexchange.config.DataExchangeProperties(),
                new tools.jackson.databind.json.JsonMapper(),
                io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry.firstPhase());
        for (long app : List.of(1L, 2L)) {
            long base = 98_100_000L + app * 100;
            var shared = saveSelectionFixture(app, MetadataScope.APP, null, base);
            var own = saveSelectionFixture(app, MetadataScope.TENANT, TENANT_ID, base + 10);
            dataSources.saveGrant(ExchangeDataSourceTenantGrant.create(base + 4,
                    shared.sourceId(), TENANT_ID, 3L, CREATED_AT));
            var context = selectionContext(app, TENANT_ID);
            assertThat(queries.page(new ExchangeQueryPageQuery(app, TENANT_ID, null, true, 1, 20)).items())
                    .extracting(ExchangeQuery::queryId).containsExactlyInAnyOrder(shared.queryId(), own.queryId());
            assertThat(queries.findVersionForManagement(app, TENANT_ID, shared.versionId())).isEmpty();
            assertThat(reader.getPublishedSelection(context, shared.versionId()).metadataScope()).isEqualTo(MetadataScope.APP);
            assertThat(reader.getPublishedSelection(context, own.versionId()).metadataScope()).isEqualTo(MetadataScope.TENANT);
            assertThatThrownBy(() -> reader.getPublishedSelection(selectionContext(app == 1L ? 2L : 1L, TENANT_ID), shared.versionId()))
                    .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
            assertThatThrownBy(() -> reader.getPublishedSelection(selectionContext(app, OTHER_TENANT_ID), own.versionId()))
                    .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
            assertThat(dataSources.deleteGrant(app, shared.sourceId(), TENANT_ID)).isTrue();
            assertThatThrownBy(() -> reader.getPublishedSelection(context, shared.versionId()))
                    .isInstanceOf(io.saasforge.dataexchange.application.common.ExchangeConfigurationException.class);
            assertThat(reader.getPublishedSelection(context, own.versionId()).versionId()).isEqualTo(own.versionId());
        }
        org.mockito.Mockito.verifyNoInteractions(executor);
    }

    private SelectionFixture saveSelectionFixture(long app, MetadataScope scope, Long tenant, long base) {
        var source = ExchangeDataSource.create(base, app, "selector-source-" + scope, scope, tenant, CREATED_AT);
        dataSources.saveDataSource(app, source);
        var sourceDraft = ExchangeDataSourceVersion.draft(base + 1, base, 1, ExchangeConfigSource.ONLINE,
                "POSTGRESQL", CredentialMode.CONFIG_REF, "selector-ref", "{}", "{}", TenantIsolationMode.SQL_GUARD, 1L, CREATED_AT);
        var sourcePending = sourceDraft.submit(2L, SUBMITTED_AT);
        var sourceVersion = sourcePending.approve(3L, DECIDED_AT);
        dataSources.createVersion(app, sourceDraft);
        assertThat(dataSources.transitionVersion(app, sourcePending, ExchangeVersionStatus.DRAFT, sourceDraft.contentDigest())).isTrue();
        assertThat(dataSources.transitionVersion(app, sourceVersion, ExchangeVersionStatus.PENDING_REVIEW, sourcePending.contentDigest())).isTrue();
        dataSources.saveDataSource(app, source.publish(sourceVersion.versionId(), DECIDED_AT));
        var query = ExchangeQuery.create(base + 2, app, "selector-query-" + scope, scope, tenant, CREATED_AT);
        queries.saveQuery(app, query);
        var contract = new QuerySecurityScopeContract("record:record", 1, QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.ALL), List.of("public.customer"),
                io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest.calculate(sourceVersion),
                Set.of(), "first-phase-v1");
        var draft = ExchangeQueryVersion.draft(base + 3, query.queryId(), 1, ExchangeConfigSource.ONLINE,
                "select customer_no from public.customer where tenant_id = :__tenantId", QueryDataScope.TENANT,
                source.dataSourceId(), sourceVersion.versionId(), sourceVersion.contentDigest(), contract,
                "{}", "[{\"name\":\"customer_no\",\"type\":\"string\"}]", 1000, 30, 1L, CREATED_AT);
        var pending = draft.submit(2L, SUBMITTED_AT);
        var version = pending.approve(3L, DECIDED_AT);
        queries.createVersion(app, draft);
        assertThat(queries.transitionVersion(app, pending, ExchangeVersionStatus.DRAFT, draft.contentDigest())).isTrue();
        assertThat(queries.transitionVersion(app, version, ExchangeVersionStatus.PENDING_REVIEW, pending.contentDigest())).isTrue();
        queries.saveQuery(app, query.publish(version.versionId(), DECIDED_AT));
        return new SelectionFixture(source.dataSourceId(), query.queryId(), version.versionId());
    }

    private static io.saasforge.security.SecurityContext selectionContext(long app, long tenant) {
        return new io.saasforge.security.SecurityContext(
                new io.saasforge.security.TenantContext(tenant, "tenant-" + tenant, "INTERNAL", "Tenant", 0),
                new io.saasforge.security.AppContext(app, "app-" + app, "App", 0),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 3L, "Viewer", "INTERNAL"),
                Set.of(), Set.of("data-exchange:query:read"),
                List.of(new io.saasforge.security.SecurityDataScope("record:record", DataScopeType.ALL, null)), "selector-test");
    }

    private record SelectionFixture(Long sourceId, Long queryId, Long versionId) { }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void sealedOwnedCandidatesRemainDisabledImmutableAndIsolatedAcrossApps() {
        for (long appId : List.of(1L, 2L)) {
            long base = 89_500_000L + appId * 100;
            var source = ExchangeDataSource.create(base, appId, "sealed-code-db", MetadataScope.APP, null, CREATED_AT);
            dataSources.saveDataSource(appId, source);
            var draft = ExchangeDataSourceVersion.draft(base + 1, base, 1, ExchangeConfigSource.ONLINE,
                    "POSTGRESQL", CredentialMode.CONFIG_REF, "sealed-db", "{}", "{}",
                    TenantIsolationMode.SQL_GUARD, 1L, CREATED_AT);
            dataSources.createVersion(appId, draft);
            jdbcTemplate.update("""
                    insert into metadata_release_bundle (id, app_id, schema_version, origin_bundle_key,
                        bundle_digest, root_count, artifact_count, payload_json, source_actor_type, source_actor_id, created_at)
                    values (?, ?, 2, 'sealed-code', repeat('a',64), 1, 1, '{}'::jsonb, 'SYS_USER', 1, now())
                    """, base + 2, appId);
            jdbcTemplate.update("""
                    insert into metadata_release_installation (id, app_id, bundle_id, operation_tenant_id, binding_set_digest, request_key,
                        content_digest, state, plan_revision, requested_by_type, requested_by_id, created_at, updated_at, version_no)
                    values (?, ?, ?, ?, repeat('b',64), 'sealed-code', repeat('c',64), 'RECEIVED', 1, 'SYS_USER', 1, now(), now(), 0)
                    """, base + 3, appId, base + 2, appId == APP_ID ? TENANT_ID : OTHER_TENANT_ID);
            jdbcTemplate.update("""
                    insert into exchange_data_source_config_revision (id, app_id, data_source_id, data_source_version_id,
                        data_source_version_digest, metadata_scope, current_reference, connection_snapshot,
                        configuration_identity_digest, secret_ciphertext, secret_iv, secret_key_version, created_by, created_at)
                    values (?, ?, ?, ?, ?, 'APP', false, '{}'::jsonb, repeat('d',64), 'test-cipher', 'test-iv', 'test-key', 1, now())
                    """, base + 4, appId, base, base + 1, draft.contentDigest());
            var query = new ExchangeQuery(base + 5, appId, "sealed-code-query", MetadataScope.APP, null, null, false, CREATED_AT, CREATED_AT);
            queries.saveQuery(appId, query);
            var contract = new QuerySecurityScopeContract("test:report", 1, QueryScopeEnforcementMode.SQL_GUARD,
                    Set.of(DataScopeType.ALL), List.of("reporting.sales"), "d".repeat(64), Set.of(), "first-phase-v1");
            var sealed = ExchangeQueryVersion.draft(base + 6, query.queryId(), 1, ExchangeConfigSource.ONLINE,
                    "select amount from reporting.sales where tenant_id = :__tenantId", QueryDataScope.TENANT,
                    base, base + 1, draft.contentDigest(), contract, "{}", "[{\"name\":\"amount\",\"type\":\"number\"}]",
                    1000, 30, 1L, CREATED_AT).seal();
            var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP, appId, null);
            var ref = new io.saasforge.dataexchange.application.release.ExchangeCandidateRef(owner,
                    io.saasforge.dataexchange.application.common.ExchangeResourceType.QUERY, query.queryId(), sealed.versionId(),
                    new io.saasforge.metadata.installation.NativeInstallationReference(base + 3, 1, "a".repeat(64)), TENANT_ID, "b".repeat(64));
            var sourceTarget = new io.saasforge.dataexchange.application.release.ExchangeCandidateBindings.DataSourceTarget(owner,
                    base, base + 1, draft.contentDigest(), base + 4, "d".repeat(64), "e".repeat(64), false, null);
            var bindings = new io.saasforge.dataexchange.application.release.ExchangeCandidateBindings(ref, false, sourceTarget, null, null, null);
            ownedCandidates.seal(ref, sealed, bindings, 1L, CREATED_AT);

            assertThat(queries.findAppShared(appId, query.queryId())).contains(query);
            assertThat(queries.findAppSharedVersion(appId, sealed.versionId())).contains(sealed);
            assertThat(ownedCandidates.find(ref)).isPresent();
            assertThat(queries.findAppSharedVersion(3L - appId, sealed.versionId())).isEmpty();
            assertThat(ownedCandidates.findByVersion(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP, 3L - appId, null), ref.type(), sealed.versionId())).isEmpty();
            assertThat(queries.listPlatformPublishedForTenant(appId, TENANT_ID, 10)).isEmpty();
        }
        assertThatThrownBy(() -> jdbcTemplate.update(
                "update exchange_query_version set query_sql = 'select 1' where id = ?", 89_500_106L))
                .hasMessageContaining("EXCHANGE_INSTALLATION_PUBLICATION_CONTENT_IMMUTABLE");
    }

    @Test
    void platformResourcesAreInvisibleUntilTenantGrantAndGuessedVersionsStayHidden() {
        PublishedConfiguration configuration = savePublishedConfiguration(
                880101L,
                880111L,
                880201L,
                880211L,
                880301L,
                880311L,
                "platform",
                MetadataScope.APP,
                null
        );

        assertAllInvisible(TENANT_ID, configuration);
        assertAllInvisible(OTHER_TENANT_ID, configuration);
        assertAllPagesInvisible(TENANT_ID);
        assertAllPagesInvisible(OTHER_TENANT_ID);

        dataSources.saveGrant(ExchangeDataSourceTenantGrant.create(
                880121L,
                configuration.dataSource().dataSourceId(),
                TENANT_ID,
                3L,
                CREATED_AT
        ));

        assertThat(dataSources.findVisibleByCode(APP_ID, TENANT_ID, configuration.dataSource().dataSourceCode()))
                .contains(configuration.dataSource());
        assertThat(dataSources.findVersion(APP_ID, TENANT_ID, configuration.dataSourceVersion().versionId()))
                .contains(configuration.dataSourceVersion());
        assertThat(queries.findVisibleByCode(APP_ID, TENANT_ID, configuration.query().queryCode()))
                .contains(configuration.query());
        assertThat(queries.findVersion(APP_ID, TENANT_ID, configuration.queryVersion().versionId()))
                .contains(configuration.queryVersion());
        assertThat(templates.findVisibleByCode(APP_ID, TENANT_ID, configuration.template().templateCode()))
                .contains(configuration.template());
        assertThat(templates.findVersion(APP_ID, TENANT_ID, configuration.templateVersion().versionId()))
                .contains(configuration.templateVersion());
        assertThat(dataSources.findVersion(APP_ID, TENANT_ID, configuration.dataSourceVersion().versionId())
                .orElseThrow()
                .contentDigest()).isEqualTo(configuration.dataSourceVersion().contentDigest());
        assertThat(queries.findVersion(APP_ID, TENANT_ID, configuration.queryVersion().versionId())
                .orElseThrow()
                .contentDigest()).isEqualTo(configuration.queryVersion().contentDigest());
        assertThat(templates.findVersion(APP_ID, TENANT_ID, configuration.templateVersion().versionId())
                .orElseThrow()
                .contentDigest()).isEqualTo(configuration.templateVersion().contentDigest());
        assertAllPagesContain(TENANT_ID, configuration);

        assertAllInvisible(OTHER_TENANT_ID, configuration);
        assertAllPagesInvisible(OTHER_TENANT_ID);
        assertThat(dataSources.findVersion(APP_ID, TENANT_ID, 999999999L)).isEmpty();
        assertThat(queries.findVersion(APP_ID, TENANT_ID, 999999999L)).isEmpty();
        assertThat(templates.findVersion(APP_ID, TENANT_ID, 999999999L)).isEmpty();
    }

    @Test
    void managementPageIncludesUngrantedPlatformDataSourcesWithoutChangingTenantVisibility() {
        ExchangeDataSource current = ExchangeDataSource.create(880901L, APP_ID, "CURRENT_APP_DB", MetadataScope.APP, null, CREATED_AT);
        dataSources.saveDataSource(APP_ID, current);

        assertThat(dataSources.page(new ExchangeDataSourcePageQuery(APP_ID, TENANT_ID, null, null, 1, 20)))
                .satisfies(page -> {
                    assertThat(page.items()).isEmpty();
                    assertThat(page.total()).isZero();
                });
        assertThat(dataSources.page(new ExchangeDataSourcePageQuery(APP_ID,
                TENANT_ID, null, null, 1, 20, true
        ))).satisfies(page -> {
            assertThat(page.items()).containsExactly(current);
            assertThat(page.total()).isEqualTo(1L);
        });
    }

    @Test
    void tenantOwnedResourcesAndVersionsNeverCrossTenantBoundary() {
        PublishedConfiguration configuration = savePublishedConfiguration(
                881101L,
                881111L,
                881201L,
                881211L,
                881301L,
                881311L,
                "tenant",
                MetadataScope.TENANT,
                TENANT_ID
        );

        assertThat(dataSources.findVisibleByCode(APP_ID, TENANT_ID, configuration.dataSource().dataSourceCode()))
                .contains(configuration.dataSource());
        assertThat(dataSources.findVersion(APP_ID, TENANT_ID, configuration.dataSourceVersion().versionId()))
                .contains(configuration.dataSourceVersion());
        assertThat(queries.findVisibleByCode(APP_ID, TENANT_ID, configuration.query().queryCode()))
                .contains(configuration.query());
        assertThat(queries.findVersion(APP_ID, TENANT_ID, configuration.queryVersion().versionId()))
                .contains(configuration.queryVersion());
        assertThat(templates.findVisibleByCode(APP_ID, TENANT_ID, configuration.template().templateCode()))
                .contains(configuration.template());
        assertThat(templates.findVersion(APP_ID, TENANT_ID, configuration.templateVersion().versionId()))
                .contains(configuration.templateVersion());
        assertAllPagesContain(TENANT_ID, configuration);

        assertAllInvisible(OTHER_TENANT_ID, configuration);
        assertAllPagesInvisible(OTHER_TENANT_ID);
    }

    @Test
    void tenantResourcesOverrideGrantedPlatformResourcesWithTheSameCode() {
        PublishedConfiguration platform = savePublishedConfiguration(
                882101L,
                882111L,
                882201L,
                882211L,
                882301L,
                882311L,
                "shared",
                MetadataScope.APP,
                null
        );
        dataSources.saveGrant(ExchangeDataSourceTenantGrant.create(
                882121L,
                platform.dataSource().dataSourceId(),
                TENANT_ID,
                3L,
                CREATED_AT
        ));
        PublishedConfiguration tenant = savePublishedConfiguration(
                883101L,
                883111L,
                883201L,
                883211L,
                883301L,
                883311L,
                "shared",
                MetadataScope.TENANT,
                TENANT_ID
        );

        assertThat(dataSources.findVisibleByCode(APP_ID, TENANT_ID, "shared-source"))
                .contains(tenant.dataSource());
        assertThat(queries.findVisibleByCode(APP_ID, TENANT_ID, "shared-query"))
                .contains(tenant.query());
        assertThat(templates.findVisibleByCode(APP_ID, TENANT_ID, "shared-template"))
                .contains(tenant.template());
        assertAllPagesContain(TENANT_ID, tenant);
    }

    @Test
    void reviewerCanFindPendingPlatformQueryWithoutExposingItToOrdinaryOrOtherAppLists() {
        PublishedConfiguration source = savePublishedConfiguration(
                885101L, 885111L, 885201L, 885211L, 885301L, 885311L,
                "review-source", MetadataScope.APP, null
        );
        ExchangeQuery pendingQuery = ExchangeQuery.create(885401L, APP_ID, "pending-financial-query", MetadataScope.APP, null, CREATED_AT);
        queries.saveQuery(APP_ID, pendingQuery);
        ExchangeQueryVersion draft = ExchangeQueryVersion.draft(
                885411L, pendingQuery.queryId(), 1, ExchangeConfigSource.ONLINE,
                "select account_code from sample_reporting.account_facts where tenant_id = :__tenantId",
                QueryDataScope.TENANT, source.dataSource().dataSourceId(),
                source.dataSourceVersion().versionId(), source.dataSourceVersion().contentDigest(),
                repositoryScopeContract("sample_reporting.account_facts"),
                "{\"type\":\"object\"}", "{\"type\":\"array\"}", 1000, 30, 1L, CREATED_AT
        );
        queries.createVersion(APP_ID, draft);
        ExchangeQueryVersion pending = draft.submit(2L, SUBMITTED_AT);
        assertThat(queries.transitionVersion(APP_ID, pending, ExchangeVersionStatus.DRAFT,
                draft.contentDigest())).isTrue();

        ExchangeQuery otherAppQuery = ExchangeQuery.create(885501L, 1L, "other-app-financial-query", MetadataScope.APP, null, CREATED_AT);
        queries.saveQuery(1L, otherAppQuery);

        assertThat(queries.page(new ExchangeQueryPageQuery(APP_ID, TENANT_ID, null, null, 1, 20))
                .items()).doesNotContain(pendingQuery);
        assertThat(queries.page(new ExchangeQueryPageQuery(APP_ID, TENANT_ID, null, null, 1, 20, true))
                .items()).contains(pendingQuery).doesNotContain(otherAppQuery);
        assertThat(queries.findLatestOpenVersionIdForManagement(APP_ID, TENANT_ID, pendingQuery.queryId()))
                .contains(pending.versionId());
        assertThat(queries.page(new ExchangeQueryPageQuery(1L, TENANT_ID, null, null, 1, 20, true))
                .items()).contains(otherAppQuery).doesNotContain(pendingQuery);
        assertThat(queries.findLatestOpenVersionIdForManagement(1L, TENANT_ID, pendingQuery.queryId()))
                .isEmpty();
    }

    @Test
    void platformTemplatesRequireValidImportStructureOrAPlatformQuery() {
        PublishedTemplate validImport = savePublishedTemplate(
                884301L,
                884311L,
                "valid-import",
                ExchangeDirection.IMPORT,
                ExchangeProcessingMode.STRICT_TEMPLATE,
                "import-template-file",
                null,
                "customer-import-handler",
                ImportCommitMode.ATOMIC,
                ImportExecutionMode.AUTO_EXECUTE
        );
        PublishedTemplate invalidExport = savePublishedTemplate(
                884401L,
                884411L,
                "invalid-export",
                ExchangeDirection.EXPORT,
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                null,
                null,
                null,
                null
        );
        PublishedConfiguration platform = savePublishedConfiguration(
                884501L,
                884511L,
                884601L,
                884611L,
                884701L,
                884711L,
                "query-scope",
                MetadataScope.APP,
                null
        );
        dataSources.saveGrant(ExchangeDataSourceTenantGrant.create(
                884521L,
                platform.dataSource().dataSourceId(),
                TENANT_ID,
                3L,
                CREATED_AT
        ));
        PublishedTemplate validTemplateFillExport = savePublishedTemplate(
                884921L,
                884922L,
                "valid-template-fill-export",
                ExchangeDirection.EXPORT,
                ExchangeProcessingMode.TEMPLATE_FILL,
                "export-template-file",
                platform.queryVersion().versionId(),
                null,
                null,
                null
        );
        PublishedTemplate importWithQuery = savePublishedTemplate(
                884931L,
                884932L,
                "invalid-import-with-query",
                ExchangeDirection.IMPORT,
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                platform.queryVersion().versionId(),
                null,
                null,
                null
        );
        PublishedTemplate exportWithImportFields = savePublishedTemplate(
                884941L,
                884942L,
                "invalid-export-with-import-fields",
                ExchangeDirection.EXPORT,
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                platform.queryVersion().versionId(),
                "must-not-be-present",
                ImportCommitMode.ATOMIC,
                ImportExecutionMode.AUTO_EXECUTE
        );
        ExchangeQuery tenantQuery = ExchangeQuery.create(884801L, APP_ID, "tenant-query", MetadataScope.TENANT, TENANT_ID, CREATED_AT);
        queries.saveQuery(APP_ID, tenantQuery);
        ExchangeQueryVersion tenantQueryVersion = savePublishedQueryVersion(
                884811L,
                tenantQuery.queryId(),
                platform.dataSource(),
                platform.dataSourceVersion()
        );
        queries.saveQuery(APP_ID, tenantQuery.publish(tenantQueryVersion.versionId(), DECIDED_AT));
        PublishedTemplate platformTemplateWithTenantQuery = savePublishedTemplate(
                884901L,
                884911L,
                "platform-tenant-query",
                ExchangeDirection.EXPORT,
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                tenantQueryVersion.versionId(),
                null,
                null,
                null
        );

        assertThat(templates.findVisibleByCode(APP_ID, TENANT_ID, validImport.template().templateCode()))
                .contains(validImport.template());
        assertThat(templates.findVersion(APP_ID, TENANT_ID, validImport.version().versionId()))
                .contains(validImport.version());
        assertThat(templates.findVisibleByCode(APP_ID, TENANT_ID, platform.template().templateCode()))
                .contains(platform.template());
        assertThat(templates.findVersion(APP_ID, TENANT_ID, platform.templateVersion().versionId()))
                .contains(platform.templateVersion());
        assertThat(templates.findVisibleByCode(APP_ID,
                TENANT_ID,
                validTemplateFillExport.template().templateCode()
        )).contains(validTemplateFillExport.template());
        assertThat(templates.findVersion(APP_ID, TENANT_ID, validTemplateFillExport.version().versionId()))
                .contains(validTemplateFillExport.version());
        assertThat(templates.findVisibleByCode(APP_ID, TENANT_ID, invalidExport.template().templateCode())).isEmpty();
        assertThat(templates.findVersion(APP_ID, TENANT_ID, invalidExport.version().versionId())).isEmpty();
        assertThat(templates.findVisibleByCode(APP_ID, TENANT_ID, importWithQuery.template().templateCode())).isEmpty();
        assertThat(templates.findVersion(APP_ID, TENANT_ID, importWithQuery.version().versionId())).isEmpty();
        assertThat(templates.findVisibleByCode(APP_ID,
                TENANT_ID,
                exportWithImportFields.template().templateCode()
        )).isEmpty();
        assertThat(templates.findVersion(APP_ID, TENANT_ID, exportWithImportFields.version().versionId())).isEmpty();
        assertThat(templates.findVisibleByCode(APP_ID,
                TENANT_ID,
                platformTemplateWithTenantQuery.template().templateCode()
        )).isEmpty();
        assertThat(templates.findVersion(APP_ID,
                TENANT_ID,
                platformTemplateWithTenantQuery.version().versionId()
        )).isEmpty();
        assertThat(templates.page(new ExchangeTemplatePageQuery(APP_ID, TENANT_ID, null, null, 1, 20)).items())
                .contains(validImport.template(), platform.template(), validTemplateFillExport.template())
                .doesNotContain(
                        invalidExport.template(),
                        importWithQuery.template(),
                        exportWithImportFields.template(),
                        platformTemplateWithTenantQuery.template()
                );
    }

    @Test
    void trustedCodeVersionsCanBeInsertedPublishedButRejectOnlineOrReviewStates() {
        ExchangeDataSource dataSource = ExchangeDataSource.create(889101L, APP_ID, "trusted-code-source", MetadataScope.TENANT, TENANT_ID, CREATED_AT);
        dataSources.saveDataSource(APP_ID, dataSource);
        ExchangeDataSourceVersion dataSourceCodeDraft = ExchangeDataSourceVersion.draft(
                889111L,
                dataSource.dataSourceId(),
                1,
                ExchangeConfigSource.CODE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "trusted-code-source-ref",
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"schemas\":[\"reporting\"]}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                CREATED_AT
        );
        ExchangeDataSourceVersion dataSourceCodePending = dataSourceCodeDraft.submit(2L, SUBMITTED_AT);
        ExchangeDataSourceVersion dataSourceCodePublished = dataSourceCodePending.approve(3L, DECIDED_AT);
        ExchangeDataSourceVersion dataSourceOnlinePublished = ExchangeDataSourceVersion.draft(
                889112L,
                dataSource.dataSourceId(),
                2,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "trusted-code-source-ref",
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"schemas\":[\"reporting\"]}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                CREATED_AT
        ).submit(2L, SUBMITTED_AT).approve(3L, DECIDED_AT);
        assertTrustedCodeCreation(
                dataSourceCodeDraft,
                dataSourceCodePending,
                dataSourceCodePublished,
                dataSourceOnlinePublished,
                version -> dataSources.createPublishedCodeVersion(APP_ID, version),
                versionId -> dataSources.findVersion(APP_ID, TENANT_ID, versionId).orElseThrow(),
                ExchangeDataSourceVersion::source,
                ExchangeDataSourceVersion::status
        );

        ExchangeQuery query = ExchangeQuery.create(889201L, APP_ID, "trusted-code-query", MetadataScope.TENANT, TENANT_ID, CREATED_AT);
        queries.saveQuery(APP_ID, query);
        ExchangeQueryVersion queryCodeDraft = ExchangeQueryVersion.draft(
                889211L,
                query.queryId(),
                1,
                ExchangeConfigSource.CODE,
                "select customer_no from customer where tenant_id = :tenantId",
                QueryDataScope.TENANT,
                dataSource.dataSourceId(),
                dataSourceCodePublished.versionId(),
                dataSourceCodePublished.contentDigest(),
                repositoryScopeContract("public.customer"),
                "{\"type\":\"object\"}",
                "{\"type\":\"array\"}",
                1000,
                30,
                1L,
                CREATED_AT
        );
        ExchangeQueryVersion queryCodePending = queryCodeDraft.submit(2L, SUBMITTED_AT);
        ExchangeQueryVersion queryCodePublished = queryCodePending.approve(3L, DECIDED_AT);
        ExchangeQueryVersion queryOnlinePublished = ExchangeQueryVersion.draft(
                889212L,
                query.queryId(),
                2,
                ExchangeConfigSource.ONLINE,
                "select customer_no from customer where tenant_id = :tenantId",
                QueryDataScope.TENANT,
                dataSource.dataSourceId(),
                dataSourceCodePublished.versionId(),
                dataSourceCodePublished.contentDigest(),
                repositoryScopeContract("public.customer"),
                "{\"type\":\"object\"}",
                "{\"type\":\"array\"}",
                1000,
                30,
                1L,
                CREATED_AT
        ).submit(2L, SUBMITTED_AT).approve(3L, DECIDED_AT);
        assertTrustedCodeCreation(
                queryCodeDraft,
                queryCodePending,
                queryCodePublished,
                queryOnlinePublished,
                version -> queries.createPublishedCodeVersion(APP_ID, version),
                versionId -> queries.findVersion(APP_ID, TENANT_ID, versionId).orElseThrow(),
                ExchangeQueryVersion::source,
                ExchangeQueryVersion::status
        );

        ExchangeTemplate template = ExchangeTemplate.create(889301L, APP_ID, "trusted-code-template", ExchangeDirection.EXPORT, MetadataScope.TENANT, TENANT_ID, CREATED_AT);
        templates.saveTemplate(APP_ID, template);
        ExchangeTemplateVersion templateCodeDraft = ExchangeTemplateVersion.draft(
                889311L,
                template.templateId(),
                1,
                ExchangeConfigSource.CODE,
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                queryCodePublished.versionId(),
                null,
                null,
                null,
                "{\"columns\":[\"customer_no\"]}",
                1000,
                60,
                1L,
                CREATED_AT
        );
        ExchangeTemplateVersion templateCodePending = templateCodeDraft.submit(2L, SUBMITTED_AT);
        ExchangeTemplateVersion templateCodePublished = templateCodePending.approve(3L, DECIDED_AT);
        ExchangeTemplateVersion templateOnlinePublished = ExchangeTemplateVersion.draft(
                889312L,
                template.templateId(),
                2,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                queryCodePublished.versionId(),
                null,
                null,
                null,
                "{\"columns\":[\"customer_no\"]}",
                1000,
                60,
                1L,
                CREATED_AT
        ).submit(2L, SUBMITTED_AT).approve(3L, DECIDED_AT);
        assertTrustedCodeCreation(
                templateCodeDraft,
                templateCodePending,
                templateCodePublished,
                templateOnlinePublished,
                version -> templates.createPublishedCodeVersion(APP_ID, version),
                versionId -> templates.findVersion(APP_ID, TENANT_ID, versionId).orElseThrow(),
                ExchangeTemplateVersion::source,
                ExchangeTemplateVersion::status
        );
    }

    @Test
    void dataSourceVersionWritesAreDraftOnlyAndCompareAndSetProtected() {
        ExchangeDataSource dataSource = ExchangeDataSource.create(885101L, APP_ID, "cas-source", MetadataScope.TENANT, TENANT_ID, CREATED_AT);
        dataSources.saveDataSource(APP_ID, dataSource);
        ExchangeDataSourceVersion draft = ExchangeDataSourceVersion.draft(
                885111L,
                dataSource.dataSourceId(),
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "cas-source-ref",
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"maxPoolSize\":4}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                CREATED_AT
        );

        assertSafeVersionWrites(
                draft,
                version -> dataSources.createVersion(APP_ID, version),
                (version, expectedDigest) -> dataSources.updateDraft(APP_ID, version, expectedDigest),
                (version, expectedStatus, expectedDigest) ->
                        dataSources.transitionVersion(APP_ID, version, expectedStatus, expectedDigest),
                version -> forgeDataSourceIdentity(
                        version,
                        version.dataSourceId(),
                        version.versionNo(),
                        ExchangeConfigSource.CODE
                ),
                version -> forgeDataSourceIdentity(
                        version,
                        version.dataSourceId() + 1,
                        version.versionNo(),
                        version.source()
                ),
                version -> forgeDataSourceIdentity(
                        version,
                        version.dataSourceId(),
                        version.versionNo() + 1,
                        version.source()
                ),
                version -> version.editConfiguration(
                        "{\"host\":\"edited.internal\",\"port\":5432,\"database\":\"reporting\"}",
                        "{\"maxPoolSize\":5}",
                        4L,
                        SUBMITTED_AT.minusSeconds(1)
                ),
                version -> version.editConfiguration(
                        "{\"host\":\"stale.internal\",\"port\":5432,\"database\":\"reporting\"}",
                        "{\"maxPoolSize\":6}",
                        5L,
                        SUBMITTED_AT.minusSeconds(1)
                ),
                version -> version.submit(2L, SUBMITTED_AT),
                version -> version.approve(3L, DECIDED_AT),
                ExchangeDataSourceVersion::contentDigest,
                ExchangeDataSourceVersion::status,
                versionId -> dataSources.findVersion(APP_ID, TENANT_ID, versionId).orElseThrow()
        );
    }

    @Test
    void queryVersionWritesAreDraftOnlyAndCompareAndSetProtected() {
        ExchangeDataSource dataSource = ExchangeDataSource.create(886101L, APP_ID, "query-cas-source", MetadataScope.TENANT, TENANT_ID, CREATED_AT);
        ExchangeDataSourceVersion dataSourceDraft = ExchangeDataSourceVersion.draft(
                886111L,
                dataSource.dataSourceId(),
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "query-cas-source-ref",
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"maxPoolSize\":4}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                CREATED_AT
        );
        dataSources.saveDataSource(APP_ID, dataSource);
        dataSources.createVersion(APP_ID, dataSourceDraft);
        ExchangeQuery query = ExchangeQuery.create(886201L, APP_ID, "cas-query", MetadataScope.TENANT, TENANT_ID, CREATED_AT);
        queries.saveQuery(APP_ID, query);
        ExchangeQueryVersion draft = ExchangeQueryVersion.draft(
                886211L,
                query.queryId(),
                1,
                ExchangeConfigSource.ONLINE,
                "select 1 as value",
                QueryDataScope.TENANT,
                dataSource.dataSourceId(),
                dataSourceDraft.versionId(),
                dataSourceDraft.contentDigest(),
                repositoryScopeContract("public.customer"),
                "{\"type\":\"object\"}",
                "{\"type\":\"array\"}",
                1000,
                30,
                1L,
                CREATED_AT
        );

        assertSafeVersionWrites(
                draft,
                version -> queries.createVersion(APP_ID, version),
                (version, expectedDigest) -> queries.updateDraft(APP_ID, version, expectedDigest),
                (version, expectedStatus, expectedDigest) ->
                        queries.transitionVersion(APP_ID, version, expectedStatus, expectedDigest),
                version -> forgeQueryIdentity(
                        version,
                        version.queryId(),
                        version.versionNo(),
                        ExchangeConfigSource.CODE
                ),
                version -> forgeQueryIdentity(
                        version,
                        version.queryId() + 1,
                        version.versionNo(),
                        version.source()
                ),
                version -> forgeQueryIdentity(
                        version,
                        version.queryId(),
                        version.versionNo() + 1,
                        version.source()
                ),
                version -> version.editSql("select 2 as value", 4L, SUBMITTED_AT.minusSeconds(1)),
                version -> version.editSql("select 3 as value", 5L, SUBMITTED_AT.minusSeconds(1)),
                version -> version.submit(2L, SUBMITTED_AT),
                version -> version.approve(3L, DECIDED_AT),
                ExchangeQueryVersion::contentDigest,
                ExchangeQueryVersion::status,
                versionId -> queries.findVersion(APP_ID, TENANT_ID, versionId).orElseThrow()
        );
    }

    @Test
    void templateVersionWritesAreDraftOnlyAndCompareAndSetProtected() {
        ExchangeTemplate template = ExchangeTemplate.create(887301L, APP_ID, "cas-template", ExchangeDirection.IMPORT, MetadataScope.TENANT, TENANT_ID, CREATED_AT);
        templates.saveTemplate(APP_ID, template);
        ExchangeTemplateVersion draft = ExchangeTemplateVersion.draft(
                887311L,
                template.templateId(),
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.STRICT_TEMPLATE,
                "cas-template-file",
                null,
                "cas-import-handler",
                ImportCommitMode.ATOMIC,
                ImportExecutionMode.AUTO_EXECUTE,
                "{\"columns\":[\"customer_no\"]}",
                1000,
                60,
                1L,
                CREATED_AT
        );

        assertSafeVersionWrites(
                draft,
                version -> templates.createVersion(APP_ID, version),
                (version, expectedDigest) -> templates.updateDraft(APP_ID, version, expectedDigest),
                (version, expectedStatus, expectedDigest) ->
                        templates.transitionVersion(APP_ID, version, expectedStatus, expectedDigest),
                version -> forgeTemplateIdentity(
                        version,
                        version.templateId(),
                        version.versionNo(),
                        ExchangeConfigSource.CODE
                ),
                version -> forgeTemplateIdentity(
                        version,
                        version.templateId() + 1,
                        version.versionNo(),
                        version.source()
                ),
                version -> forgeTemplateIdentity(
                        version,
                        version.templateId(),
                        version.versionNo() + 1,
                        version.source()
                ),
                version -> version.editDefinition(
                        "{\"columns\":[\"customer_no\",\"name\"]}",
                        4L,
                        SUBMITTED_AT.minusSeconds(1)
                ),
                version -> version.editDefinition(
                        "{\"columns\":[\"stale\"]}",
                        5L,
                        SUBMITTED_AT.minusSeconds(1)
                ),
                version -> version.submit(2L, SUBMITTED_AT),
                version -> version.approve(3L, DECIDED_AT),
                ExchangeTemplateVersion::contentDigest,
                ExchangeTemplateVersion::status,
                versionId -> templates.findVersion(APP_ID, TENANT_ID, versionId).orElseThrow()
        );
    }

    @Test
    void legacyCredentialColumnsStayOutsideTheCurrentVersionProjection() {
        ExchangeDataSource dataSource = ExchangeDataSource.create(888101L, APP_ID, "encrypted-source", MetadataScope.TENANT, TENANT_ID, CREATED_AT);
        EncryptedCredentialEnvelope envelope = new EncryptedCredentialEnvelope(
                "ciphertext-material",
                "initialization-vector",
                "key-v2"
        );
        ExchangeDataSourceVersion version = ExchangeDataSourceVersion.draft(
                888111L,
                dataSource.dataSourceId(),
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.ENCRYPTED_DB,
                null,
                envelope,
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"maxPoolSize\":4}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                CREATED_AT
        );

        dataSources.saveDataSource(APP_ID, dataSource);
        dataSources.createVersion(APP_ID, version);

        var visible = dataSources.findVersion(APP_ID, TENANT_ID, version.versionId()).orElseThrow();
        assertThat(visible.credentialEnvelope()).isNull();
        assertThat(visible.legacyMaterialOmitted()).isTrue();
        assertThat(visible).usingRecursiveComparison()
                .ignoringFields("credentialEnvelope", "legacyMaterialOmitted").isEqualTo(version);
        assertThat(version.toString()).doesNotContain("ciphertext-material", "initialization-vector");
        assertThat(visible.toString()).doesNotContain("ciphertext-material", "initialization-vector");
        assertThat(jdbcTemplate.queryForMap(
                """
                select config_ref, secret_ciphertext, secret_iv, secret_key_version
                from exchange_data_source_version
                where id = ?
                """,
                version.versionId()
        )).containsEntry("secret_ciphertext", envelope.ciphertext())
                .containsEntry("secret_iv", envelope.iv())
                .containsEntry("secret_key_version", envelope.keyVersion())
                .containsEntry("config_ref", null);
    }

    @Test
    void task3TenantManagementLookupsExcludePlatformAndExplicitPlatformLookupsRemainAvailable() {
        PublishedConfiguration platform = savePublishedConfiguration(
                890101L, 890111L, 890201L, 890211L, 890301L, 890311L,
                "task3-platform", MetadataScope.APP, null
        );
        PublishedConfiguration tenant = savePublishedConfiguration(
                891101L, 891111L, 891201L, 891211L, 891301L, 891311L,
                "task3-tenant", MetadataScope.TENANT, TENANT_ID
        );
        PublishedConfiguration otherTenant = savePublishedConfiguration(
                892101L, 892111L, 892201L, 892211L, 892301L, 892311L,
                "task3-other", MetadataScope.TENANT, OTHER_TENANT_ID
        );

        assertThat(dataSources.findForManagement(APP_ID, TENANT_ID, platform.dataSource().dataSourceId()))
                .isEmpty();
        assertThat(dataSources.findVersionForManagement(APP_ID,
                TENANT_ID,
                platform.dataSourceVersion().versionId()
        )).isEmpty();
        assertThat(queries.findForManagement(APP_ID, TENANT_ID, platform.query().queryId()))
                .isEmpty();
        assertThat(queries.findVersionForManagement(APP_ID, TENANT_ID, platform.queryVersion().versionId()))
                .isEmpty();
        assertThat(templates.findForManagement(APP_ID, TENANT_ID, platform.template().templateId()))
                .isEmpty();
        assertThat(templates.findVersionForManagement(APP_ID,
                TENANT_ID,
                platform.templateVersion().versionId()
        )).isEmpty();
        assertThat(dataSources.findForManagement(APP_ID, TENANT_ID, tenant.dataSource().dataSourceId()))
                .contains(tenant.dataSource());
        assertThat(queries.findForManagement(APP_ID, TENANT_ID, tenant.query().queryId()))
                .contains(tenant.query());
        assertThat(templates.findForManagement(APP_ID, TENANT_ID, tenant.template().templateId()))
                .contains(tenant.template());

        assertThat(dataSources.findForManagement(APP_ID, TENANT_ID, otherTenant.dataSource().dataSourceId()))
                .isEmpty();
        assertThat(dataSources.findVersionForManagement(APP_ID,
                TENANT_ID,
                otherTenant.dataSourceVersion().versionId()
        )).isEmpty();
        assertThat(queries.findForManagement(APP_ID, TENANT_ID, otherTenant.query().queryId())).isEmpty();
        assertThat(queries.findVersionForManagement(APP_ID,
                TENANT_ID,
                otherTenant.queryVersion().versionId()
        )).isEmpty();
        assertThat(templates.findForManagement(APP_ID, TENANT_ID, otherTenant.template().templateId()))
                .isEmpty();
        assertThat(templates.findVersionForManagement(APP_ID,
                TENANT_ID,
                otherTenant.templateVersion().versionId()
        )).isEmpty();
        assertThat(dataSources.findForManagement(APP_ID, TENANT_ID, 999999999L)).isEmpty();
        assertThat(queries.findVersionForManagement(APP_ID, TENANT_ID, 999999999L)).isEmpty();
        assertThat(templates.findForManagement(APP_ID, TENANT_ID, 999999999L)).isEmpty();

        assertThat(dataSources.findAppSharedByCode(APP_ID, platform.dataSource().dataSourceCode()))
                .contains(platform.dataSource());
        assertThat(dataSources.findAppShared(APP_ID, platform.dataSource().dataSourceId()))
                .contains(platform.dataSource());
        assertThat(dataSources.findAppSharedVersion(APP_ID, platform.dataSourceVersion().versionId()))
                .contains(platform.dataSourceVersion());
        assertThat(queries.findAppSharedByCode(APP_ID, platform.query().queryCode())).contains(platform.query());
        assertThat(queries.findAppShared(APP_ID, platform.query().queryId())).contains(platform.query());
        assertThat(queries.findAppSharedVersion(APP_ID, platform.queryVersion().versionId()))
                .contains(platform.queryVersion());
        assertThat(templates.findAppSharedByCode(APP_ID, platform.template().templateCode()))
                .contains(platform.template());
        assertThat(templates.findAppShared(APP_ID, platform.template().templateId()))
                .contains(platform.template());
        assertThat(templates.findAppSharedVersion(APP_ID, platform.templateVersion().versionId()))
                .contains(platform.templateVersion());
    }

    @Test
    void task4AcquisitionLookupIsExactAndPlatformGrantCheckIsExplicit() {
        PublishedConfiguration platform = savePublishedConfiguration(
                895101L, 895111L, 895201L, 895211L, 895301L, 895311L,
                "task4-platform", MetadataScope.APP, null
        );
        PublishedConfiguration tenant = savePublishedConfiguration(
                896101L, 896111L, 896201L, 896211L, 896301L, 896311L,
                "task4-tenant", MetadataScope.TENANT, OTHER_TENANT_ID
        );

        assertThat(dataSources.findForAcquisition(APP_ID, platform.dataSource().dataSourceId()))
                .contains(platform.dataSource());
        assertThat(dataSources.findForAcquisition(APP_ID, tenant.dataSource().dataSourceId()))
                .contains(tenant.dataSource());
        assertThat(dataSources.findForAcquisition(APP_ID, 999999999L)).isEmpty();
        assertThat(dataSources.hasActiveGrant(APP_ID, platform.dataSource().dataSourceId(), TENANT_ID))
                .isFalse();
        assertThat(dataSources.findActiveGrant(APP_ID, platform.dataSource().dataSourceId(), TENANT_ID))
                .isEmpty();
        assertThat(queries.listPlatformPublishedForTenant(APP_ID, TENANT_ID, 201)).isEmpty();

        ExchangeDataSourceTenantGrant grant = new ExchangeDataSourceTenantGrant(
                895121L,
                platform.dataSource().dataSourceId(),
                TENANT_ID,
                3L,
                CREATED_AT,
                7L
        );
        dataSources.saveGrant(grant);

        assertThat(dataSources.hasActiveGrant(APP_ID, platform.dataSource().dataSourceId(), TENANT_ID))
                .isTrue();
        assertThat(dataSources.findActiveGrant(APP_ID, platform.dataSource().dataSourceId(), TENANT_ID))
                .contains(grant);
        assertThat(queries.listPlatformPublishedForTenant(APP_ID, TENANT_ID, 201))
                .containsExactly(platform.query())
                .doesNotContain(tenant.query());
        assertThat(dataSources.hasActiveGrant(APP_ID, platform.dataSource().dataSourceId(), OTHER_TENANT_ID))
                .isFalse();
        assertThat(dataSources.deleteGrant(APP_ID, platform.dataSource().dataSourceId(), TENANT_ID)).isTrue();
        assertThat(dataSources.hasActiveGrant(APP_ID, platform.dataSource().dataSourceId(), TENANT_ID))
                .isFalse();
        assertThat(dataSources.findActiveGrant(APP_ID, platform.dataSource().dataSourceId(), TENANT_ID))
                .isEmpty();
    }

    @Test
    void task4PublishedCatalogQueryStopsAtTheOverflowSentinel() {
        PublishedConfiguration platform = savePublishedConfiguration(
                898101L, 898111L, 898201L, 898211L, 898301L, 898311L,
                "task4-catalog-bound", MetadataScope.APP, null
        );
        dataSources.saveGrant(ExchangeDataSourceTenantGrant.create(
                898121L,
                platform.dataSource().dataSourceId(),
                TENANT_ID,
                3L,
                CREATED_AT
        ));
        for (int index = 0; index < 201; index++) {
            Long queryId = 899000L + index;
            Long versionId = 899500L + index;
            ExchangeQuery query = ExchangeQuery.create(queryId, APP_ID, "task4-overflow-" + String.format("%03d", index), MetadataScope.APP, null, CREATED_AT);
            queries.saveQuery(APP_ID, query);
            ExchangeQueryVersion version = ExchangeQueryVersion.publishedCode(
                    versionId,
                    queryId,
                    1,
                    "select customer_no from customer where tenant_id = :tenantId",
                    QueryDataScope.TENANT,
                    platform.dataSource().dataSourceId(),
                    platform.dataSourceVersion().versionId(),
                    platform.dataSourceVersion().contentDigest(),
                repositoryScopeContract("public.customer"),
                    "{\"type\":\"object\"}",
                    "[{\"name\":\"customer_no\",\"type\":\"string\"}]",
                    1_000,
                    30,
                    CREATED_AT
            , CodeVersionExecution.system("test:exchange-code-registration"));
            queries.createPublishedCodeVersion(APP_ID, version);
            queries.saveQuery(APP_ID, query.publish(versionId, CREATED_AT));
        }

        assertThat(queries.listPlatformPublishedForTenant(APP_ID, TENANT_ID, 201))
                .hasSize(201);
        assertThatThrownBy(() -> queries.listPlatformPublishedForTenant(APP_ID, TENANT_ID, 202))
                .hasMessage("published catalog candidate limit is invalid");
        assertThatThrownBy(() -> queries.listPlatformPublishedForTenant(APP_ID, TENANT_ID, 0))
                .hasMessage("published catalog candidate limit is invalid");
    }

    @Test
    void task4ExactAcquisitionVersionSurvivesNewerDuplicateDigestDraft() {
        PublishedConfiguration tenant = savePublishedConfiguration(
                897101L, 897111L, 897201L, 897211L, 897301L, 897311L,
                "task4-exact-version", MetadataScope.TENANT, TENANT_ID
        );
        ExchangeDataSourceVersion published = tenant.dataSourceVersion();
        ExchangeDataSourceVersion duplicateDraft = ExchangeDataSourceVersion.draft(
                897112L,
                tenant.dataSource().dataSourceId(),
                2,
                published.source(),
                published.databaseType(),
                published.credentialMode(),
                published.configRef(),
                published.credentialEnvelope(),
                published.connectionConfigJson(),
                published.resourcePolicyJson(),
                published.tenantIsolationMode(),
                4L,
                DECIDED_AT.plusSeconds(1)
        );
        assertThat(duplicateDraft.contentDigest()).isEqualTo(published.contentDigest());
        dataSources.createVersion(APP_ID, duplicateDraft);

        assertThat(dataSources.findVersionByDigest(APP_ID,
                tenant.dataSource().dataSourceId(),
                published.contentDigest()
        )).contains(duplicateDraft);
        assertThat(dataSources.findVersionForAcquisition(APP_ID,
                tenant.dataSource().dataSourceId(),
                published.versionId(),
                published.contentDigest()
        )).contains(published);
        assertThat(dataSources.findVersionForAcquisition(APP_ID,
                tenant.dataSource().dataSourceId(),
                duplicateDraft.versionId(),
                duplicateDraft.contentDigest()
        )).contains(duplicateDraft);
        assertThat(dataSources.findVersionForAcquisition(APP_ID,
                tenant.dataSource().dataSourceId(),
                999999999L,
                published.contentDigest()
        )).isEmpty();
        assertThat(dataSources.findVersionForAcquisition(APP_ID,
                tenant.dataSource().dataSourceId(),
                published.versionId(),
                "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"
        )).isEmpty();

        ExchangeDataSourceVersion archived = published.archive(5L, DECIDED_AT.plusSeconds(2));
        assertThat(dataSources.transitionVersion(APP_ID,
                archived,
                ExchangeVersionStatus.PUBLISHED,
                published.contentDigest()
        )).isTrue();
        assertThat(dataSources.findVersionForAcquisition(APP_ID,
                tenant.dataSource().dataSourceId(),
                archived.versionId(),
                archived.contentDigest()
        )).contains(archived);
    }

    @Test
    void dataSourceRepositoryFindsLatestPendingReviewVersionForManagementListBadges() {
        ExchangeDataSource dataSource = ExchangeDataSource.create(897501L, APP_ID, "pending-list-source", MetadataScope.APP, null, CREATED_AT);
        ExchangeDataSourceVersion firstDraft = ExchangeDataSourceVersion.draft(
                897511L,
                dataSource.dataSourceId(),
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "pending-source-ref",
                "{}",
                "{\"schemas\":[\"public\"]}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                CREATED_AT
        );
        ExchangeDataSourceVersion secondDraft = ExchangeDataSourceVersion.draft(
                897512L,
                dataSource.dataSourceId(),
                2,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "pending-source-ref",
                "{}",
                "{\"schemas\":[\"public\"]}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                CREATED_AT.plusSeconds(1)
        );
        ExchangeDataSourceVersion firstPending = firstDraft.submit(2L, SUBMITTED_AT);
        ExchangeDataSourceVersion secondPending = secondDraft.submit(2L, SUBMITTED_AT.plusSeconds(1));

        dataSources.saveDataSource(APP_ID, dataSource);
        dataSources.createVersion(APP_ID, firstDraft);
        assertThat(dataSources.transitionVersion(APP_ID,
                firstPending,
                ExchangeVersionStatus.DRAFT,
                firstDraft.contentDigest()
        )).isTrue();
        dataSources.createVersion(APP_ID, secondDraft);
        assertThat(dataSources.transitionVersion(APP_ID,
                secondPending,
                ExchangeVersionStatus.DRAFT,
                secondDraft.contentDigest()
        )).isTrue();

        assertThat(dataSources.findLatestPendingReviewVersion(APP_ID, dataSource.dataSourceId()))
                .contains(secondPending);
    }

    @Test
    void archivedQueryAndDataSourcePoliciesCanOnlyTightenFromExecutableHistoryToSecurityRevocation() {
        PublishedConfiguration tenant = savePublishedConfiguration(
                897201L, 897211L, 897301L, 897311L, 897401L, 897411L,
                "security-tightening", MetadataScope.TENANT, TENANT_ID
        );
        ExchangeDataSourceVersion retiredDataSource = tenant.dataSourceVersion().archive(
                ExchangeArchiveReason.RETIRED, 5L, DECIDED_AT.plusSeconds(1)
        );
        ExchangeQueryVersion retiredQuery = tenant.queryVersion().archive(
                ExchangeArchiveReason.SUPERSEDED, 5L, DECIDED_AT.plusSeconds(1)
        );
        assertThat(dataSources.transitionVersion(APP_ID,
                retiredDataSource, ExchangeVersionStatus.PUBLISHED, tenant.dataSourceVersion().contentDigest()
        )).isTrue();
        assertThat(queries.transitionVersion(APP_ID,
                retiredQuery, ExchangeVersionStatus.PUBLISHED, tenant.queryVersion().contentDigest()
        )).isTrue();

        ExchangeDataSourceVersion revokedDataSource = retiredDataSource.securityRevoke(
                6L, DECIDED_AT.plusSeconds(2)
        );
        ExchangeQueryVersion revokedQuery = retiredQuery.securityRevoke(6L, DECIDED_AT.plusSeconds(2));
        assertThat(dataSources.tightenExecutionPolicy(APP_ID, revokedDataSource, ExchangeArchiveReason.RETIRED.name()))
                .isTrue();
        assertThat(queries.tightenExecutionPolicy(APP_ID, revokedQuery, ExchangeArchiveReason.SUPERSEDED.name()))
                .isTrue();

        assertThat(dataSources.findVersion(APP_ID, TENANT_ID, revokedDataSource.versionId()))
                .hasValueSatisfying(value -> assertThat(value.isExecutableWhenPinned()).isFalse());
        assertThat(queries.findVersion(APP_ID, TENANT_ID, revokedQuery.versionId()))
                .hasValueSatisfying(value -> assertThat(value.isExecutableWhenPinned()).isFalse());
        assertThat(dataSources.tightenExecutionPolicy(APP_ID, revokedDataSource, ExchangeArchiveReason.RETIRED.name()))
                .isFalse();
        assertThat(queries.tightenExecutionPolicy(APP_ID, revokedQuery, ExchangeArchiveReason.SUPERSEDED.name()))
                .isFalse();
    }

    @Test
    void task3DigestSequenceAndCurrentPointersAreCasProtected() {
        PublishedConfiguration tenant = savePublishedConfiguration(
                893101L, 893111L, 893201L, 893211L, 893301L, 893311L,
                "task3-cas", MetadataScope.TENANT, TENANT_ID
        );

        assertThat(dataSources.findVersionByDigest(APP_ID,
                tenant.dataSource().dataSourceId(),
                tenant.dataSourceVersion().contentDigest()
        )).contains(tenant.dataSourceVersion());
        assertThat(queries.findVersionByDigest(APP_ID,
                tenant.query().queryId(),
                tenant.queryVersion().contentDigest()
        )).contains(tenant.queryVersion());
        assertThat(templates.findVersionByDigest(APP_ID,
                tenant.template().templateId(),
                tenant.templateVersion().contentDigest()
        )).contains(tenant.templateVersion());
        assertThat(dataSources.nextVersionNo(APP_ID, tenant.dataSource().dataSourceId())).isEqualTo(2);
        assertThat(queries.nextVersionNo(APP_ID, tenant.query().queryId())).isEqualTo(2);
        assertThat(templates.nextVersionNo(APP_ID, tenant.template().templateId())).isEqualTo(2);

        assertThat(dataSources.compareAndSetCurrentPublishedVersion(APP_ID,
                TENANT_ID,
                tenant.dataSource().dataSourceId(),
                tenant.dataSourceVersion().versionId(),
                tenant.dataSourceVersion().versionId(),
                DECIDED_AT.plusSeconds(1)
        )).isTrue();
        assertThat(dataSources.compareAndSetCurrentPublishedVersion(APP_ID,
                TENANT_ID,
                tenant.dataSource().dataSourceId(),
                999999999L,
                tenant.dataSourceVersion().versionId(),
                DECIDED_AT.plusSeconds(2)
        )).isFalse();
        assertThat(queries.compareAndSetCurrentPublishedVersion(APP_ID,
                TENANT_ID,
                tenant.query().queryId(),
                tenant.queryVersion().versionId(),
                tenant.queryVersion().versionId(),
                DECIDED_AT.plusSeconds(1)
        )).isTrue();
        assertThat(queries.compareAndSetCurrentPublishedVersion(APP_ID,
                TENANT_ID,
                tenant.query().queryId(),
                999999999L,
                tenant.queryVersion().versionId(),
                DECIDED_AT.plusSeconds(2)
        )).isFalse();
        assertThat(templates.compareAndSetCurrentPublishedVersion(APP_ID,
                TENANT_ID,
                tenant.template().templateId(),
                tenant.templateVersion().versionId(),
                tenant.templateVersion().versionId(),
                DECIDED_AT.plusSeconds(1)
        )).isTrue();
        assertThat(templates.compareAndSetCurrentPublishedVersion(APP_ID,
                TENANT_ID,
                tenant.template().templateId(),
                999999999L,
                tenant.templateVersion().versionId(),
                DECIDED_AT.plusSeconds(2)
        )).isFalse();
    }

    @Test
    void task3PlatformCurrentPointersUsePlatformOnlyCas() {
        PublishedConfiguration platform = savePublishedConfiguration(
                894101L, 894111L, 894201L, 894211L, 894301L, 894311L,
                "task3-platform-cas", MetadataScope.APP, null
        );

        assertThat(dataSources.compareAndSetAppSharedCurrentPublishedVersion(APP_ID,
                platform.dataSource().dataSourceId(),
                platform.dataSourceVersion().versionId(),
                platform.dataSourceVersion().versionId(),
                DECIDED_AT.plusSeconds(1)
        )).isTrue();
        assertThat(dataSources.compareAndSetCurrentPublishedVersion(APP_ID,
                TENANT_ID,
                platform.dataSource().dataSourceId(),
                platform.dataSourceVersion().versionId(),
                null,
                DECIDED_AT.plusSeconds(2)
        )).isFalse();
        assertThat(queries.compareAndSetAppSharedCurrentPublishedVersion(APP_ID,
                platform.query().queryId(),
                platform.queryVersion().versionId(),
                platform.queryVersion().versionId(),
                DECIDED_AT.plusSeconds(1)
        )).isTrue();
        assertThat(queries.compareAndSetAppSharedCurrentPublishedVersion(APP_ID,
                platform.query().queryId(),
                999999999L,
                platform.queryVersion().versionId(),
                DECIDED_AT.plusSeconds(2)
        )).isFalse();
        assertThat(templates.compareAndSetAppSharedCurrentPublishedVersion(APP_ID,
                platform.template().templateId(),
                platform.templateVersion().versionId(),
                platform.templateVersion().versionId(),
                DECIDED_AT.plusSeconds(1)
        )).isTrue();
        assertThat(templates.compareAndSetAppSharedCurrentPublishedVersion(APP_ID,
                platform.template().templateId(),
                999999999L,
                platform.templateVersion().versionId(),
                DECIDED_AT.plusSeconds(2)
        )).isFalse();
    }

    @Test
    void task3NarrowEnabledUpdatesPreserveConcurrentPointersAndGrantRevocationReportsAbsence() {
        PublishedConfiguration platform = savePublishedConfiguration(
                895101L, 895111L, 895201L, 895211L, 895301L, 895311L,
                "task3-mutation", MetadataScope.APP, null
        );
        dataSources.saveGrant(ExchangeDataSourceTenantGrant.create(
                895121L,
                platform.dataSource().dataSourceId(),
                TENANT_ID,
                3L,
                CREATED_AT
        ));

        ExchangeDataSource staleDataSource = platform.dataSource();
        ExchangeQuery staleQuery = platform.query();
        ExchangeTemplate staleTemplate = platform.template();
        Instant newerPublishedAt = DECIDED_AT.plusSeconds(1);
        ExchangeDataSourceVersion newerDataSourceDraft = ExchangeDataSourceVersion.draft(
                895112L,
                platform.dataSource().dataSourceId(),
                2,
                ExchangeConfigSource.CODE,
                platform.dataSourceVersion().databaseType(),
                platform.dataSourceVersion().credentialMode(),
                platform.dataSourceVersion().configRef(),
                platform.dataSourceVersion().credentialEnvelope(),
                platform.dataSourceVersion().connectionConfigJson(),
                platform.dataSourceVersion().resourcePolicyJson(),
                platform.dataSourceVersion().tenantIsolationMode(),
                4L,
                newerPublishedAt
        );
        ExchangeDataSourceVersion newerDataSourceVersion = newerDataSourceDraft
                .submit(5L, newerPublishedAt.plusSeconds(1))
                .approve(6L, newerPublishedAt.plusSeconds(2));
        dataSources.createPublishedCodeVersion(APP_ID, newerDataSourceVersion);
        ExchangeQueryVersion newerQueryVersion = ExchangeQueryVersion.publishedCode(
                895212L,
                platform.query().queryId(),
                2,
                platform.queryVersion().sql(),
                platform.queryVersion().dataScope(),
                platform.dataSource().dataSourceId(),
                newerDataSourceVersion.versionId(),
                newerDataSourceVersion.contentDigest(),
                platform.queryVersion().securityScopeContract(),
                platform.queryVersion().parameterSchemaJson(),
                platform.queryVersion().outputSchemaJson(),
                platform.queryVersion().maxRows(),
                platform.queryVersion().queryTimeoutSeconds(),
                newerPublishedAt
        , CodeVersionExecution.system("test:exchange-code-registration"));
        queries.createPublishedCodeVersion(APP_ID, newerQueryVersion);
        ExchangeTemplateVersion newerTemplateVersion = ExchangeTemplateVersion.publishedCode(
                895312L,
                platform.template().templateId(),
                2,
                platform.templateVersion().processingMode(),
                platform.templateVersion().templateFileCode(),
                newerQueryVersion.versionId(),
                platform.templateVersion().importHandlerCode(),
                platform.templateVersion().importCommitMode(),
                platform.templateVersion().importExecutionMode(),
                platform.templateVersion().definitionJson(),
                platform.templateVersion().maxRows(),
                platform.templateVersion().timeoutSeconds(),
                newerPublishedAt
        , CodeVersionExecution.system("test:exchange-code-registration"));
        templates.createPublishedCodeVersion(APP_ID, newerTemplateVersion);

        assertThat(dataSources.compareAndSetAppSharedCurrentPublishedVersion(APP_ID,
                staleDataSource.dataSourceId(), staleDataSource.currentPublishedVersionId(),
                newerDataSourceVersion.versionId(), DECIDED_AT.plusSeconds(4)
        )).isTrue();
        assertThat(queries.compareAndSetAppSharedCurrentPublishedVersion(APP_ID,
                staleQuery.queryId(), staleQuery.currentPublishedVersionId(),
                newerQueryVersion.versionId(), DECIDED_AT.plusSeconds(4)
        )).isTrue();
        assertThat(templates.compareAndSetAppSharedCurrentPublishedVersion(APP_ID,
                staleTemplate.templateId(), staleTemplate.currentPublishedVersionId(),
                newerTemplateVersion.versionId(), DECIDED_AT.plusSeconds(4)
        )).isTrue();

        assertThat(dataSources.updateAppSharedEnabled(APP_ID,
                platform.dataSource().dataSourceId(), false, DECIDED_AT.plusSeconds(5)
        )).isTrue();
        assertThat(queries.updateAppSharedEnabled(APP_ID,
                platform.query().queryId(), false, DECIDED_AT.plusSeconds(5)
        )).isTrue();
        assertThat(templates.updateAppSharedEnabled(APP_ID,
                platform.template().templateId(), false, DECIDED_AT.plusSeconds(5)
        )).isTrue();

        assertThat(dataSources.findAppShared(APP_ID, platform.dataSource().dataSourceId()))
                .hasValueSatisfying(value -> {
                    assertThat(value.enabled()).isFalse();
                    assertThat(value.currentPublishedVersionId()).isEqualTo(newerDataSourceVersion.versionId());
                });
        assertThat(queries.findAppShared(APP_ID, platform.query().queryId()))
                .hasValueSatisfying(value -> {
                    assertThat(value.enabled()).isFalse();
                    assertThat(value.currentPublishedVersionId()).isEqualTo(newerQueryVersion.versionId());
                });
        assertThat(templates.findAppShared(APP_ID, platform.template().templateId()))
                .hasValueSatisfying(value -> {
                    assertThat(value.enabled()).isFalse();
                    assertThat(value.currentPublishedVersionId()).isEqualTo(newerTemplateVersion.versionId());
                });
        assertThat(dataSources.findVisibleByCode(APP_ID, TENANT_ID, platform.dataSource().dataSourceCode()))
                .isPresent();

        assertThat(dataSources.deleteGrant(APP_ID, platform.dataSource().dataSourceId(), TENANT_ID)).isTrue();
        assertThat(dataSources.deleteGrant(APP_ID, platform.dataSource().dataSourceId(), TENANT_ID)).isFalse();

        assertThat(dataSources.findVisibleByCode(APP_ID, TENANT_ID, platform.dataSource().dataSourceCode()))
                .isEmpty();
        assertThat(queries.findVisibleByCode(APP_ID, TENANT_ID, platform.query().queryCode())).isEmpty();
        assertThat(templates.findVisibleByCode(APP_ID, TENANT_ID, platform.template().templateCode())).isEmpty();
    }

    private PublishedConfiguration savePublishedConfiguration(
            Long dataSourceId,
            Long dataSourceVersionId,
            Long queryId,
            Long queryVersionId,
            Long templateId,
            Long templateVersionId,
            String codePrefix,
            MetadataScope scope,
            Long tenantId
    ) {
        ExchangeDataSource dataSource = ExchangeDataSource.create(dataSourceId, APP_ID, codePrefix + "-source", scope, tenantId, CREATED_AT);
        ExchangeDataSourceVersion dataSourceDraft = ExchangeDataSourceVersion.draft(
                dataSourceVersionId,
                dataSourceId,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                codePrefix + "-source-ref",
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"maxPoolSize\":4}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                CREATED_AT
        );
        ExchangeDataSourceVersion dataSourcePending = dataSourceDraft.submit(2L, SUBMITTED_AT);
        ExchangeDataSourceVersion dataSourceVersion = dataSourcePending.approve(3L, DECIDED_AT);
        dataSources.saveDataSource(APP_ID, dataSource);
        dataSources.createVersion(APP_ID, dataSourceDraft);
        assertThat(dataSources.transitionVersion(APP_ID,
                dataSourcePending,
                ExchangeVersionStatus.DRAFT,
                dataSourceDraft.contentDigest()
        )).isTrue();
        assertThat(dataSources.transitionVersion(APP_ID,
                dataSourceVersion,
                ExchangeVersionStatus.PENDING_REVIEW,
                dataSourcePending.contentDigest()
        )).isTrue();
        dataSource = dataSource.publish(dataSourceVersionId, DECIDED_AT);
        dataSources.saveDataSource(APP_ID, dataSource);

        ExchangeQuery query = ExchangeQuery.create(queryId, APP_ID, codePrefix + "-query", scope, tenantId, CREATED_AT);
        ExchangeQueryVersion queryDraft = ExchangeQueryVersion.draft(
                queryVersionId,
                queryId,
                1,
                ExchangeConfigSource.ONLINE,
                "select customer_no from customer where tenant_id = :tenantId",
                QueryDataScope.TENANT,
                dataSourceId,
                dataSourceVersionId,
                dataSourceVersion.contentDigest(),
                repositoryScopeContract("public.customer"),
                "{\"type\":\"object\"}",
                "{\"type\":\"array\"}",
                1000,
                30,
                1L,
                CREATED_AT
        );
        ExchangeQueryVersion queryPending = queryDraft.submit(2L, SUBMITTED_AT);
        ExchangeQueryVersion queryVersion = queryPending.approve(3L, DECIDED_AT);
        queries.saveQuery(APP_ID, query);
        queries.createVersion(APP_ID, queryDraft);
        assertThat(queries.transitionVersion(APP_ID,
                queryPending,
                ExchangeVersionStatus.DRAFT,
                queryDraft.contentDigest()
        )).isTrue();
        assertThat(queries.transitionVersion(APP_ID,
                queryVersion,
                ExchangeVersionStatus.PENDING_REVIEW,
                queryPending.contentDigest()
        )).isTrue();
        query = query.publish(queryVersionId, DECIDED_AT);
        queries.saveQuery(APP_ID, query);

        ExchangeTemplate template = ExchangeTemplate.create(templateId, APP_ID, codePrefix + "-template", ExchangeDirection.EXPORT, scope, tenantId, CREATED_AT);
        ExchangeTemplateVersion templateDraft = ExchangeTemplateVersion.draft(
                templateVersionId,
                templateId,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                queryVersionId,
                null,
                null,
                null,
                "{\"columns\":[\"customer_no\"],"
                        + "\"precision\":12345678901234567890.123456789012345678901234567890,"
                        + "\"largeExponent\":1e309}",
                1000,
                60,
                1L,
                CREATED_AT
        );
        ExchangeTemplateVersion templatePending = templateDraft.submit(2L, SUBMITTED_AT);
        ExchangeTemplateVersion templateVersion = templatePending.approve(3L, DECIDED_AT);
        templates.saveTemplate(APP_ID, template);
        templates.createVersion(APP_ID, templateDraft);
        assertThat(templates.transitionVersion(APP_ID,
                templatePending,
                ExchangeVersionStatus.DRAFT,
                templateDraft.contentDigest()
        )).isTrue();
        assertThat(templates.transitionVersion(APP_ID,
                templateVersion,
                ExchangeVersionStatus.PENDING_REVIEW,
                templatePending.contentDigest()
        )).isTrue();
        template = template.publish(templateVersionId, DECIDED_AT);
        templates.saveTemplate(APP_ID, template);

        assertThat(templateVersion.definitionJson())
                .contains("12345678901234567890.12345678901234567890123456789")
                .contains("1E+309")
                .doesNotContain("Infinity");

        return new PublishedConfiguration(
                dataSource,
                dataSourceVersion,
                query,
                queryVersion,
                template,
                templateVersion
        );
    }

    private PublishedTemplate savePublishedTemplate(
            Long templateId,
            Long templateVersionId,
            String templateCode,
            ExchangeDirection direction,
            ExchangeProcessingMode processingMode,
            String templateFileCode,
            Long queryVersionId,
            String importHandlerCode,
            ImportCommitMode importCommitMode,
            ImportExecutionMode importExecutionMode
    ) {
        ExchangeTemplate template = ExchangeTemplate.create(templateId, APP_ID, templateCode, direction, MetadataScope.APP, null, CREATED_AT);
        ExchangeTemplateVersion draft = ExchangeTemplateVersion.draft(
                templateVersionId,
                templateId,
                1,
                ExchangeConfigSource.ONLINE,
                processingMode,
                templateFileCode,
                queryVersionId,
                importHandlerCode,
                importCommitMode,
                importExecutionMode,
                "{\"columns\":[\"customer_no\"]}",
                1000,
                60,
                1L,
                CREATED_AT
        );
        ExchangeTemplateVersion pending = draft.submit(2L, SUBMITTED_AT);
        ExchangeTemplateVersion version = pending.approve(3L, DECIDED_AT);
        templates.saveTemplate(APP_ID, template);
        templates.createVersion(APP_ID, draft);
        assertThat(templates.transitionVersion(APP_ID,
                pending,
                ExchangeVersionStatus.DRAFT,
                draft.contentDigest()
        )).isTrue();
        assertThat(templates.transitionVersion(APP_ID,
                version,
                ExchangeVersionStatus.PENDING_REVIEW,
                pending.contentDigest()
        )).isTrue();
        template = template.publish(version.versionId(), DECIDED_AT);
        templates.saveTemplate(APP_ID, template);
        return new PublishedTemplate(template, version);
    }

    private ExchangeQueryVersion savePublishedQueryVersion(
            Long versionId,
            Long queryId,
            ExchangeDataSource dataSource,
            ExchangeDataSourceVersion dataSourceVersion
    ) {
        ExchangeQueryVersion draft = ExchangeQueryVersion.draft(
                versionId,
                queryId,
                1,
                ExchangeConfigSource.ONLINE,
                "select customer_no from customer where tenant_id = :tenantId",
                QueryDataScope.TENANT,
                dataSource.dataSourceId(),
                dataSourceVersion.versionId(),
                dataSourceVersion.contentDigest(),
                repositoryScopeContract("public.customer"),
                "{\"type\":\"object\"}",
                "{\"type\":\"array\"}",
                1000,
                30,
                1L,
                CREATED_AT
        );
        ExchangeQueryVersion pending = draft.submit(2L, SUBMITTED_AT);
        ExchangeQueryVersion published = pending.approve(3L, DECIDED_AT);
        queries.createVersion(APP_ID, draft);
        assertThat(queries.transitionVersion(APP_ID,
                pending,
                ExchangeVersionStatus.DRAFT,
                draft.contentDigest()
        )).isTrue();
        assertThat(queries.transitionVersion(APP_ID,
                published,
                ExchangeVersionStatus.PENDING_REVIEW,
                pending.contentDigest()
        )).isTrue();
        return published;
    }

    private <V> void assertSafeVersionWrites(
            V draft,
            VersionCreator<V> creator,
            DraftUpdater<V> updater,
            VersionTransition<V> transition,
            Function<V, V> sourceForger,
            Function<V, V> parentForger,
            Function<V, V> versionNoForger,
            Function<V, V> editor,
            Function<V, V> staleEditor,
            Function<V, V> submitter,
            Function<V, V> approver,
            Function<V, String> digest,
            Function<V, ExchangeVersionStatus> status,
            Function<Long, V> reader
    ) {
        creator.create(draft);
        assertThat(updater.update(sourceForger.apply(draft), digest.apply(draft))).isFalse();
        assertThat(updater.update(parentForger.apply(draft), digest.apply(draft))).isFalse();
        assertThat(updater.update(versionNoForger.apply(draft), digest.apply(draft))).isFalse();
        assertThat(reader.apply(versionId(draft))).isEqualTo(draft);

        V edited = editor.apply(draft);
        V staleEdit = staleEditor.apply(draft);
        assertThat(updater.update(edited, digest.apply(draft))).isTrue();
        assertThat(updater.update(staleEdit, digest.apply(draft))).isFalse();

        V pending = submitter.apply(edited);
        V published = approver.apply(pending);
        assertThat(transition.transition(
                submitter.apply(parentForger.apply(edited)),
                ExchangeVersionStatus.DRAFT,
                digest.apply(edited)
        )).isFalse();
        assertThat(transition.transition(
                submitter.apply(versionNoForger.apply(edited)),
                ExchangeVersionStatus.DRAFT,
                digest.apply(edited)
        )).isFalse();
        assertThatThrownBy(() -> transition.transition(
                published,
                ExchangeVersionStatus.DRAFT,
                digest.apply(edited)
        )).isInstanceOf(IllegalArgumentException.class);
        assertThat(transition.transition(
                published,
                ExchangeVersionStatus.PENDING_REVIEW,
                digest.apply(pending)
        )).isFalse();
        assertThat(transition.transition(
                pending,
                ExchangeVersionStatus.DRAFT,
                digest.apply(edited)
        )).isTrue();
        assertThat(transition.transition(
                pending,
                ExchangeVersionStatus.DRAFT,
                digest.apply(pending)
        )).isFalse();
        assertThat(transition.transition(
                published,
                ExchangeVersionStatus.PENDING_REVIEW,
                digest.apply(pending)
        )).isTrue();
        assertThat(updater.update(staleEdit, digest.apply(published))).isFalse();
        assertThat(status.apply(reader.apply(versionId(published)))).isEqualTo(ExchangeVersionStatus.PUBLISHED);
        assertThatThrownBy(() -> creator.create(published))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DRAFT");
    }

    private ExchangeDataSourceVersion forgeDataSourceIdentity(
            ExchangeDataSourceVersion version,
            Long dataSourceId,
            int versionNo,
            ExchangeConfigSource source
    ) {
        return ExchangeDataSourceVersion.draft(
                version.versionId(),
                dataSourceId,
                versionNo,
                source,
                version.databaseType(),
                version.credentialMode(),
                version.configRef(),
                version.credentialEnvelope(),
                version.connectionConfigJson(),
                version.resourcePolicyJson(),
                version.tenantIsolationMode(),
                version.audit().createdBy(),
                version.createdAt()
        );
    }

    private static QuerySecurityScopeContract repositoryScopeContract(String protectedRelation) {
        return new QuerySecurityScopeContract(
                "test:repository", 1, QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.ALL), List.of(protectedRelation),
                "d".repeat(64), Set.of(), "first-phase-v1", null);
    }

    private ExchangeQueryVersion forgeQueryIdentity(
            ExchangeQueryVersion version,
            Long queryId,
            int versionNo,
            ExchangeConfigSource source
    ) {
        return ExchangeQueryVersion.draft(
                version.versionId(),
                queryId,
                versionNo,
                source,
                version.sql(),
                version.dataScope(),
                version.dataSourceId(),
                version.dataSourceVersionId(),
                version.dataSourceVersionDigest(),
                version.securityScopeContract(),
                version.parameterSchemaJson(),
                version.outputSchemaJson(),
                version.maxRows(),
                version.queryTimeoutSeconds(),
                version.audit().createdBy(),
                version.createdAt()
        );
    }

    private ExchangeTemplateVersion forgeTemplateIdentity(
            ExchangeTemplateVersion version,
            Long templateId,
            int versionNo,
            ExchangeConfigSource source
    ) {
        return ExchangeTemplateVersion.draft(
                version.versionId(),
                templateId,
                versionNo,
                source,
                version.processingMode(),
                version.templateFileCode(),
                version.queryVersionId(),
                version.importHandlerCode(),
                version.importCommitMode(),
                version.importExecutionMode(),
                version.definitionJson(),
                version.maxRows(),
                version.timeoutSeconds(),
                version.audit().createdBy(),
                version.createdAt()
        );
    }

    private <V> void assertTrustedCodeCreation(
            V codeDraft,
            V codePending,
            V codePublished,
            V onlinePublished,
            VersionCreator<V> trustedCreator,
            Function<Long, V> reader,
            Function<V, ExchangeConfigSource> source,
            Function<V, ExchangeVersionStatus> status
    ) {
        assertThatThrownBy(() -> trustedCreator.create(codeDraft))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> trustedCreator.create(codePending))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> trustedCreator.create(onlinePublished))
                .isInstanceOf(IllegalArgumentException.class);

        trustedCreator.create(codePublished);

        V stored = reader.apply(versionId(codePublished));
        assertThat(source.apply(stored)).isEqualTo(ExchangeConfigSource.CODE);
        assertThat(status.apply(stored)).isEqualTo(ExchangeVersionStatus.PUBLISHED);
    }

    private Long versionId(Object version) {
        if (version instanceof ExchangeDataSourceVersion dataSourceVersion) {
            return dataSourceVersion.versionId();
        }
        if (version instanceof ExchangeQueryVersion queryVersion) {
            return queryVersion.versionId();
        }
        return ((ExchangeTemplateVersion) version).versionId();
    }

    private void assertAllInvisible(Long tenantId, PublishedConfiguration configuration) {
        assertThat(dataSources.findVisibleByCode(APP_ID, tenantId, configuration.dataSource().dataSourceCode())).isEmpty();
        assertThat(dataSources.findVersion(APP_ID, tenantId, configuration.dataSourceVersion().versionId())).isEmpty();
        assertThat(queries.findVisibleByCode(APP_ID, tenantId, configuration.query().queryCode())).isEmpty();
        assertThat(queries.findVersion(APP_ID, tenantId, configuration.queryVersion().versionId())).isEmpty();
        assertThat(templates.findVisibleByCode(APP_ID, tenantId, configuration.template().templateCode())).isEmpty();
        assertThat(templates.findVersion(APP_ID, tenantId, configuration.templateVersion().versionId())).isEmpty();
    }

    private void assertAllPagesContain(Long tenantId, PublishedConfiguration configuration) {
        assertThat(dataSources.page(new ExchangeDataSourcePageQuery(APP_ID, tenantId, null, null, 1, 20)))
                .satisfies(page -> {
                    assertThat(page.items()).containsExactly(configuration.dataSource());
                    assertThat(page.total()).isEqualTo(1L);
                });
        assertThat(queries.page(new ExchangeQueryPageQuery(APP_ID, tenantId, null, null, 1, 20)))
                .satisfies(page -> {
                    assertThat(page.items()).containsExactly(configuration.query());
                    assertThat(page.total()).isEqualTo(1L);
                });
        assertThat(templates.page(new ExchangeTemplatePageQuery(APP_ID, tenantId, null, null, 1, 20)))
                .satisfies(page -> {
                    assertThat(page.items()).containsExactly(configuration.template());
                    assertThat(page.total()).isEqualTo(1L);
                });
    }

    private void assertAllPagesInvisible(Long tenantId) {
        assertThat(dataSources.page(new ExchangeDataSourcePageQuery(APP_ID, tenantId, null, null, 1, 20)))
                .satisfies(page -> {
                    assertThat(page.items()).isEmpty();
                    assertThat(page.total()).isZero();
                });
        assertThat(queries.page(new ExchangeQueryPageQuery(APP_ID, tenantId, null, null, 1, 20)))
                .satisfies(page -> {
                    assertThat(page.items()).isEmpty();
                    assertThat(page.total()).isZero();
                });
        assertThat(templates.page(new ExchangeTemplatePageQuery(APP_ID, tenantId, null, null, 1, 20)))
                .satisfies(page -> {
                    assertThat(page.items()).isEmpty();
                    assertThat(page.total()).isZero();
                });
    }

    private record PublishedConfiguration(
            ExchangeDataSource dataSource,
            ExchangeDataSourceVersion dataSourceVersion,
            ExchangeQuery query,
            ExchangeQueryVersion queryVersion,
            ExchangeTemplate template,
            ExchangeTemplateVersion templateVersion
    ) {
    }

    private record PublishedTemplate(
            ExchangeTemplate template,
            ExchangeTemplateVersion version
    ) {
    }

    @FunctionalInterface
    private interface VersionCreator<V> {

        void create(V version);
    }

    @FunctionalInterface
    private interface DraftUpdater<V> {

        boolean update(V version, String expectedDigest);
    }

    @FunctionalInterface
    private interface VersionTransition<V> {

        boolean transition(V version, ExchangeVersionStatus expectedStatus, String expectedDigest);
    }

    @TestConfiguration
    @MapperScan(basePackages = {"io.saasforge.dataexchange.adapter.persistence.mybatis",
            "io.saasforge.app.auth.dingtalk.persistence"})
    static class DataExchangeMapperConfiguration {
    }
}
