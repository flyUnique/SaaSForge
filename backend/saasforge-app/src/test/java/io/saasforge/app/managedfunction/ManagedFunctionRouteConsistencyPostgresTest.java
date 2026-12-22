package io.saasforge.app.managedfunction;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.managedfunction.adapter.persistence.mybatis.ManagedFunctionRouteMapper;
import io.saasforge.managedfunction.adapter.persistence.mybatis.ManagedFunctionRouteTargetMapper;
import io.saasforge.managedfunction.adapter.persistence.mybatis.MybatisManagedFunctionRouteRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.managedfunction.application.ManagedFunctionRouteView;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.application.RepositoryManagedFunctionRouteSource;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.testsupport.PlatformSchemaFixture;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class ManagedFunctionRouteConsistencyPostgresTest {
    @Container static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:16-alpine");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-04T02:00:00Z"), ZoneOffset.UTC);
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    static MybatisManagedFunctionRouteRepository repository;

    @BeforeAll static void setup() throws Exception {
        var source = new DriverManagerDataSource(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
        PlatformSchemaFixture.initialize(source);
        for (long app : List.of(2L, 3L)) PlatformSchemaFixture.seedScope(source, app, 9L);
        jdbc = new JdbcTemplate(source);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var configuration = new MybatisConfiguration();
        configuration.setLocalCacheScope(org.apache.ibatis.session.LocalCacheScope.STATEMENT);
        configuration.addMapper(ManagedFunctionRouteMapper.class);
        configuration.addMapper(ManagedFunctionRouteTargetMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source); factory.setConfiguration(configuration);
        var sessions = new SqlSessionTemplate(factory.getObject());
        repository = new MybatisManagedFunctionRouteRepository(sessions.getMapper(ManagedFunctionRouteMapper.class),
                sessions.getMapper(ManagedFunctionRouteTargetMapper.class), tx, CLOCK);
    }

    @BeforeEach void clear() { jdbc.execute("truncate managed_function_route_target, managed_function_route"); }

    @ParameterizedTest @ValueSource(longs = {2L, 3L})
    void readersObserveCommitRollbackDeletionAndExplicitGlobalPriorityAcrossApps(long app) {
        long otherApp = app == 2L ? 3L : 2L;
        var first = new RepositoryManagedFunctionRouteSource(repository);
        var second = new RepositoryManagedFunctionRouteSource(repository);
        repository.insertIfAbsent(route(app, "v1", "primary", 0), 1L);
        repository.insertIfAbsent(route(otherApp, "other", "other-app", 0), 1L);
        var boundSnapshot = first.targetSnapshots(app, "test.function");
        assertThat(second.targetSnapshots(app, "test.function")).extracting(ManagedFunctionTargetSnapshot::code)
                .containsExactly("primary");
        tx.executeWithoutResult(status -> {
            repository.replace(route(app, "v2", "secondary", 1), "test.function", 0, 1L);
            assertThat(first.targetSnapshots(app, "test.function")).extracting(ManagedFunctionTargetSnapshot::code)
                    .containsExactly("secondary");
            assertThat(CompletableFuture.supplyAsync(() -> second.targetSnapshots(app, "test.function"))
                    .orTimeout(10, TimeUnit.SECONDS).join()).extracting(ManagedFunctionTargetSnapshot::code)
                    .containsExactly("primary");
            status.setRollbackOnly();
        });
        assertThat(first.find(app, "test.function").orElseThrow().routeConfigVersion()).isEqualTo("v1");
        assertThat(second.find(app, "test.function").orElseThrow().routeConfigVersion()).isEqualTo("v1");
        repository.replace(route(app, "v2", "secondary", 1), "test.function", 0, 1L);
        assertThat(first.targetSnapshots(app, "test.function")).extracting(ManagedFunctionTargetSnapshot::code)
                .containsExactly("secondary");
        assertThat(second.list(app)).extracting(ManagedFunctionRouteView::routeConfigVersion).containsExactly("v2");
        assertThat(second.targetSnapshots(otherApp, "test.function")).extracting(ManagedFunctionTargetSnapshot::code)
                .containsExactly("other-app");
        // Persisted task snapshots remain fixed when current routing changes.
        assertThat(boundSnapshot).extracting(ManagedFunctionTargetSnapshot::code).containsExactly("primary");
        assertThatThrownBy(() -> boundSnapshot.clear()).isInstanceOf(UnsupportedOperationException.class);

        repository.insertIfAbsent(route(null, "global-v1", "global-first", 0), 1L);
        for (long owner : List.of(app, otherApp)) {
            assertThat(first.find(owner, "test.function").orElseThrow().scope()).isEqualTo(MetadataScope.GLOBAL);
            assertThat(first.targetSnapshots(owner, "test.function")).extracting(ManagedFunctionTargetSnapshot::code)
                    .containsExactly("global-first");
            assertThat(second.list(owner)).extracting(ManagedFunctionRouteView::routeConfigVersion).containsExactly("global-v1");
        }
        repository.replace(route(null, "global-v2", "global-second", 1), "test.function", 0, 1L);
        for (long owner : List.of(app, otherApp)) {
            assertThat(first.find(owner, "test.function").orElseThrow().routeConfigVersion()).isEqualTo("global-v2");
            assertThat(second.targetSnapshots(owner, "test.function")).extracting(ManagedFunctionTargetSnapshot::code)
                    .containsExactly("global-second");
        }
        assertThatThrownBy(() -> repository.delete(MetadataScope.APP, app, "test.function", 0))
                .isInstanceOf(io.saasforge.managedfunction.application.ManagedFunctionRouteConflictException.class);
        assertThat(jdbc.queryForObject("select count(*) from managed_function_route_target", Integer.class)).isEqualTo(3);
        tx.executeWithoutResult(status -> {
            repository.delete(MetadataScope.GLOBAL, null, "test.function", 1);
            assertThat(jdbc.queryForObject("select count(*) from managed_function_route_target", Integer.class)).isEqualTo(2);
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("select count(*) from managed_function_route_target", Integer.class)).isEqualTo(3);
        repository.delete(MetadataScope.GLOBAL, null, "test.function", 1);
        assertThat(first.find(app, "test.function").orElseThrow().routeConfigVersion()).isEqualTo("v2");
        repository.delete(MetadataScope.APP, app, "test.function", 1);
        assertThat(first.find(app, "test.function")).isEmpty();
        assertThat(second.list(app)).isEmpty();
        assertThat(second.find(otherApp, "test.function").orElseThrow().routeConfigVersion()).isEqualTo("other");
        assertThat(jdbc.queryForObject("select count(*) from managed_function_route_target", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from managed_function_route_target t left join managed_function_route r on r.id=t.route_id where r.id is null", Integer.class)).isZero();
        assertThatThrownBy(() -> first.find(0, "test.function")).isInstanceOf(IllegalArgumentException.class);
    }

    private static ManagedFunctionRouteView route(Long app, String version, String target, long versionNo) {
        return new ManagedFunctionRouteView(app == null ? MetadataScope.GLOBAL : MetadataScope.APP,
                app, "test.function", version, CLOCK.instant(), versionNo,
                List.of(new ManagedFunctionTargetSnapshot(target, ManagedFunctionPlatform.GENERIC,
                        ManagedFunctionTransport.LOCAL, InvocationMode.SYNC, 1, true, null, null, null, null, null,
                        ManagedFunctionSessionRouting.none(), Duration.ofSeconds(30), version)));
    }
}
