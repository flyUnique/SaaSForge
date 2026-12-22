package io.saasforge.app.metadatarelease;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.ReportVersionMetadataContributor;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.EnvironmentBindingMapper;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisEnvironmentBindingRepository;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisReleaseInstallationRepository;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.ReleaseInstallationMapper;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.ReleaseAdmissionService;
import io.saasforge.metadatarelease.core.ReleaseInstallationService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers(disabledWithoutDocker = true)
class ReportReleaseInstallationPostgresTest {

    private static final Instant NOW = Instant.parse("2026-09-22T08:00:00Z");
    private static final Timestamp NOW_SQL = Timestamp.from(NOW);
    private static final Long APP_ID = 1L;
    private static final Long TENANT_ID = 1L;
    private static final Long INSTALLATION_ID = 8_820_001L;
    private static final Long BUNDLE_ID = 8_820_002L;
    private static final Long JOB_ID = 8_820_003L;
    private static final Long PUBLISHED_REPORT_VERSION_ID = 8_820_020L;
    private static final Long SEALED_REPORT_VERSION_ID = 8_820_021L;
    private static final Long REPORT_DEFINITION_ID = 8_820_022L;
    private static final Long QUERY_ID = 8_820_030L;
    private static final Long QUERY_VERSION_ID = 8_820_031L;

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    private DataSource dataSource;
    private SqlSessionFactory sessionFactory;

    private JdbcTemplate jdbc;
    private MybatisReleaseInstallationRepository repository;
    private ReleaseAdmissionService admissions;
    private ReleasePreflightService preflight;
    private ReleaseInstallationService installations;
    private QueryContributor queries;
    private FailingReportContributor reports;

