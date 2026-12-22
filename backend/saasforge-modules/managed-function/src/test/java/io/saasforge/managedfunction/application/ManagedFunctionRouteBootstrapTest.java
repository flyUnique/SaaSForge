package io.saasforge.managedfunction.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.managedfunction.adapter.persistence.InMemoryManagedFunctionRouteRepository;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionProperties;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
class ManagedFunctionRouteBootstrapTest {

    private static final long APP_ID = new AppContext(1L, "app-one", "App One", 0L).appId();
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-07-25T08:00:00Z"), ZoneOffset.UTC);

    @Test
    void importsConfiguredRouteAsGlobalWhenStoreIsEmpty() throws Exception {
        InMemoryManagedFunctionRouteRepository repository = new InMemoryManagedFunctionRouteRepository();
        RepositoryManagedFunctionRouteSource routeSource =
                new RepositoryManagedFunctionRouteSource(repository);
        ManagedFunctionProperties properties = properties("config-v1");

        bootstrap(repository, properties).afterPropertiesSet();

        assertThat(repository.findByAppIdAndFunctionCode(APP_ID, "demo.echo"))
                .get()
                .satisfies(route -> {
                    assertThat(route.scope()).isEqualTo(MetadataScope.GLOBAL);
                    assertThat(route.appId()).isNull();
                    assertThat(route.routeConfigVersion()).isEqualTo("config-v1");
                    assertThat(route.updatedAt()).isEqualTo(CLOCK.instant());
                    assertThat(route.targets()).hasSize(1);
                });
        assertThat(routeSource.targetSnapshots(APP_ID, "demo.echo"))
                .extracting(ManagedFunctionTargetSnapshot::routeConfigVersion)
                .containsExactly("config-v1");
    }

    @Test
    void keepsExistingRouteInsteadOfOverwritingFromConfig() throws Exception {
        InMemoryManagedFunctionRouteRepository repository = new InMemoryManagedFunctionRouteRepository();
        repository.insertIfAbsent(existingRoute(), null);
        RepositoryManagedFunctionRouteSource routeSource =
                new RepositoryManagedFunctionRouteSource(repository);
        ManagedFunctionProperties properties = properties("config-v2");

        bootstrap(repository, properties).afterPropertiesSet();

        assertThat(repository.findByAppIdAndFunctionCode(APP_ID, "demo.echo"))
                .get()
                .satisfies(route -> {
                    assertThat(route.scope()).isEqualTo(MetadataScope.GLOBAL);
                    assertThat(route.appId()).isNull();
                    assertThat(route.routeConfigVersion()).isEqualTo("db-v1");
                });
        assertThat(routeSource.targetSnapshots(APP_ID, "demo.echo"))
                .extracting(ManagedFunctionTargetSnapshot::routeConfigVersion)
                .containsExactly("db-v1");
    }

    @Test
    void configuredRouteIsGlobalForEveryApp() throws Exception {
        InMemoryManagedFunctionRouteRepository repository = new InMemoryManagedFunctionRouteRepository();
        ManagedFunctionProperties properties = properties("config-v1");

        bootstrap(repository, properties).afterPropertiesSet();

        assertThat(repository.findByAppIdAndFunctionCode(APP_ID, "demo.echo"))
                .get()
                .satisfies(route -> {
                    assertThat(route.scope()).isEqualTo(MetadataScope.GLOBAL);
                    assertThat(route.appId()).isNull();
                });
        assertThat(repository.findByAppIdAndFunctionCode(99L, "demo.echo"))
                .get()
                .satisfies(route -> {
                    assertThat(route.scope()).isEqualTo(MetadataScope.GLOBAL);
                    assertThat(route.appId()).isNull();
                });
    }

    private static ManagedFunctionRouteBootstrap bootstrap(
            InMemoryManagedFunctionRouteRepository repository,
            ManagedFunctionProperties properties
    ) {
        return new ManagedFunctionRouteBootstrap(
                properties,
                repository,
                new ManagedFunctionRouteValidator(endpoint -> { }),
                CLOCK
        );
    }

    private static ManagedFunctionProperties properties(String routeConfigVersion) {
        ManagedFunctionProperties.TargetProperties target = new ManagedFunctionProperties.TargetProperties();
        target.setCode("local");
        target.setPlatform("GENERIC");
        target.setTransport(ManagedFunctionTransport.LOCAL.name());
        target.setSessionRoutingType("NONE");
        target.setInvocationMode(InvocationMode.SYNC.name());
        target.setWeight(1);
        target.setEnabled(true);
        target.setTimeout(Duration.ofSeconds(30));
        ManagedFunctionProperties.LogicalFunctionProperties logical =
                new ManagedFunctionProperties.LogicalFunctionProperties();
        logical.setRouteConfigVersion(routeConfigVersion);
        logical.setTargets(List.of(target));
        ManagedFunctionProperties properties = new ManagedFunctionProperties();
        properties.setLogicalFunctions(Map.of("demo.echo", logical));
        return properties;
    }

    private static ManagedFunctionRouteView existingRoute() {
        ManagedFunctionTargetSnapshot target = new ManagedFunctionTargetSnapshot(
                "local",
                io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                ManagedFunctionTransport.LOCAL,
                InvocationMode.SYNC,
                1,
                true,
                null,
                null,
                null,
                null,
                null,
                io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                Duration.ofSeconds(30),
                "db-v1"
        );
        return new ManagedFunctionRouteView(MetadataScope.GLOBAL,
                null,
                "demo.echo",
                "db-v1",
                CLOCK.instant().minusSeconds(60),
                3,
                List.of(target));
    }
}
