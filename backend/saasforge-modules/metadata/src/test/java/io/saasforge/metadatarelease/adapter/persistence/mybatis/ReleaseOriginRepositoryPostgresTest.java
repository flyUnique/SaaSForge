package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class ReleaseOriginRepositoryPostgresTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static JdbcTemplate jdbc;
    private static TransactionTemplate transactions;
    private static MybatisReleasePromotionRepository repository;

    @BeforeAll
    static void createSchema() {
        PooledDataSource dataSource = new PooledDataSource(
                "org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                create table metadata_release_origin (
                    id bigint primary key, app_id bigint not null,
                    origin_code varchar(128) not null, origin_domain varchar(128) not null,
                    display_name varchar(200) not null, status varchar(32) not null,
                    created_by_type varchar(32) not null, created_by_id bigint,
                    created_execution_reference varchar(200), created_at timestamptz not null,
                    updated_by_type varchar(32) not null, updated_by_id bigint,
                    updated_execution_reference varchar(200), updated_at timestamptz not null,
                    version_no bigint not null,
                    unique (app_id, origin_domain), unique (app_id, origin_code))
                """);
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), dataSource));
        configuration.addMapper(ReleasePromotionMapper.class);
        SqlSessionTemplate session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration));
        repository = new MybatisReleasePromotionRepository(
                session.getMapper(ReleasePromotionMapper.class), Clock.systemUTC(), new tools.jackson.databind.json.JsonMapper());
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @BeforeEach
    void reset() {
        jdbc.execute("truncate table metadata_release_origin");
    }

    @Test
    void recordsTrustedCreatorAndReusesDomainOnlyWithinTheSameApp() {
        Long first = resolve(11L, 31L);
        Long anotherPrincipal = resolve(11L, 32L);
        Long anotherApp = resolve(12L, 32L);

        assertThat(anotherPrincipal).isEqualTo(first);
        assertThat(anotherApp).isNotEqualTo(first);
        assertThat(jdbc.queryForObject("select count(*) from metadata_release_origin", Long.class))
                .isEqualTo(2L);
        assertThat(jdbc.queryForMap("""
                select app_id, created_by_type, created_by_id, updated_by_id
                from metadata_release_origin where id = ?
                """, first)).containsEntry("app_id", 11L).containsEntry("created_by_type", "SYS_USER")
                .containsEntry("created_by_id", 31L).containsEntry("updated_by_id", 31L);
        assertThat(jdbc.queryForObject("select created_by_id from metadata_release_origin where id = ?",
                Long.class, anotherApp)).isEqualTo(32L);
    }

    @Test
    void laterAuthenticatedReceivesPreserveTheCompleteFirstWriterSnapshot() {
        Long original = resolve(11L, 31L);
        var firstWriter = jdbc.queryForMap("select * from metadata_release_origin where id = ?", original);

        assertThat(resolve(11L, 32L)).isEqualTo(original);
        assertThat(jdbc.queryForMap("select * from metadata_release_origin where id = ?", original))
                .isEqualTo(firstWriter);
    }

    @Test
    void concurrentFirstReceivesReuseOneOrigin() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> results = new ArrayList<>();
        try (var executor = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 4; i++) {
                results.add(executor.submit(() -> {
                    if (!start.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("concurrent receive did not start");
                    }
                    return resolve(11L, 31L);
                }));
            }
            start.countDown();
            Long originId = results.getFirst().get(10, TimeUnit.SECONDS);
            for (Future<Long> result : results) {
                assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(originId);
            }
        }
        assertThat(jdbc.queryForObject("select count(*) from metadata_release_origin", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void rollsBackNewOriginWhenReceivingTransactionFails() {
        assertThatThrownBy(() -> transactions.execute(status -> {
            repository.resolveOrigin(access(11L, 31L), "reporting");
            throw new IllegalStateException("receive failed");
        })).hasMessage("receive failed");
        assertThat(jdbc.queryForObject("select count(*) from metadata_release_origin", Long.class)).isZero();
    }

    private static Long resolve(Long appId, Long actorId) {
        return transactions.execute(status -> repository.resolveOrigin(access(appId, actorId), "reporting"));
    }

    private static ReleaseAccess access(Long appId, Long actorId) {
        SecurityContext context = new SecurityContext(
                new TenantContext(7L, "tenant-7", "INTERNAL", "Tenant 7", 1L),
                new AppContext(appId, "app-" + appId, "App", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, actorId, "receiver", "INTERNAL"),
                Set.of(), Set.of(), List.of(), null, Set.of(), Set.of(), "test",
                AuthenticationMethod.API_KEY);
        return new ReleaseAccess(appId, context.appCode(), 7L,
                new ReleaseActor(PrincipalType.SYS_USER, actorId, null), context);
    }
}
