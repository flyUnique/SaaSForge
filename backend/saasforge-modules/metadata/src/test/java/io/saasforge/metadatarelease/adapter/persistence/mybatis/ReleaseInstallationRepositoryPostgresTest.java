package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class ReleaseInstallationRepositoryPostgresTest {

    private static final Instant NOW = Instant.parse("2026-09-22T04:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static PooledDataSource dataSource;
    private static SqlSessionFactory sessionFactory;

    private ReleaseInstallationRepository repository;
    private TransactionTemplate transactions;

    @BeforeAll
    static void createSchema() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            String schema = io.saasforge.testsupport.PlatformSchemaFixture.schemaSql();
            int auditStart = schema.indexOf("CREATE TABLE public.audit_log (");
            statement.execute(schema.substring(auditStart, schema.indexOf("\n);", auditStart) + 3));
            statement.execute("alter table audit_log add primary key(id)");
            statement.execute("""
                    create table metadata_release_installation (
                        operation_tenant_id bigint not null,
                        id bigint primary key, app_id bigint not null, bundle_id bigint not null,
                        binding_set_digest varchar(64) not null, request_key varchar(128) not null,
                        content_digest varchar(64) not null, state varchar(32) not null,
                        plan_revision bigint not null, plan_digest varchar(64),
                        requested_by_type varchar(32) not null, requested_by_id bigint,
                        request_execution_reference varchar(200), executor_type varchar(32), executor_id bigint,
                        executor_execution_reference varchar(200), created_at timestamptz not null,
                        updated_at timestamptz not null, version_no bigint not null,
                        unique (app_id, request_key), unique (app_id, id))
                    """);
            statement.execute("""
                    create table metadata_release_resource_mapping (
                        id bigint primary key, app_id bigint not null, portable_identity varchar(1000) not null,
                        resource_type varchar(64) not null, metadata_scope varchar(16) not null,
                        source_app_code varchar(128), source_tenant_code varchar(256), resource_code varchar(200) not null,
                        origin_domain varchar(128) not null, source_version varchar(128) not null,
                        portable_digest varchar(64) not null, materialization_digest varchar(64) not null,
                        local_resource_id bigint not null, local_version_id bigint not null,
                        installed_digest varchar(64) not null, installed_at timestamptz not null,
                        execution_reference varchar(200) not null,
                        material_id bigint, prepared_reference_json jsonb, reference_schema_version integer,
                        unique (app_id, portable_identity, materialization_digest), unique (app_id, id))
                    """);
            statement.execute("""
                    create table metadata_release_step (
                        id bigint primary key, app_id bigint not null, installation_id bigint not null,
                        resource_type varchar(64) not null, resource_key varchar(1000) not null,
                        state varchar(32) not null, job_id bigint, native_job_attempt integer, attempt_count integer not null,
                        mapping_id bigint, started_at timestamptz, finished_at timestamptz,
                        error_code varchar(64), error_message varchar(1000), version_no bigint not null,
                        unique (app_id, installation_id, resource_type, resource_key))
                    """);

        }
        dataSource = new PooledDataSource(
                "org.postgresql.Driver",
                POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(),
                POSTGRES.getPassword()
        );
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment(
                "test",
                new SpringManagedTransactionFactory(),
                dataSource
        ));
        configuration.addMapper(ReleaseInstallationMapper.class);
        sessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void reset() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("truncate table audit_log, metadata_release_step, "
                    + "metadata_release_resource_mapping, metadata_release_installation");
        }
        SqlSessionTemplate session = new SqlSessionTemplate(sessionFactory);
        repository = new MybatisReleaseInstallationRepository(
                session.getMapper(ReleaseInstallationMapper.class),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @Test
    void requestKeysAreUniqueInsideOneAppAndReusableByAnotherApp() throws Exception {
        insertInstallation(101L, 11L, "push-1");

        try (Connection second = connection(); Statement statement = second.createStatement()) {
            assertThatThrownBy(() -> statement.executeUpdate(installationSql(102L, 11L, "push-1")))
                    .isInstanceOf(SQLException.class);
            assertThat(statement.executeUpdate(installationSql(103L, 12L, "push-1"))).isEqualTo(1);
        }
    }

    @Test
    void installationPagesAreBoundedOrderedAndAppScoped() throws Exception {
        insertInstallation(101L, 11L, "push-1");
        insertInstallation(102L, 11L, "push-2");
        insertInstallation(103L, 11L, "push-3");
        insertInstallation(104L, 12L, "push-1");
        insertInstallation(105L, 11L, "push-other-tenant");
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("update metadata_release_installation set operation_tenant_id=8 where id=105");
        }

        assertThat(repository.countInstallations(11L, 7L)).isEqualTo(3L);
        assertThat(repository.countInstallations(11L, 8L)).isEqualTo(1L);
        assertThat(repository.findInstallations(11L, 7L)).extracting(ReleaseInstallationRepository.InstallationRecord::id).containsExactly(103L, 102L, 101L);
        assertThat(repository.findInstallationPage(11L, 8L, 0, 2)).extracting(ReleaseInstallationRepository.InstallationRecord::id).containsExactly(105L);
        assertThat(repository.findInstallationPage(11L, 7L, 0, 2))
                .extracting(ReleaseInstallationRepository.InstallationRecord::id)
                .containsExactly(103L, 102L);
        assertThat(repository.findInstallationPage(11L, 7L, 2, 2))
                .extracting(ReleaseInstallationRepository.InstallationRecord::id)
                .containsExactly(101L);
        assertThat(repository.findInstallationPage(12L, 7L, 0, 2))
                .extracting(ReleaseInstallationRepository.InstallationRecord::id)
                .containsExactly(104L);
    }

    @Test
    void stepClaimUsesAppInstallationAndRevisionCas() throws Exception {
        insertInstallation(101L, 11L, "push-1");
        insertStep(201L, 11L, 101L, source().versionIdentity());

        assertThat(claim(scope(),source(),201L,0L)).isTrue();
        assertThat(claim(scope(),source(),201L,0L)).isFalse();
        assertThatThrownBy(() -> claim(scope(12L),source(),201L,0L)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void installedMappingAndStepCommitOrRollbackWithoutCentralAudit() throws Exception {
        insertInstallation(101L, 11L, "push-1");
        insertStep(201L, 11L, 101L, source().versionIdentity());
        assertThat(claim(scope(),source(),201L,0L)).isTrue();
        InstalledArtifact installed = io.saasforge.metadatarelease.core.PreparationTestData.installed(11L,101L,1,source(), 301L, 401L, "b".repeat(64));

        transactions.executeWithoutResult(ignored -> repository.recordInstalled(scope(),installed,new ReleaseInstallationRepository.StepClaim(201L,source(),1,801L,1)));

        assertThat(repository.findInstalled(11L, 101L, source())).contains(installed);
        assertThat(count("audit_log")).isZero();
        assertThat(stepState(201L)).isEqualTo("SUCCEEDED");

        ArtifactRef second = reference("second", "c");
        insertStep(202L, 11L, 101L, second.versionIdentity());
        assertThat(claim(scope(),second,202L,0L)).isTrue();
        assertThatThrownBy(() -> transactions.executeWithoutResult(ignored -> {
            repository.recordInstalled(scope(),io.saasforge.metadatarelease.core.PreparationTestData.installed(11L,101L,1,second,302L,402L,"d".repeat(64)),new ReleaseInstallationRepository.StepClaim(202L,second,1,801L,1));
            throw new IllegalStateException("fail after persistence");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(repository.findInstalled(11L, 101L, second)).isEmpty();
        assertThat(count("audit_log")).isZero();
        assertThat(stepState(202L)).isEqualTo("RUNNING");
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(dataSource);
        jdbc.execute("alter table audit_log add constraint test_install_audit_failure check(false) not valid");
        try {
            transactions.executeWithoutResult(ignored -> repository.recordInstalled(scope(),
                    io.saasforge.metadatarelease.core.PreparationTestData.installed(11L,101L,1,second,302L,402L,"d".repeat(64)),
                    new ReleaseInstallationRepository.StepClaim(202L,second,1,801L,1)));
            assertThat(repository.findInstalled(11L, 101L, second)).isPresent();
            assertThat(stepState(202L)).isEqualTo("SUCCEEDED");
            assertThat(count("audit_log")).isZero();
        } finally { jdbc.execute("alter table audit_log drop constraint test_install_audit_failure"); }
    }

    private static ReleaseAccess access() { return access(11L); }

    private static ReleaseAccess access(Long appId) {
        SecurityContext context = new SecurityContext(
                new TenantContext(7L, "tenant-7", "INTERNAL", "Tenant 7", 1L),
                new AppContext(appId, "app-a", "App A", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of("platform-admin"),
                Set.of("metadata-release:install"),
                List.of(),
                "trace-release"
        );
        return new ReleaseAccess(appId, "app-a", 7L,
                new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context.withSessionId(99L));
    }

    private boolean claim(InstallScope scope,ArtifactRef source,Long stepId,long version) {
        return Boolean.TRUE.equals(transactions.execute(ignored -> repository.claimStep(scope,
                new ReleaseInstallationRepository.InstallationStep(stepId,source,version),801L,1)));
    }

    private static InstallScope scope() { return scope(11L); }

    private static InstallScope scope(Long appId) {
        return new InstallScope(access(appId),101L,1L,new ReleaseActor(PrincipalType.SYSTEM,null,"async-job:801:attempt:1"));
    }

    private static ArtifactRef source() {
        return reference("report", "a");
    }

    private static ArtifactRef reference(String code, String digestCharacter) {
        return new ArtifactRef(
                new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, code),
                "dev",
                "1",
                digestCharacter.repeat(64)
        );
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void insertInstallation(long id, long appId, String requestKey) throws SQLException {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate(installationSql(id, appId, requestKey));
        }
    }

    private static String installationSql(long id, long appId, String requestKey) {
        return "insert into metadata_release_installation "
                + "(operation_tenant_id, id, app_id, bundle_id, binding_set_digest, request_key, content_digest, state, "
                + "plan_revision, requested_by_type, requested_by_id, created_at, updated_at, version_no) values ("
                + "7, " + id + ", " + appId + ", 21, repeat('a',64), '" + requestKey
                + "', repeat('b',64), 'RECEIVED', 1, 'SYS_USER', 31, "
                + "'2026-09-22T04:00:00Z', '2026-09-22T04:00:00Z', 0)";
    }

    private static void insertStep(long id, long appId, long installationId, String resourceKey) throws SQLException {
        try (Connection connection = connection(); var statement = connection.prepareStatement("""
                insert into metadata_release_step (
                    id, app_id, installation_id, resource_type, resource_key,
                    state, attempt_count, version_no
                ) values (?, ?, ?, 'REPORT_VERSION', ?, 'PENDING', 0, 0)
                """)) {
            statement.setLong(1, id);
            statement.setLong(2, appId);
            statement.setLong(3, installationId);
            statement.setString(4, resourceKey);
            statement.executeUpdate();
        }
    }

    private static long count(String table) throws SQLException {
        try (Connection connection = connection(); Statement statement = connection.createStatement();
             var result = statement.executeQuery("select count(*) from " + table)) {
            result.next();
            return result.getLong(1);
        }
    }

    private static String stepState(long id) throws SQLException {
        try (Connection connection = connection(); Statement statement = connection.createStatement();
             var result = statement.executeQuery("select state from metadata_release_step where id = " + id)) {
            result.next();
            return result.getString(1);
        }
    }
}
