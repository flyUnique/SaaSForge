package io.saasforge.managedfunction.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.managedfunction.adapter.persistence.InMemoryManagedFunctionRouteRepository;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RepositoryManagedFunctionRouteSourceTest {

    private static final long APP_ID = 1L;
    private static final String FUNCTION_CODE = "demo.echo";

    @Test
    void readsPublishedTargetChangesImmediately() {
        MutableClock clock = new MutableClock(Instant.parse("2026-07-25T00:00:00Z"));
        InMemoryManagedFunctionRouteRepository repository = new InMemoryManagedFunctionRouteRepository();
        repository.insertIfAbsent(route("v1", "primary", 0L, clock.instant()), null);
        RepositoryManagedFunctionRouteSource source =
                new RepositoryManagedFunctionRouteSource(repository);
        assertThat(source.targetSnapshots(APP_ID, FUNCTION_CODE))
                .extracting(ManagedFunctionTargetSnapshot::code)
                .containsExactly("primary");

        clock.advance(Duration.ofSeconds(1));
        repository.replace(route("v2", "secondary", 1L, clock.instant()), FUNCTION_CODE, 0L, 42L);

        assertThat(source.targetSnapshots(APP_ID, FUNCTION_CODE))
                .extracting(ManagedFunctionTargetSnapshot::code)
                .containsExactly("secondary");
        assertThat(source.find(APP_ID, FUNCTION_CODE))
                .get()
                .extracting(ManagedFunctionRouteView::routeConfigVersion)
                .isEqualTo("v2");
    }

    @Test
    void readsChangedRouteImmediatelyWithoutLocalInvalidationOrTtl() {
        MutableClock clock = new MutableClock(Instant.parse("2026-07-25T00:00:00Z"));
        InMemoryManagedFunctionRouteRepository repository = new InMemoryManagedFunctionRouteRepository();
        repository.insertIfAbsent(route("v1", "primary", 0L, clock.instant()), null);
        RepositoryManagedFunctionRouteSource source =
                new RepositoryManagedFunctionRouteSource(repository);
        assertThat(source.targetSnapshots(APP_ID, FUNCTION_CODE))
                .extracting(ManagedFunctionTargetSnapshot::code)
                .containsExactly("primary");

        clock.advance(Duration.ofSeconds(1));
        repository.replace(route("v2", "secondary", 1L, clock.instant()), FUNCTION_CODE, 0L, 42L);
        assertThat(source.targetSnapshots(APP_ID, FUNCTION_CODE))
                .extracting(ManagedFunctionTargetSnapshot::code)
                .containsExactly("secondary");
        repository.delete(MetadataScope.APP, APP_ID, FUNCTION_CODE, 1L);
        assertThat(source.find(APP_ID, FUNCTION_CODE)).isEmpty();
        assertThat(source.list(APP_ID)).isEmpty();
    }

    @Test
    void globalRouteCanBeResolvedFromAnyApp() {
        MutableClock clock = new MutableClock(Instant.parse("2026-07-25T00:00:00Z"));
        InMemoryManagedFunctionRouteRepository repository = new InMemoryManagedFunctionRouteRepository();
        repository.insertIfAbsent(globalRoute("v1", "shared-site", 0L, clock.instant()), null);
        RepositoryManagedFunctionRouteSource source =
                new RepositoryManagedFunctionRouteSource(repository);

        assertThat(source.find(99L, FUNCTION_CODE))
                .get()
                .satisfies(route -> {
                    assertThat(route.scope()).isEqualTo(MetadataScope.GLOBAL);
                    assertThat(route.appId()).isNull();
                    assertThat(route.routeConfigVersion()).isEqualTo("v1");
                });
        assertThat(source.targetSnapshots(99L, FUNCTION_CODE))
                .extracting(ManagedFunctionTargetSnapshot::code)
                .containsExactly("shared-site");
        assertThat(source.list(99L))
                .extracting(ManagedFunctionRouteView::scope)
                .containsExactly(MetadataScope.GLOBAL);
    }

    private static ManagedFunctionRouteView route(
            String version,
            String targetCode,
            long versionNo,
            Instant updatedAt
    ) {
        return new ManagedFunctionRouteView(io.saasforge.metadata.MetadataScope.APP,
                APP_ID,
                FUNCTION_CODE,
                version,
                updatedAt,
                versionNo,
                List.of(new ManagedFunctionTargetSnapshot(
                        targetCode,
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
                        version
                )));
    }

    private static ManagedFunctionRouteView globalRoute(
            String version,
            String targetCode,
            long versionNo,
            Instant updatedAt
    ) {
        return new ManagedFunctionRouteView(MetadataScope.GLOBAL,
                null,
                FUNCTION_CODE,
                version,
                updatedAt,
                versionNo,
                List.of(new ManagedFunctionTargetSnapshot(
                        targetCode,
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
                        version
                )));
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