    private void resetDatabase() {
        PGSimpleDataSource source = new PGSimpleDataSource();
        source.setURL(POSTGRES.getJdbcUrl());
        source.setUser(POSTGRES.getUsername());
        source.setPassword(POSTGRES.getPassword());
        dataSource = source;
        Flyway flyway = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .cleanDisabled(false)
                .load();
        flyway.clean();
        flyway.migrate();

        Configuration configuration = new Configuration(new Environment(
                "report-release-installation",
                new SpringManagedTransactionFactory(),
                dataSource));
        configuration.addMapper(ReleaseInstallationMapper.class);
        configuration.addMapper(EnvironmentBindingMapper.class);
        configuration.addMapper(io.saasforge.metadatarelease.adapter.persistence.mybatis.InstallationMaterialMapper.class);
        sessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void setUp() {
        resetDatabase();
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                create table if not exists metadata_release_test_resource (
                    id bigint primary key,
                    app_id bigint not null,
                    installation_id bigint not null,
                    resource_key varchar(1000) not null,
                    created_at timestamptz not null
                )
                """);
        jdbc.update("delete from metadata_release_test_resource");
        seedPublishedReport();

        SqlSessionTemplate session = new SqlSessionTemplate(sessionFactory);
        repository = new MybatisReleaseInstallationRepository(
                session.getMapper(ReleaseInstallationMapper.class),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new tools.jackson.databind.json.JsonMapper());
        var bindingRepository = new MybatisEnvironmentBindingRepository(
                session.getMapper(EnvironmentBindingMapper.class));
        TransactionTemplate transactions = new TransactionTemplate(
                new DataSourceTransactionManager(dataSource));
        PortableArtifactJson json = new PortableArtifactJson();
        queries = new QueryContributor(jdbc, json);
        admissions = new ReleaseAdmissionService(repository);
        reports = new FailingReportContributor(jdbc, json, admissions);
        ReleaseBundle bundle = bundle(json);
        seedBundle(bundle, json);
        List<MetadataContributor> contributors = List.of(queries, reports);
        preflight = new ReleasePreflightService(
                contributors, repository, bindingRepository, json, transactions,new io.saasforge.metadatarelease.core.ReleaseBundleService(contributors), org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS));
        var materials = new io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisInstallationMaterialRepository(
                session.getMapper(io.saasforge.metadatarelease.adapter.persistence.mybatis.InstallationMaterialMapper.class));
        var owners = mock(io.saasforge.metadatarelease.core.InstallationOwnerResolver.class);
        org.mockito.Mockito.when(owners.resolve(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyMap()))
                .thenReturn(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,APP_ID,null));
        var registry = mock(io.saasforge.metadatarelease.core.EnvironmentBindingRegistry.class);
        var attachments = mock(io.saasforge.metadatarelease.core.ReleaseAttachmentService.class);
        var executionPort = mock(io.saasforge.metadatarelease.port.PreparationExecutionPort.class);
        var bundles = new io.saasforge.metadatarelease.core.ReleaseBundleService(contributors);
        var coordinator = new io.saasforge.metadatarelease.core.InstallationPreparationCoordinator(contributors,repository,bindingRepository,
                materials,owners,registry,attachments,bundles,executionPort,Clock.fixed(NOW,ZoneOffset.UTC),
                io.saasforge.common.id.MybatisPlusIdGenerator::nextId,transactions);
        installations = new ReleaseInstallationService(contributors,repository,bindingRepository,json,transactions,
                mock(io.saasforge.event.publisher.EventPublisher.class),bundles,coordinator,materials,executionPort,Clock.fixed(NOW,ZoneOffset.UTC), org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS));
    }

    @Test
    void batchedExecutionPreservesCommittedDependenciesAndRetriesOnlyUnfinishedResources() {
        var checked = preflight.preflight(access(), INSTALLATION_ID);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var job = AsyncJob.create(new SubmitAsyncJobCommand(TENANT_ID, APP_ID,
                MetadataReleaseInstallJobHandler.JOB_TYPE, MetadataReleaseInstallJobHandler.BIZ_TYPE,
                INSTALLATION_ID.toString(), Map.of("planRevision", Long.toString(checked.planRevision())), 3),
                JOB_ID, new AsyncJobRequester(PrincipalType.SYS_USER, 31L), "install-test", NOW);
        var jobs = mock(AsyncJobRepository.class);
        when(jobs.claimRunnable(NOW, 1)).thenReturn(List.of(job));
        when(jobs.findById(TENANT_ID, JOB_ID)).thenReturn(Optional.of(job));
        when(jobs.findById(TENANT_ID, APP_ID, JOB_ID)).thenReturn(Optional.of(job));
        when(jobs.updateIfVersionMatches(any(), anyLong())).thenReturn(true);
        var handler = new MetadataReleaseInstallJobHandler(installations, (task, id) -> access(), clock,
                new AsyncJobProgressService(jobs, clock));
        var worker = new AsyncJobWorker(jobs, List.of(handler), clock, Duration.ZERO);
        queries.failAfterCommittedWrite.set(true);

        assertThat(worker.runNext()).isTrue();
        assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
        assertThat(job.progressDescription()).isEqualTo("已安装 0/2 项");
        assertThat(count("metadata_release_resource_mapping")).isZero();

        queries.failAfterCommittedWrite.set(false);
        reports.failAfterResourceWrite.set(true);

        assertThat(worker.runNext()).isTrue();

        assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
        assertThat(job.progressDescription()).isEqualTo("已安装 1/2 项");
        assertThat(count("metadata_release_test_resource")).isOne();
        assertThat(count("metadata_release_resource_mapping")).isOne();
        assertThat(count("report_version", "id = " + SEALED_REPORT_VERSION_ID)).isZero();
        assertThat(stepState(ReportVersionMetadataContributor.RESOURCE_TYPE)).isEqualTo("FAILED");

        reports.failAfterResourceWrite.set(false);
        assertThat(worker.runNext()).isTrue();

        assertThat(job.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(job.attempts()).isEqualTo(3);
        assertThat(job.retryAttempts()).isEqualTo(2);
        assertThat(job.progressDescription()).isEqualTo("已安装 2/2 项");
        assertThat(count("metadata_release_test_resource")).isOne();
        assertThat(count("metadata_release_resource_mapping")).isEqualTo(2);
        assertThat(installationState()).isEqualTo("READY");
        assertThat(currentPublishedReportVersion()).isEqualTo(PUBLISHED_REPORT_VERSION_ID);
    }

    @Test
    void resumesAfterCommittedStepAndRollsBackAResourceWrittenBeforeFailure() {
        ReleasePreflightService.PreflightResult checked = preflight.preflight(
                access(), INSTALLATION_ID);
        assertThat(checked.state()).isEqualTo(InstallationState.READY_TO_INSTALL);

        queries.failAfterCommittedWrite.set(true);
        assertThatThrownBy(() -> installations.installNext(
                access(), INSTALLATION_ID, checked.planRevision(), JOB_ID,1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("TEST_CONNECTION_LOST_AFTER_COMMIT");
        assertThat(count("metadata_release_test_resource")).isOne();
        assertThat(count("metadata_release_resource_mapping")).isZero();
        assertThat(stepState("EXCHANGE_QUERY_VERSION")).isEqualTo("FAILED");

        queries.failAfterCommittedWrite.set(false);
        installations.installNext(access(), INSTALLATION_ID, checked.planRevision(), JOB_ID, 1);
        reports.failAfterResourceWrite.set(true);
        assertThatThrownBy(() -> installations.installNext(
                access(), INSTALLATION_ID, checked.planRevision(), JOB_ID,1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("TEST_CONNECTION_LOST_BEFORE_COMMIT");

        assertThat(count("metadata_release_test_resource")).isOne();
        assertThat(count("report_version", "id = " + SEALED_REPORT_VERSION_ID)).isZero();
        assertThat(count("metadata_release_resource_mapping")).isOne();
        assertThat(stepState(ReportVersionMetadataContributor.RESOURCE_TYPE))
                .isEqualTo("FAILED");
        assertThat(currentPublishedReportVersion()).isEqualTo(PUBLISHED_REPORT_VERSION_ID);

        reports.failAfterResourceWrite.set(false);
        reports.failVerification.set(true);
        assertThatThrownBy(() -> installations.installNext(
                access(), INSTALLATION_ID, checked.planRevision(), JOB_ID,1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("TEST_REPORT_VERIFICATION_FAILED");
        assertThat(count("report_version", "id = " + SEALED_REPORT_VERSION_ID)).isOne();
        assertThat(count("report_version_seal", "report_version_id = " + SEALED_REPORT_VERSION_ID)).isOne();
        assertThat(count("metadata_release_resource_mapping")).isOne();
        assertThat(count("audit_log", "action = 'INSTALLED'")).isZero();
        assertThat(count("metadata_release_set")).isZero();
        assertThat(stepState(ReportVersionMetadataContributor.RESOURCE_TYPE)).isEqualTo("FAILED");
        assertThat(installationState()).isEqualTo("INSTALLING");
        assertThat(repository.findAdmission(APP_ID, INSTALLATION_ID,
                ReportVersionMetadataContributor.RESOURCE_TYPE, SEALED_REPORT_VERSION_ID)).isEmpty();

        reports.failVerification.set(false);
        assertThat(installations.installNext(
                access(), INSTALLATION_ID, checked.planRevision(), JOB_ID,1))
                .isEqualTo(InstallationState.READY);

        assertThat(count("metadata_release_test_resource")).isOne();
        assertThat(count("report_version", "id = " + SEALED_REPORT_VERSION_ID
                + " and status = 'SEALED'")).isOne();
        assertThat(count("metadata_release_resource_mapping")).isEqualTo(2);
        assertThat(count("metadata_release_set_member")).isEqualTo(2);
        assertThat(installationState()).isEqualTo("READY");
        assertThat(installationValue("requested_by_type")).isEqualTo("SYS_USER");
        assertThat(installationLong("requested_by_id")).isEqualTo(1L);
        assertThat(installationValue("executor_type")).isEqualTo("SYSTEM");
        assertThat(installationLong("executor_id")).isNull();
        assertThat(installationValue("executor_execution_reference"))
                .isEqualTo("async-job:" + JOB_ID + ":attempt:1");
        assertThat(count("audit_log",
                "(payload->>'installationId')::bigint = " + INSTALLATION_ID + " and actor_type = 'SYSTEM'"))
                .isZero();
        assertThat(currentPublishedReportVersion()).isEqualTo(PUBLISHED_REPORT_VERSION_ID);
        admissions.require(access(), INSTALLATION_ID,
                ReportVersionMetadataContributor.RESOURCE_TYPE, SEALED_REPORT_VERSION_ID, false);
        assertThatThrownBy(() -> admissions.require(access(2L, "another-app"), INSTALLATION_ID,
                ReportVersionMetadataContributor.RESOURCE_TYPE, SEALED_REPORT_VERSION_ID, true))
                .hasMessage("METADATA_RELEASE_RESOURCE_NOT_INSTALLED");
    }

    private ReleaseBundle bundle(PortableArtifactJson json) {
        PortableArtifact query = artifact(
                json, "EXCHANGE_QUERY_VERSION", "report-query", List.of());
        PortableArtifact report = artifact(
                json, ReportVersionMetadataContributor.RESOURCE_TYPE,
                "release-report", List.of(query.ref()));
        List<ArtifactRef> roots = List.of(report.ref());
        List<PortableArtifact> artifacts = List.of(query, report).stream()
                .sorted(java.util.Comparator.comparing(
                        PortableArtifact::ref, ArtifactRef.IDENTITY_COMPARATOR))
                .toList();
        String originBundleKey = json.digestValue(roots);
        String bundleDigest = json.digestValue(Map.of(
                "schemaVersion", 2,
                "originBundleKey", originBundleKey,
                "roots", roots,
                "artifacts", artifacts));
        return new ReleaseBundle(2, originBundleKey, roots, artifacts, bundleDigest);
    }

    private PortableArtifact artifact(
            PortableArtifactJson json,
            String resourceType,
            String code,
            List<ArtifactRef> dependencies
    ) {
        ArtifactKey key = new ArtifactKey(resourceType, "APP", "platform", null, code);
        String payload = json.canonicalJson(Map.of("code", code));
        String digest = json.artifactDigest(
                key, "source.test", "1", 1, payload, dependencies,
                List.of(), List.of(), java.util.List.of());
        return new PortableArtifact(
                new ArtifactRef(key, "source.test", "1", digest),
                1, payload, dependencies, List.of(), List.of(), java.util.List.of());
    }

    private void seedBundle(ReleaseBundle bundle, PortableArtifactJson json) {
        jdbc.update("""
                insert into metadata_release_bundle (
                    id, app_id, schema_version, origin_bundle_key, bundle_digest,
                    root_count, artifact_count, payload_json, source_actor_type,
                    source_actor_id, created_at
                ) values (?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), 'SYS_USER', 1, ?)
                """, BUNDLE_ID, APP_ID, bundle.schemaVersion(), bundle.originBundleKey(),
                bundle.bundleDigest(), bundle.roots().size(), bundle.artifacts().size(),
                json.canonicalJson(Map.of(
                        "schemaVersion", bundle.schemaVersion(),
                        "originBundleKey", bundle.originBundleKey(),
                        "roots", bundle.roots(),
                        "artifacts", bundle.artifacts())), NOW_SQL);
        Map<ArtifactRef, Long> ids = new LinkedHashMap<>();
        long nextId = 8_820_100L;
        for (PortableArtifact artifact : bundle.artifacts()) {
            long id = nextId++;
            ids.put(artifact.ref(), id);
            ArtifactRef ref = artifact.ref();
            jdbc.update("""
                    insert into metadata_release_artifact (
                        id, app_id, bundle_id, resource_type, metadata_scope,
                        source_app_code, resource_code, origin_domain, source_version,
                        portable_digest, schema_version, payload_json,
                        environment_requirements_json, capabilities_json, created_at
                    ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb),
                              cast(? as jsonb), cast(? as jsonb), ?)
                    """, id, APP_ID, BUNDLE_ID, ref.key().resourceType(),
                    ref.key().metadataScope(), ref.key().appCode(), ref.key().resourceCode(),
                    ref.originDomain(), ref.version(), ref.portableDigest(),
                    artifact.schemaVersion(), artifact.payloadJson(),
                    json.canonicalJson(artifact.environmentRequirements()),
                    json.canonicalJson(artifact.capabilities()), NOW_SQL);
        }
        long dependencyId = 8_820_200L;
        for (PortableArtifact artifact : bundle.artifacts()) {
            for (ArtifactRef dependency : artifact.dependencies()) {
                jdbc.update("""
                        insert into metadata_release_dependency (
                            id, app_id, bundle_id, consumer_artifact_id,
                            dependency_artifact_id, dependency_resource_type,
                            dependency_scope, dependency_app_code,
                            dependency_resource_code, dependency_origin_domain,
                            dependency_source_version, dependency_portable_digest, created_at
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, dependencyId++, APP_ID, BUNDLE_ID, ids.get(artifact.ref()),
                        ids.get(dependency), dependency.key().resourceType(),
                        dependency.key().metadataScope(), dependency.key().appCode(),
                        dependency.key().resourceCode(), dependency.originDomain(),
                        dependency.version(), dependency.portableDigest(), NOW_SQL);
            }
        }
        String bindingsDigest = EnvironmentBindingService.bindingSetDigest(List.of());
        jdbc.update("""
                insert into metadata_release_installation (
                    id, app_id, bundle_id, binding_set_digest, request_key,
                    content_digest, operation_tenant_id, state, plan_revision, plan_digest,
                    requested_by_type, requested_by_id, created_at, updated_at, version_no
                ) values (?, ?, ?, ?, 'report-install-test', ?, 1, 'RECEIVED', 0, null,
                          'SYS_USER', 1, ?, ?, 0)
                """, INSTALLATION_ID, APP_ID, BUNDLE_ID, bindingsDigest,
                json.digestValue(Map.of("bundle", bundle.bundleDigest(),
                        "bindings", bindingsDigest)), NOW_SQL, NOW_SQL);
    }

    private void seedPublishedReport() {
        jdbc.update("delete from report_version_seal where app_id = ? and report_version_id in (?, ?)",
                APP_ID, PUBLISHED_REPORT_VERSION_ID, SEALED_REPORT_VERSION_ID);
        jdbc.update("delete from report_version where app_id = ? and id in (?, ?)",
                APP_ID, PUBLISHED_REPORT_VERSION_ID, SEALED_REPORT_VERSION_ID);
        jdbc.update("delete from report_definition where app_id = ? and id = ?",
                APP_ID, REPORT_DEFINITION_ID);
        jdbc.update("""
                insert into report_definition (
                    id, app_id, code, name, enabled, current_draft_version_id,
                    current_published_version_id, created_by, updated_by,
                    created_at, updated_at, version_no
                ) values (?, ?, 'RELEASE_REPORT', 'Stable report', true, null, null,
                          1, 1, ?, ?, 0)
                """, REPORT_DEFINITION_ID, APP_ID, NOW_SQL, NOW_SQL);
        jdbc.update("""
                insert into report_version (
                    id, app_id, report_definition_id, revision_no, status, schema_version,
                    definition_json, compiled_plan_json, definition_content_digest,
                    compiled_plan_digest, validation_json, created_by, updated_by,
                    published_by, created_at, updated_at, published_at, version_no
                ) values (?, ?, ?, 1, 'PUBLISHED', 1, '{}'::jsonb, '{}'::jsonb, ?, ?,
                          '{"issues":[]}'::jsonb, 1, 1, 1, ?, ?, ?, 0)
                """, PUBLISHED_REPORT_VERSION_ID, APP_ID, REPORT_DEFINITION_ID,
                digest("stable-definition"), digest("stable-plan"), NOW_SQL, NOW_SQL, NOW_SQL);
        jdbc.update("update report_definition set current_published_version_id = ? where id = ?",
                PUBLISHED_REPORT_VERSION_ID, REPORT_DEFINITION_ID);
    }

    private ReleaseAccess access() {
        return access(APP_ID, "platform");
    }

    private ReleaseAccess access(Long appId, String appCode) {
        SecurityContext context = new SecurityContext(
                new TenantContext(TENANT_ID, "platform", "INTERNAL", "Platform", 1L),
                new AppContext(appId, appCode, "App", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1L, "Admin", "INTERNAL"),
                Set.of("platform-admin"),
                Set.of(ReleasePreflightService.INSTALL_PERMISSION),
                List.of(), "trace-report-install");
        return new ReleaseAccess(
                appId, appCode, TENANT_ID,
                new ReleaseActor(PrincipalType.SYS_USER, 1L, null), context);
    }

    private long count(String table) {
        return count(table, "true");
    }

    private long count(String table, String predicate) {
        Long value = jdbc.queryForObject(
                "select count(*) from " + table + " where " + predicate, Long.class);
        return value == null ? 0 : value;
    }

    private String stepState(String resourceType) {
        return jdbc.queryForObject("""
                select state from metadata_release_step
                where app_id = ? and installation_id = ? and resource_type = ?
                """, String.class, APP_ID, INSTALLATION_ID, resourceType);
    }

    private String installationState() {
        return jdbc.queryForObject(
                "select state from metadata_release_installation where id = ?",
                String.class, INSTALLATION_ID);
    }

    private String installationValue(String column) {
        return jdbc.queryForObject(
                "select " + column + " from metadata_release_installation where id = ?",
                String.class, INSTALLATION_ID);
    }

    private Long installationLong(String column) {
        return jdbc.queryForObject(
                "select " + column + " from metadata_release_installation where id = ?",
                Long.class, INSTALLATION_ID);
    }

    private Long currentPublishedReportVersion() {
        return jdbc.queryForObject(
                "select current_published_version_id from report_definition where id = ?",
                Long.class, REPORT_DEFINITION_ID);
    }

    private static String digest(String value) {
        return new PortableArtifactJson().digestValue(value);
    }

    private abstract static class JdbcContributor implements MetadataContributor {
        @Override
        public io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor descriptor() {
            return new io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor(
                    resourceType(), resourceType(), java.util.Set.of("APP"), 1, "2",
                    io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,
                    io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
        }

        final JdbcTemplate jdbc;
        final PortableArtifactJson json;
        private final String resourceType;

        JdbcContributor(JdbcTemplate jdbc, PortableArtifactJson json, String resourceType) {
            this.jdbc = jdbc;
            this.json = json;
            this.resourceType = resourceType;
        }

        @Override
        public String resourceType() {
            return resourceType;
        }

        @Override
        public PortableArtifact export(
                ReleaseAccess access,
                io.saasforge.metadatarelease.core.model.ExportRequest request
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
            return new ValidationReport(List.of(), json.digestValue(Map.of(
                    "artifact", input.artifact().ref(),
                    "dependencies", input.dependencies(),
                    "bindings", input.bindings())));
        }
    }

    private static final class QueryContributor extends JdbcContributor {
        private final AtomicBoolean failAfterCommittedWrite = new AtomicBoolean();

        QueryContributor(JdbcTemplate jdbc, PortableArtifactJson json) {
            super(jdbc, json, "EXCHANGE_QUERY_VERSION");
        }

        @Override
        public io.saasforge.metadatarelease.core.model.PreparedArtifact prepare(InstallScope scope,
                io.saasforge.metadatarelease.core.model.InstallInput materialInput) {
            var previous = materialInput.previous();
            var prepared = previous.orElseGet(() -> new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()))
                    .execute(ignored -> createNativeCandidate(scope,materialInput)));
            verify(scope,prepared);
            return prepared;
        }

        private io.saasforge.metadatarelease.core.model.PreparedArtifact createNativeCandidate(InstallScope scope,
                io.saasforge.metadatarelease.core.model.InstallInput materialInput) {
            var input = materialInput.nativeValidationInput();
            jdbc.update("""
                    insert into metadata_release_test_resource (
                        id, app_id, installation_id, resource_key, created_at
                    ) values (?, ?, ?, ?, ?)
                    on conflict (id) do nothing
                    """, QUERY_VERSION_ID, scope.access().appId(), scope.installationId(),
                    input.artifact().ref().versionIdentity(), NOW_SQL);
            return PreparationTestData.prepared(scope,materialInput,QUERY_ID,QUERY_VERSION_ID,
                    new io.saasforge.metadata.installation.NativeMetadataRevision.StateDigest(json.digestValue(Map.of("query",input.artifact().ref()))),
                    json.digestValue(Map.of("query",input.artifact().ref())),validate(scope,input),Clock.fixed(NOW,ZoneOffset.UTC));
        }

        @Override
        public ValidationReport verify(InstallScope scope, io.saasforge.metadatarelease.core.model.PreparedArtifact prepared) {
            var artifact = new InstalledArtifact(prepared.reference());
            Long count = jdbc.queryForObject(
                    "select count(*) from metadata_release_test_resource where id = ?",
                    Long.class, artifact.localVersionId());
            if (count == null || count != 1L) {
                throw new IllegalStateException("TEST_QUERY_NOT_INSTALLED");
            }
            if (failAfterCommittedWrite.get()) {
                throw new IllegalStateException("TEST_CONNECTION_LOST_AFTER_COMMIT");
            }
            return new ValidationReport(List.of(),json.digestValue(prepared.reference()));
        }
    }

    private static final class FailingReportContributor extends JdbcContributor {
        private final AtomicBoolean failAfterResourceWrite = new AtomicBoolean();
        private final AtomicBoolean failVerification = new AtomicBoolean();
        private final ReleaseAdmissionService admissions;

        FailingReportContributor(JdbcTemplate jdbc, PortableArtifactJson json,
                                 ReleaseAdmissionService admissions) {
            super(jdbc, json, ReportVersionMetadataContributor.RESOURCE_TYPE);
            this.admissions = admissions;
        }

        @Override
        public io.saasforge.metadatarelease.core.model.PreparedArtifact prepare(InstallScope scope,
                io.saasforge.metadatarelease.core.model.InstallInput materialInput) {
            var previous = materialInput.previous();
            var prepared = previous.orElseGet(() -> new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()))
                    .execute(ignored -> createNativeCandidate(scope,materialInput)));
            verify(scope,prepared);
            return prepared;
        }

        private io.saasforge.metadatarelease.core.model.PreparedArtifact createNativeCandidate(InstallScope scope,
                io.saasforge.metadatarelease.core.model.InstallInput materialInput) {
            var input = materialInput.nativeValidationInput();
            String installedDigest = json.digestValue(Map.of(
                    "report", input.artifact().ref(),
                    "dependencies", input.dependencies()));
            Integer existing = jdbc.queryForObject("select count(*) from report_version where app_id = ? and id = ? and installed_digest = ?",
                    Integer.class, APP_ID, SEALED_REPORT_VERSION_ID, installedDigest);
            if (Integer.valueOf(1).equals(existing)) {
                return PreparationTestData.prepared(scope, materialInput, REPORT_DEFINITION_ID, SEALED_REPORT_VERSION_ID,
                        new io.saasforge.metadata.installation.NativeMetadataRevision.StateDigest(installedDigest),
                        installedDigest, validate(scope, input), Clock.fixed(NOW, ZoneOffset.UTC));
            }
            jdbc.update("""
                    insert into report_version (
                        id, app_id, report_definition_id, revision_no, status, schema_version,
                        definition_json, compiled_plan_json, definition_content_digest,
                        compiled_plan_digest, validation_json, installed_digest,
                        created_by, updated_by, sealed_by, created_at, updated_at,
                        sealed_at, version_no
                    ) values (?, ?, ?, 2, 'SEALED', 1, '{}'::jsonb, '{}'::jsonb, ?, ?,
                              '{"issues":[]}'::jsonb, ?, 1, 1, 1, ?, ?, ?, 0)
                    """, SEALED_REPORT_VERSION_ID, APP_ID, REPORT_DEFINITION_ID,
                    digest("sealed-definition"), digest("sealed-plan"), installedDigest,
                    NOW_SQL, NOW_SQL, NOW_SQL);
            jdbc.update("""
                    insert into report_version_seal (
                        app_id, installation_id, report_definition_id, report_version_id,
                        step_key, installed_digest, parent_content, sealed_by, sealed_at, plan_revision, material_digest
                    ) values (?, ?, ?, ?, ?, ?,
                        (select jsonb_build_object('code', code, 'name', name,
                            'description', description, 'enabled', enabled)
                         from report_definition where app_id = ? and id = ?), 1, ?, ?, ?)
                    """, APP_ID, scope.installationId(), REPORT_DEFINITION_ID,
                    SEALED_REPORT_VERSION_ID, input.artifact().ref().versionIdentity(),
                    installedDigest, APP_ID, REPORT_DEFINITION_ID, NOW_SQL, scope.planRevision(), materialInput.material().materialDigest());
            if (failAfterResourceWrite.get()) {
                throw new IllegalStateException("TEST_CONNECTION_LOST_BEFORE_COMMIT");
            }
            return PreparationTestData.prepared(scope,materialInput,REPORT_DEFINITION_ID,SEALED_REPORT_VERSION_ID,
                    new io.saasforge.metadata.installation.NativeMetadataRevision.StateDigest(installedDigest),
                    installedDigest,validate(scope,input),Clock.fixed(NOW,ZoneOffset.UTC));
        }

        @Override
        public ValidationReport verify(InstallScope scope, io.saasforge.metadatarelease.core.model.PreparedArtifact prepared) {
            var artifact = new InstalledArtifact(prepared.reference());
            Integer rows = jdbc.queryForObject("select count(*) from report_version_seal where app_id = ? and installation_id = ? and report_version_id = ?",
                    Integer.class,scope.access().appId(),scope.installationId(),artifact.localVersionId());
            if (!Integer.valueOf(1).equals(rows)) throw new IllegalStateException("TEST_NATIVE_REPORT_CANDIDATE_MISSING");
            if (failVerification.get()) {
                throw new IllegalStateException("TEST_REPORT_VERIFICATION_FAILED");
            }
            Long count = jdbc.queryForObject("""
                    select count(*) from report_version v
                    join report_version_seal s
                      on s.app_id = v.app_id and s.report_version_id = v.id
                    where v.app_id = ? and v.id = ? and v.status = 'SEALED'
                      and v.installed_digest = ?
                    """, Long.class, APP_ID, artifact.localVersionId(),
                    prepared.candidate().contentDigest());
            if (count == null || count != 1L) {
                throw new IllegalStateException("TEST_REPORT_NOT_INSTALLED");
            }
            return new ValidationReport(List.of(),json.digestValue(prepared.reference()));
        }
    }
}
