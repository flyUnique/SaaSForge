package io.saasforge.managedfunction.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.managedfunction.application.ManagedFunctionRouteConflictException;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.managedfunction.application.ManagedFunctionRouteView;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionAutoConfiguration;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionPersistenceAutoConfiguration;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MybatisManagedFunctionRouteRepositoryTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    DataSourceAutoConfiguration.class,
                    DataSourceTransactionManagerAutoConfiguration.class,
                    MybatisPlusAutoConfiguration.class,
                    ManagedFunctionPersistenceAutoConfiguration.class,
                    ManagedFunctionAutoConfiguration.class
            ))
            .withPropertyValues(
                    "spring.datasource.url=jdbc:h2:mem:managed-function-repository;MODE=PostgreSQL",
                    "spring.datasource.username=sa",
                    "spring.datasource.password=",
                    "saasforge.managed-function.bootstrap-from-config=false"
            );

    @Test
    void insertsReadsAndAtomicallyReplacesRoute() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            createSchema(context.getBean(DataSource.class));
            ManagedFunctionRouteRepository repository = context.getBean(ManagedFunctionRouteRepository.class);

            ManagedFunctionRouteView inserted = repository.insertIfAbsent(route("v1", 0, "first"), 10L);
            ManagedFunctionRouteView duplicate = repository.insertIfAbsent(route("ignored", 0, "ignored"), 11L);

            assertThat(inserted.routeConfigVersion()).isEqualTo("v1");
            assertThat(duplicate.routeConfigVersion()).isEqualTo("v1");
            assertThat(repository.listByAppId(1L)).hasSize(1);

            ManagedFunctionRouteView replaced = repository.replace(route("v2", 0, "second"), "demo.echo", 0, 12L);

            assertThat(replaced.routeConfigVersion()).isEqualTo("v2");
            assertThat(replaced.versionNo()).isEqualTo(1);
            assertThat(replaced.targets()).extracting(ManagedFunctionTargetSnapshot::code)
                    .containsExactly("second");
            assertThatThrownBy(() -> repository.replace(route("v3", 0, "third"), "demo.echo", 0, 13L))
                    .isInstanceOf(ManagedFunctionRouteConflictException.class);
            assertThat(repository.findByAppIdAndFunctionCode(1L, "demo.echo"))
                    .get()
                    .extracting(ManagedFunctionRouteView::routeConfigVersion)
                    .isEqualTo("v2");

            repository.delete(io.saasforge.metadata.MetadataScope.APP,
                1L,
                "demo.echo",
                1L);
            assertThat(repository.findByAppIdAndFunctionCode(1L, "demo.echo")).isEmpty();
            assertThat(new JdbcTemplate(context.getBean(DataSource.class)).queryForObject(
                    "select count(*) from managed_function_route_target", Integer.class)).isZero();
            assertThatThrownBy(() -> repository.delete(io.saasforge.metadata.MetadataScope.APP,
                1L,
                "demo.echo",
                1L))
                    .isInstanceOf(ManagedFunctionRouteConflictException.class);

            repository.insertIfAbsent(route("v1", 0, "first"), 10L);
            ManagedFunctionRouteView promoted = repository.replace(
                    globalRoute("demo.echo", "v2", 0, "shared"),
                    MetadataScope.APP,
                    1L,
                    "demo.echo",
                    0L,
                    12L
            );
            assertThat(promoted.scope()).isEqualTo(MetadataScope.GLOBAL);
            assertThat(promoted.appId()).isNull();
            assertThat(repository.findByAppIdAndFunctionCode(99L, "demo.echo"))
                    .get()
                    .extracting(ManagedFunctionRouteView::routeConfigVersion)
                    .isEqualTo("v2");
            repository.delete(MetadataScope.GLOBAL,
                null,
                "demo.echo",
                1L);

            ManagedFunctionRouteView global = repository.insertIfAbsent(
                    globalRoute("external.site-operation", "v1", 0, "site"),
                    10L
            );
            assertThat(global.scope()).isEqualTo(MetadataScope.GLOBAL);
            assertThat(repository.findByAppIdAndFunctionCode(99L, "external.site-operation"))
                    .get()
                    .satisfies(route -> {
                        assertThat(route.scope()).isEqualTo(MetadataScope.GLOBAL);
                        assertThat(route.appId()).isNull();
                    });
            assertThat(repository.listByAppId(99L))
                    .extracting(ManagedFunctionRouteView::functionCode)
                    .containsExactly("external.site-operation");
        });
    }

    @Test
    void roundTripKeepsPlatformProfileAndSessionRoutingIsolatedByApp() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            createSchema(context.getBean(DataSource.class));
            ManagedFunctionRouteRepository repository = context.getBean(ManagedFunctionRouteRepository.class);

            repository.insertIfAbsent(sessionRoute(
                    1L, ManagedFunctionPlatform.ALIYUN_FC, "aliyun-sandbox",
                    ManagedFunctionSessionRouting.header("X-FC-Instance-Key")), 10L);
            repository.insertIfAbsent(sessionRoute(
                    2L, ManagedFunctionPlatform.TENCENT_SCF, "tencent-sandbox",
                    ManagedFunctionSessionRouting.cookie("SCF_INSTANCE_KEY")), 11L);

            ManagedFunctionTargetSnapshot appOne = repository
                    .findByAppIdAndFunctionCode(1L, "sandbox.protocol.dispatch").orElseThrow()
                    .targets().getFirst();
            ManagedFunctionTargetSnapshot appTwo = repository
                    .findByAppIdAndFunctionCode(2L, "sandbox.protocol.dispatch").orElseThrow()
                    .targets().getFirst();
            assertThat(appOne.platform()).isEqualTo(ManagedFunctionPlatform.ALIYUN_FC);
            assertThat(appOne.controlPlaneProfileCode()).isEqualTo("aliyun-sandbox");
            assertThat(appOne.sessionRouting().type()).isEqualTo(ManagedFunctionSessionRoutingType.HEADER);
            assertThat(appOne.sessionRouting().keyName()).isEqualTo("X-FC-Instance-Key");
            assertThat(appTwo.platform()).isEqualTo(ManagedFunctionPlatform.TENCENT_SCF);
            assertThat(appTwo.controlPlaneProfileCode()).isEqualTo("tencent-sandbox");
            assertThat(appTwo.sessionRouting().type()).isEqualTo(ManagedFunctionSessionRoutingType.COOKIE);
            assertThat(appTwo.sessionRouting().keyName()).isEqualTo("SCF_INSTANCE_KEY");
        });
    }

    @Test
    void deletePreservesOtherAppsAndGlobalTargetsAndRollsBackWithCaller() {
        runner.run(context -> {
            createSchema(context.getBean(DataSource.class));
            var repository = context.getBean(ManagedFunctionRouteRepository.class);
            var jdbc = new JdbcTemplate(context.getBean(DataSource.class));
            repository.insertIfAbsent(sessionRoute(1L, ManagedFunctionPlatform.ALIYUN_FC,
                    "app-one", ManagedFunctionSessionRouting.none()), 10L);
            repository.insertIfAbsent(sessionRoute(2L, ManagedFunctionPlatform.ALIYUN_FC,
                    "app-two", ManagedFunctionSessionRouting.none()), 10L);
            repository.insertIfAbsent(globalRoute("sandbox.protocol.dispatch", "global", 0, "global"), 10L);
            assertThatThrownBy(() -> repository.delete(MetadataScope.APP, 1L,
                    "sandbox.protocol.dispatch", 1L))
                    .isInstanceOf(ManagedFunctionRouteConflictException.class);
            assertThatThrownBy(() -> repository.delete(MetadataScope.APP, 3L,
                    "sandbox.protocol.dispatch", 0L))
                    .isInstanceOf(ManagedFunctionRouteConflictException.class);
            assertThat(jdbc.queryForObject("select count(*) from managed_function_route_target", Integer.class)).isEqualTo(3);
            var transaction = new org.springframework.transaction.support.TransactionTemplate(
                    context.getBean(org.springframework.transaction.PlatformTransactionManager.class));
            assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                repository.delete(MetadataScope.APP, 1L, "sandbox.protocol.dispatch", 0L);
                throw new IllegalStateException("synthetic caller failure");
            })).hasMessage("synthetic caller failure");
            assertThat(jdbc.queryForObject("select count(*) from managed_function_route_target", Integer.class)).isEqualTo(3);
            assertThat(jdbc.queryForObject("select count(*) from managed_function_route where metadata_scope='APP' and app_id=1", Integer.class)).isOne();
            repository.delete(MetadataScope.APP, 1L, "sandbox.protocol.dispatch", 0L);
            assertThat(jdbc.queryForObject("select count(*) from managed_function_route_target", Integer.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from managed_function_route_target t join managed_function_route r on r.id=t.route_id where r.app_id=2", Integer.class)).isOne();
            assertThat(repository.findByAppIdAndFunctionCode(1L, "sandbox.protocol.dispatch").orElseThrow().scope()).isEqualTo(MetadataScope.GLOBAL);
            repository.delete(MetadataScope.GLOBAL, null, "sandbox.protocol.dispatch", 0L);
            assertThat(jdbc.queryForObject("select count(*) from managed_function_route_target", Integer.class)).isOne();
        });
    }

    private static ManagedFunctionRouteView sessionRoute(
            Long appId,
            ManagedFunctionPlatform platform,
            String profile,
            ManagedFunctionSessionRouting sessionRouting
    ) {
        return new ManagedFunctionRouteView(MetadataScope.APP,
                appId,
                "sandbox.protocol.dispatch",
                "v2",
                Instant.parse("2026-09-11T00:00:00Z"),
                0L,
                List.of(new ManagedFunctionTargetSnapshot(
                        "sandbox", platform, ManagedFunctionTransport.DIRECT_HTTP, InvocationMode.SYNC,
                        1, true, profile, "ap-hongkong", "sandbox-runtime", "prod",
                        URI.create("https://function.example.test/invoke"),
                        sessionRouting, Duration.ofSeconds(30), "v2")));
    }

    private static ManagedFunctionRouteView route(String version, long versionNo, String targetCode) {
        return new ManagedFunctionRouteView(io.saasforge.metadata.MetadataScope.APP,
                1L,
                "demo.echo",
                version,
                Instant.parse("2026-07-25T00:00:00Z"),
                versionNo,
                List.of(new ManagedFunctionTargetSnapshot(
                        targetCode,
                        io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                        ManagedFunctionTransport.DIRECT_HTTP,
                        InvocationMode.SYNC,
                        1,
                        true,
                        null,
                        null,
                        null,
                        null,
                        URI.create("https://function.example.test/invoke"),
                        io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                        Duration.ofSeconds(30),
                        version
                )));
    }

    private static ManagedFunctionRouteView globalRoute(
            String functionCode,
            String version,
            long versionNo,
            String targetCode
    ) {
        return new ManagedFunctionRouteView(MetadataScope.GLOBAL,
                null,
                functionCode,
                version,
                Instant.parse("2026-07-25T00:00:00Z"),
                versionNo,
                List.of(new ManagedFunctionTargetSnapshot(
                        targetCode,
                        io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                        ManagedFunctionTransport.DIRECT_HTTP,
                        InvocationMode.SYNC,
                        1,
                        true,
                        null,
                        null,
                        null,
                        null,
                        URI.create("https://function.example.test/invoke"),
                        io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                        Duration.ofSeconds(30),
                        version
                )));
    }

    private static void createSchema(DataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                create table managed_function_route (
                    id bigint primary key,
                    app_id bigint,
                    metadata_scope varchar(16) not null,
                    function_code varchar(128) not null,
                    route_config_version varchar(64) not null,
                    created_at timestamp with time zone not null,
                    updated_at timestamp with time zone not null,
                    created_by bigint,
                    updated_by bigint,
                    version_no bigint not null,
                    unique (metadata_scope, app_id, function_code)
                )
                """);
        jdbc.execute("""
                create table managed_function_route_target (
                    id bigint primary key,
                    route_id bigint not null,
                    code varchar(64) not null,
                    platform varchar(32) not null,
                    transport varchar(32) not null,
                    invocation_mode varchar(16) not null,
                    weight integer not null,
                    enabled boolean not null,
                    control_plane_profile_code varchar(128),
                    endpoint text,
                    region varchar(64),
                    function_name varchar(128),
                    qualifier varchar(64),
                    session_routing_type varchar(16) not null,
                    session_routing_key_name varchar(128),
                    timeout_ms bigint not null,
                    sort_no integer not null,
                    created_at timestamp with time zone not null,
                    updated_at timestamp with time zone not null,
                    unique (route_id, code)
                )
                """);
    }
}
