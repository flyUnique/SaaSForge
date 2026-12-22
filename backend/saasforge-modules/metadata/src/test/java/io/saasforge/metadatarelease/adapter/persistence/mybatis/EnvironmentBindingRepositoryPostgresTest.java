package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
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
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class EnvironmentBindingRepositoryPostgresTest {

    private static final Instant NOW = Instant.parse("2026-09-22T05:30:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static PooledDataSource dataSource;
    private static SqlSessionFactory sessionFactory;

    private EnvironmentBindingService service;
    private MybatisEnvironmentBindingRepository repository;
    private TransactionTemplate transactions;

    @BeforeAll
    static void createSchema() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    create table metadata_release_bundle (
                        id bigint primary key, app_id bigint not null, bundle_digest varchar(64) not null, schema_version integer not null,
                        unique (app_id, id))
                    """);
            statement.execute("""
                    create table metadata_release_installation (
                        id bigint primary key, app_id bigint not null, bundle_id bigint not null, operation_tenant_id bigint,
                        binding_set_digest varchar(64) not null, request_key varchar(128) not null,
                        content_digest varchar(64) not null, state varchar(32) not null,
                        plan_revision bigint not null, plan_digest varchar(64),
                        requested_by_type varchar(32) not null, requested_by_id bigint,
                        request_execution_reference varchar(200), executor_type varchar(32), executor_id bigint,
                        executor_execution_reference varchar(200), created_at timestamptz not null,
                        updated_at timestamptz not null, version_no bigint not null,
                        supersedes_installation_id bigint, unique (app_id, id), unique (app_id, request_key))
                    """);
            statement.execute("""
                    create table metadata_release_artifact (id bigint primary key, app_id bigint not null,
                        bundle_id bigint not null, environment_requirements_json jsonb not null,
                        resource_type text not null, metadata_scope text not null, source_app_code text,
                        source_tenant_code text, resource_code text not null)
                    """);
            statement.execute("""
                    create table metadata_release_step (
                        id bigint primary key, app_id bigint not null, installation_id bigint not null,
                        state varchar(32) not null)
                    """);
            statement.execute("""
                    create table metadata_environment_binding (
                        id bigint primary key, app_id bigint not null, installation_id bigint not null,
                        logical_key varchar(200) not null, current_revision_id bigint,
                        version_no bigint not null, created_at timestamptz not null,
                        updated_at timestamptz not null,
                        created_by_type varchar(32) not null, created_by_id bigint, created_execution_reference varchar(200),
                        updated_by_type varchar(32) not null, updated_by_id bigint, updated_execution_reference varchar(200),
                        unique (app_id, installation_id, logical_key), unique (app_id, id))
                    """);
            statement.execute("""
                    create table metadata_environment_binding_revision (
                        id bigint primary key, app_id bigint not null, binding_id bigint not null,
                        revision_no bigint not null, value_json jsonb not null,
                        target_config_revision varchar(256) not null, target_evidence_digest varchar(64) not null, binding_digest varchar(64) not null,
                        created_by_type varchar(32) not null, created_by_id bigint,
                        execution_reference varchar(200), created_at timestamptz not null,
                        unique (app_id, id), unique (app_id, binding_id, revision_no))
                    """);
        }
        dataSource = new PooledDataSource(
                "org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()
        );
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment(
                "test", new SpringManagedTransactionFactory(), dataSource
        ));
        configuration.addMapper(EnvironmentBindingMapper.class);
        sessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void setUp() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("truncate table metadata_environment_binding_revision, "
                    + "metadata_environment_binding, metadata_release_step, "
                    + "metadata_release_installation, metadata_release_bundle, metadata_release_artifact");
            statement.execute("insert into metadata_release_bundle values (21, 11, repeat('a',64), 2)");
            statement.execute("""
                    insert into metadata_release_installation (
                        id, app_id, bundle_id, operation_tenant_id, binding_set_digest, request_key, content_digest,
                        state, plan_revision, requested_by_type, requested_by_id,
                        created_at, updated_at, version_no
                    ) values (101, 11, 21, 7, repeat('b',64), 'push-1', repeat('c',64),
                              'BINDING_REQUIRED', 1, 'SYS_USER', 31, now(), now(), 0)
                    """);
        }
        try (Connection connection = connection(); var statement = connection.prepareStatement(
                "insert into metadata_release_artifact values (1, 11, 21, cast(? as jsonb), 'EXCHANGE_QUERY_VERSION', 'APP', 'app-11', null, 'query')")) {
            statement.setString(1, new io.saasforge.metadatarelease.core.json.PortableArtifactJson().canonicalJson(
                    List.of(io.saasforge.metadatarelease.core.FixtureEnvironmentBindings.requirement("reporting-main"))));
            statement.executeUpdate();
        }
        SqlSessionTemplate template = new SqlSessionTemplate(sessionFactory);
        repository = new MybatisEnvironmentBindingRepository(template.getMapper(EnvironmentBindingMapper.class));
        service = new EnvironmentBindingService(
                repository,
                Clock.fixed(NOW, ZoneOffset.UTC), io.saasforge.metadatarelease.core.FixtureEnvironmentBindings.registry(), new io.saasforge.metadatarelease.core.InstallationOwnerResolver(org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class), io.saasforge.metadatarelease.core.FixtureEnvironmentBindings.registry()),
                new DataSourceTransactionManager(dataSource)
        , org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS));
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @Test
    void appendsWithCasAndForksReadyInstallationWithoutChangingOldSnapshot() throws Exception {
        EnvironmentBindingService.BindingUpdate first = service.bind(
                access(), 101L, "reporting-main", new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(201L, 301L), 0L
        );
        assertThat(first).isNotNull();
        assertThat(repository.findCurrentBinding(11L, first.binding().id()))
                .hasValueSatisfying(access -> {
                    assertThat(access.installationId()).isEqualTo(101L);
                    assertThat(access.installationState()).isEqualTo(InstallationState.BINDING_REQUIRED);
                    assertThat(access.binding()).isEqualTo(first.binding());
                });
        assertThat(repository.findCurrentBinding(12L, first.binding().id())).isEmpty();
        List<BindingSnapshot> originalBindings =
                transactions.execute(status -> repository.currentBindings(11L, 101L));
        assertThat(originalBindings).singleElement()
                .satisfies(binding -> assertThat(binding.dataSource().configRevisionId().toString()).isEqualTo("301"));

        assertThatThrownBy(() -> service.bind(
                access(), 101L, "reporting-main", new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(202L, 302L), 0L
        )).hasMessageContaining("REVISION_CONFLICT");

        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("update metadata_release_installation set state = 'READY' where id = 101");
        }
        EnvironmentBindingService.BindingUpdate forked = service.bind(
                access(), 101L, "reporting-main", new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(202L, 302L), 1L
        );

        assertThat(forked).isNotNull();
        assertThat(forked.newVariant()).isTrue();
        assertThat(forked.installationId()).isNotEqualTo(101L);
        originalBindings = transactions.execute(status -> repository.currentBindings(11L, 101L));
        assertThat(originalBindings).singleElement()
                .satisfies(binding -> assertThat(binding.dataSource().configRevisionId().toString()).isEqualTo("301"));
        List<BindingSnapshot> forkedBindings =
                transactions.execute(
                        status -> repository.currentBindings(11L, forked.installationId())
                );
        assertThat(forkedBindings).singleElement()
                .satisfies(binding -> {
                    assertThat(binding.dataSource().configRevisionId().toString()).isEqualTo("302");
                    assertThat(binding.revision()).isEqualTo(2L);
                });
        assertThat(supersedes(forked.installationId())).isEqualTo(101L);
    }

    private static ReleaseAccess access() {
        SecurityContext context = new SecurityContext(
                new TenantContext(7L, "tenant-7", "INTERNAL", "Tenant 7", 1L),
                new AppContext(11L, "app-11", "App 11", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of(EnvironmentBindingService.BIND_PERMISSION), List.of(), "trace-binding"
        );
        return new ReleaseAccess(
                11L, "app-11", 7L,
                new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context
        );
    }

    private static long supersedes(Long installationId) throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement();
             var result = statement.executeQuery(
                     "select supersedes_installation_id from metadata_release_installation where id = "
                             + installationId
             )) {
            result.next();
            return result.getLong(1);
        }
    }

    private static Connection connection() throws Exception {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()
        );
    }
}
