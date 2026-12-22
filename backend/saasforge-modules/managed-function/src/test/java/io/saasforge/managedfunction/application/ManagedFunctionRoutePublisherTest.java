package io.saasforge.managedfunction.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.managedfunction.adapter.persistence.InMemoryManagedFunctionRouteRepository;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionRoutePublisherTest {

    private static final long APP_ID = 1L;
    private static final String FUNCTION_CODE = "demo.echo";
    private static final Instant NOW = Instant.parse("2026-07-25T08:00:00Z");

    private InMemoryManagedFunctionRouteRepository repository;
    private RepositoryManagedFunctionRouteSource routeSource;
    private ManagedFunctionRoutePublisher publisher;

    @BeforeEach
    void setUp() {
        repository = new InMemoryManagedFunctionRouteRepository();
        repository.insertIfAbsent(route("v1", "primary", 0L), null);
        routeSource = new RepositoryManagedFunctionRouteSource(repository);
        publisher = new ManagedFunctionRoutePublisher(
                repository,
                new ManagedFunctionRouteValidator(endpoint -> {
                }),
                Clock.fixed(NOW.plusSeconds(1), ZoneOffset.UTC)
        );
    }

    @Test
    void publishesReplacementAndRefreshesLocalCacheImmediately() {
        assertThat(routeSource.find(APP_ID, FUNCTION_CODE))
                .get()
                .extracting(ManagedFunctionRouteView::routeConfigVersion)
                .isEqualTo("v1");

        ManagedFunctionRouteView published = publisher.publish(APP_ID,
                FUNCTION_CODE,
                FUNCTION_CODE,
                io.saasforge.metadata.MetadataScope.GLOBAL,
                "v2",
                List.of(target("secondary")),
                0L,
                42L);

        assertThat(published.routeConfigVersion()).isEqualTo("v2");
        assertThat(published.versionNo()).isEqualTo(1L);
        assertThat(routeSource.find(APP_ID, FUNCTION_CODE))
                .get()
                .extracting(ManagedFunctionRouteView::routeConfigVersion)
                .isEqualTo("v2");
    }

    @Test
    void createsRouteWhenMissingAndExpectedVersionIsZero() {
        String newCode = "external.site-operation";

        ManagedFunctionRouteView created = publisher.publish(APP_ID,
                newCode,
                newCode,
                io.saasforge.metadata.MetadataScope.GLOBAL,
                "v1",
                List.of(target("direct-http")),
                0L,
                42L);

        assertThat(created.functionCode()).isEqualTo(newCode);
        assertThat(created.scope()).isEqualTo(MetadataScope.GLOBAL);
        assertThat(created.appId()).isNull();
        assertThat(created.routeConfigVersion()).isEqualTo("v1");
        assertThat(created.versionNo()).isEqualTo(0L);
        assertThat(routeSource.find(99L, newCode))
                .get()
                .extracting(ManagedFunctionRouteView::routeConfigVersion)
                .isEqualTo("v1");
    }

    @Test
    void publishesGlobalRouteAndRefreshesEveryAppView() {
        String newCode = "external.site-operation";
        assertThat(routeSource.find(99L, newCode)).isEmpty();

        ManagedFunctionRouteView created = publisher.publish(APP_ID,
                newCode,
                newCode,
                MetadataScope.GLOBAL,
                "v1",
                List.of(target("direct-http")),
                0L,
                42L);

        assertThat(created.scope()).isEqualTo(MetadataScope.GLOBAL);
        assertThat(created.appId()).isNull();
        assertThat(routeSource.find(99L, newCode))
                .get()
                .extracting(ManagedFunctionRouteView::routeConfigVersion)
                .isEqualTo("v1");
    }

    @Test
    void canPromoteExistingAppRouteToGlobal() {
        ManagedFunctionRouteView published = publisher.publish(APP_ID,
                FUNCTION_CODE,
                FUNCTION_CODE,
                MetadataScope.GLOBAL,
                "v2",
                List.of(target("shared-site")),
                0L,
                42L);

        assertThat(published.scope()).isEqualTo(MetadataScope.GLOBAL);
        assertThat(published.appId()).isNull();
        assertThat(routeSource.find(99L, FUNCTION_CODE))
                .get()
                .satisfies(route -> {
                    assertThat(route.scope()).isEqualTo(MetadataScope.GLOBAL);
                    assertThat(route.routeConfigVersion()).isEqualTo("v2");
                });
    }

    @Test
    void omittedScopeCannotCreateOrChangeGlobalRoutes() {
        repository.insertIfAbsent(
                new ManagedFunctionRouteView(MetadataScope.GLOBAL,
                null,
                "external.site-operation",
                "v1",
                NOW,
                0L,
                List.of(target("shared-site").toSnapshot("v1"))),
                null
        );

        assertThatThrownBy(() -> publisher.publish(APP_ID,
                "external.site-operation",
                "external.site-operation",
                null,
                "v2",
                List.of(target("shared-site-next")),
                0L,
                42L)).isInstanceOf(NullPointerException.class);
        assertThat(routeSource.find(99L, "external.site-operation"))
                .get()
                .extracting(ManagedFunctionRouteView::routeConfigVersion)
                .isEqualTo("v1");
    }

    @Test
    void rejectsCreateWhenExpectedVersionIsNotZero() {
        assertThatThrownBy(() -> publisher.publish(APP_ID,
                "external.site-operation",
                "external.site-operation",
                io.saasforge.metadata.MetadataScope.GLOBAL,
                "v1",
                List.of(target("direct-http")),
                1L,
                42L)).isInstanceOf(ManagedFunctionRouteConflictException.class);

        assertThat(repository.findByAppIdAndFunctionCode(APP_ID, "external.site-operation")).isEmpty();
    }

    @Test
    void renamesFunctionCodeWhenPublishingReplacement() {
        ManagedFunctionRouteView published = publisher.publish(APP_ID,
                FUNCTION_CODE,
                "demo.renamed",
                io.saasforge.metadata.MetadataScope.GLOBAL,
                "v2",
                List.of(target("primary")),
                0L,
                42L);

        assertThat(published.functionCode()).isEqualTo("demo.renamed");
        assertThat(repository.findByAppIdAndFunctionCode(APP_ID, FUNCTION_CODE)).isEmpty();
        assertThat(repository.findByAppIdAndFunctionCode(APP_ID, "demo.renamed")).isPresent();
        assertThat(routeSource.find(APP_ID, FUNCTION_CODE)).isEmpty();
        assertThat(routeSource.find(APP_ID, "demo.renamed"))
                .get()
                .extracting(ManagedFunctionRouteView::routeConfigVersion)
                .isEqualTo("v2");
    }

    @Test
    void deletesExistingRouteAndClearsLocalCache() {
        publisher.delete(APP_ID, FUNCTION_CODE, 0L);

        assertThat(repository.findByAppIdAndFunctionCode(APP_ID, FUNCTION_CODE)).isEmpty();
        assertThat(routeSource.find(APP_ID, FUNCTION_CODE)).isEmpty();
    }

    @Test
    void rejectsDeleteWhenVersionConflicts() {
        assertThatThrownBy(() -> publisher.delete(APP_ID, FUNCTION_CODE, 9L))
                .isInstanceOf(ManagedFunctionRouteConflictException.class);
        assertThat(repository.findByAppIdAndFunctionCode(APP_ID, FUNCTION_CODE)).isPresent();
    }

    @Test
    void rejectsSameRouteConfigVersionWithoutWriting() {
        assertThatThrownBy(() -> publisher.publish(APP_ID,
                FUNCTION_CODE,
                FUNCTION_CODE,
                io.saasforge.metadata.MetadataScope.GLOBAL,
                "v1",
                List.of(target("secondary")),
                0L,
                42L)).isInstanceOf(ManagedFunctionRouteConflictException.class);

        assertThat(repository.findByAppIdAndFunctionCode(APP_ID, FUNCTION_CODE))
                .get()
                .extracting(ManagedFunctionRouteView::routeConfigVersion)
                .isEqualTo("v1");
    }

    @Test
    void rejectsInvalidTargetsWithoutWriting() {
        ManagedFunctionRouteValidator.TargetDraft disabled = new ManagedFunctionRouteValidator.TargetDraft(
                "disabled",
                io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                ManagedFunctionTransport.LOCAL,
                InvocationMode.SYNC,
                0,
                false,
                null,
                null,
                null,
                null,
                null,
                io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                Duration.ofSeconds(30)
        );

        assertThatThrownBy(() -> publisher.publish(APP_ID,
                FUNCTION_CODE,
                FUNCTION_CODE,
                io.saasforge.metadata.MetadataScope.GLOBAL,
                "v2",
                List.of(disabled),
                0L,
                42L)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("enabled positive-weight target");

        assertThat(repository.findByAppIdAndFunctionCode(APP_ID, FUNCTION_CODE))
                .get()
                .extracting(ManagedFunctionRouteView::routeConfigVersion)
                .isEqualTo("v1");
    }

    private static ManagedFunctionRouteValidator.TargetDraft target(String code) {
        return new ManagedFunctionRouteValidator.TargetDraft(
                code,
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
                Duration.ofSeconds(30)
        );
    }

    private static ManagedFunctionRouteView route(String version, String targetCode, long versionNo) {
        return new ManagedFunctionRouteView(io.saasforge.metadata.MetadataScope.APP,
                APP_ID,
                FUNCTION_CODE,
                version,
                NOW,
                versionNo,
                List.of(target(targetCode).toSnapshot(version)));
    }
}
