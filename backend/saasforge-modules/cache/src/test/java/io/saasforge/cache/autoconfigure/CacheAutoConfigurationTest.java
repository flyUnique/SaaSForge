package io.saasforge.cache.autoconfigure;

import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.cache.application.CachePolicyRefreshService;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.cache.core.CacheGateway;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicyResolver;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatachange.port.MetadataSnapshotCache;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class CacheAutoConfigurationTest {
    @Test void unifiedNativeMetadataCacheIsAssembledOnceAndUsesDefaultsWithoutRedis() {
        runner().withBean(MetadataRevisionRepository.class, () -> mock(MetadataRevisionRepository.class)).run(c -> {
            assertThat(c).hasNotFailed().hasSingleBean(MetadataSnapshotCache.class);
            var clock = c.getBean(Clock.class);
            c.getBean(io.saasforge.cache.core.AtomicCachePolicySnapshotStore.class).install(
                    new io.saasforge.cache.core.CachePolicySnapshot(java.util.Map.of(), java.util.Map.of(), clock.instant(), true));
            var support = new NativeMetadataVersionSupport("TEST", java.util.Set.of(MetadataScope.APP), c.getBean(MetadataSnapshotCodec.class));
            var identity = new MetadataIdentity(MetadataScope.APP, 2L, "TEST", "same");
            var first = support.revision(identity, 10L, 1L, null, null, "PUBLISHED", true, "10:1", 1, java.util.Map.of("title", "one"));
            var second = support.revision(identity, 10L, 1L, null, null, "ARCHIVED", false, "10:1", 1, java.util.Map.of("title", "one"));
            assertThat(second.snapshot()).isEqualTo(first.snapshot());
            assertThat(second.lifecycle()).isEqualTo("ARCHIVED");
            assertThat(c.getBean(CachePolicyResolver.class).resolve("metadata-version-content", CacheDataScope.app(2L)).policy().mode()).isEqualTo(CacheMode.LOCAL);
            assertThat(c.getBean(io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer.class).estimatedSlots()).isPositive();
        });
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(CacheCoreAutoConfiguration.class,
                        CachePersistenceAutoConfiguration.class, CacheRuntimeAutoConfiguration.class, MetadataChangeRuntimeAutoConfiguration.class))

                .withBean(Clock.class, Clock::systemUTC)
                .withBean(AuthorizationPort.class, () -> (c, r) -> PermissionDecision.allowed());
    }
    @Test void noSelfConditionalBeanCycleAndStartsOffWithoutRedis() {
        runner().withBean(CachePolicyRepository.class, () -> mock(CachePolicyRepository.class))
                .withBean(MetadataRevisionRepository.class, () -> mock(MetadataRevisionRepository.class)).run(c -> {
                    assertThat(c).hasNotFailed().hasSingleBean(CacheGateway.class).hasSingleBean(CachePolicyManagementService.class)
                            .hasSingleBean(io.saasforge.cache.adapter.metadata.CachePolicyRevisionLifecycleProvider.class);
                    assertThat(c.getBean(CachePolicyResolver.class).resolve("unknown", CacheDataScope.app(2L)).policy().mode()).isEqualTo(CacheMode.OFF);
                    assertThat(c.getBean(CachePolicyRefreshService.class).refresh().successful()).isTrue();
                });
    }
    @Test void noMapperDoesNotInstallManagementOrBypassSecurity() {
        runner().run(c -> assertThat(c).hasNotFailed().hasSingleBean(CacheGateway.class).doesNotHaveBean(CachePolicyManagementService.class));
    }
    @Test void missingMetadataDependencyFailsExplicitlyWhenPolicyPersistenceExists() {
        runner().withBean(CachePolicyRepository.class, () -> mock(CachePolicyRepository.class)).run(c -> assertThat(c).hasFailed());
    }
    @Test void runtimeMetricsAreBoundedAndExposeLoaderAndLocalCapacity() {
        var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        runner().withBean(io.micrometer.core.instrument.MeterRegistry.class, () -> meters).run(c -> {
            assertThat(c).hasNotFailed();
            assertThat(meters.find("saasforge.cache.local.weight").gauge()).isNotNull();
            assertThat(meters.find("saasforge.cache.loads.coalesced").functionCounter()).isNotNull();
            assertThat(meters.find("saasforge.cache.invalidation.exhausted").functionCounter()).isNotNull();
            assertThat(meters.getMeters()).allSatisfy(meter -> assertThat(meter.getId().getTags()).isEmpty());
        });
    }
    @Test void policyLoadTimeoutMustBePositiveAndBounded() {
        for (String timeout : java.util.List.of("0", "61")) {
            runner().withPropertyValues("saasforge.cache.policy-load-timeout-seconds=" + timeout).run(c -> assertThat(c).hasFailed());
        }
    }
    @Test void invalidResourceBudgetsFailAtStartup() {
        runner().withPropertyValues("saasforge.cache.maximum-source-loads=0").run(c -> assertThat(c).hasFailed());
    }
}
