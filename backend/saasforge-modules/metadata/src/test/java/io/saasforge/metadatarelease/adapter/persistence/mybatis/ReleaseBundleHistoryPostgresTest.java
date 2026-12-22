package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class ReleaseBundleHistoryPostgresTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static MybatisReleasePromotionRepository repository;

    @BeforeAll
    static void setUp() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    create table metadata_release_bundle (
                        id bigint primary key, app_id bigint not null, origin_id bigint,
                        payload_json jsonb not null, bundle_digest varchar(64) not null,
                        artifact_count integer not null, created_at timestamptz not null)
                    """);
            statement.execute("""
                    create table metadata_release_promotion (
                        id bigint primary key, app_id bigint not null, bundle_id bigint not null,
                        state varchar(32) not null)
                    """);
            statement.execute("""
                    create table metadata_release_target (
                        id bigint primary key, app_id bigint not null, target_code varchar(128) not null,
                        target_environment_id varchar(128) not null, target_app_code varchar(128) not null,
                        service_base_url varchar(1000) not null, credential_reference varchar(128),
                        status varchar(32) not null, version_no bigint not null)
                    """);
        }
        ArtifactRef report = new ArtifactRef(
                new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "sales"),
                "reporting", "v2", "a".repeat(64));
        String payload = new tools.jackson.databind.json.JsonMapper().writeValueAsString(new Roots(List.of(report)));
        insertBundle(101L, 11L, payload);
        insertBundle(102L, 11L, payload);
        insertBundle(103L, 12L, payload);
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    insert into metadata_release_bundle
                        (id, app_id, origin_id, payload_json, bundle_digest, artifact_count, created_at)
                    select 104, app_id, 301, payload_json, bundle_digest, artifact_count, created_at
                    from metadata_release_bundle where id = 102
                    """);
            statement.execute("insert into metadata_release_promotion values (201, 11, 101, 'SENDING')");
            statement.execute("insert into metadata_release_promotion values (202, 11, 101, 'RECEIVED')");
            statement.execute("insert into metadata_release_promotion values (203, 12, 103, 'RECEIVED')");
            statement.execute("insert into metadata_release_target values (301, 11, 'a', 'env-a', 'app-a', 'https://a.example.test', null, 'ACTIVE', 0)");
            statement.execute("insert into metadata_release_target values (302, 11, 'b', 'env-b', 'app-a', 'https://b.example.test', null, 'ACTIVE', 0)");
            statement.execute("insert into metadata_release_target values (303, 11, 'c', 'env-c', 'app-a', 'https://c.example.test', null, 'ACTIVE', 0)");
            statement.execute("insert into metadata_release_target values (304, 12, 'd', 'env-d', 'app-b', 'https://d.example.test', null, 'ACTIVE', 0)");
        }
        PooledDataSource dataSource = new PooledDataSource(
                "org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), dataSource));
        configuration.addMapper(ReleasePromotionMapper.class);
        SqlSessionTemplate sessions = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration));
        repository = new MybatisReleasePromotionRepository(
                sessions.getMapper(ReleasePromotionMapper.class), Clock.systemUTC(), new tools.jackson.databind.json.JsonMapper());
    }

    @Test
    void listsOnlySourceBundlesInCurrentAppWithStableCursorAndPushCounts() {
        var first = repository.findBundleHistory(11L, 1, null);
        assertThat(first).singleElement().satisfies(bundle -> {
            assertThat(bundle.id()).isEqualTo(102L);
            assertThat(bundle.roots()).singleElement().satisfies(root ->
                    assertThat(root.key().resourceCode()).isEqualTo("sales"));
            assertThat(bundle.pushCount()).isZero();
        });
        var second = repository.findBundleHistory(11L, 2, 102L);
        assertThat(second).singleElement().satisfies(bundle -> {
            assertThat(bundle.id()).isEqualTo(101L);
            assertThat(bundle.pushCount()).isEqualTo(2L);
            assertThat(bundle.receivedCount()).isEqualTo(1L);
        });
        assertThat(repository.findBundleHistory(12L, 10, null))
                .extracting(bundle -> bundle.id()).containsExactly(103L);
    }

    @Test
    void targetPagesAreBoundedOrderedAndAppScoped() {
        assertThat(repository.countTargets(11L)).isEqualTo(3L);
        assertThat(repository.findTargetPage(11L, 0, 2))
                .extracting(target -> target.id()).containsExactly(303L, 302L);
        assertThat(repository.findTargetPage(11L, 2, 2))
                .extracting(target -> target.id()).containsExactly(301L);
        assertThat(repository.findTargetPage(12L, 0, 2))
                .extracting(target -> target.id()).containsExactly(304L);
    }

    private static void insertBundle(long id, long appId, String payload) throws Exception {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement("""
                insert into metadata_release_bundle
                    (id, app_id, payload_json, bundle_digest, artifact_count, created_at)
                values (?, ?, cast(? as jsonb), ?, 3, now())
                """)) {
            statement.setLong(1, id);
            statement.setLong(2, appId);
            statement.setString(3, payload);
            statement.setString(4, "b".repeat(64));
            statement.executeUpdate();
        }
    }

    private static Connection connection() throws Exception {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private record Roots(List<ArtifactRef> roots) {
    }
}
