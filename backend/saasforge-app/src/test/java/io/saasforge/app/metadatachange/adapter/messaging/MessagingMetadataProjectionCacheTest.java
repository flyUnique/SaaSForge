package io.saasforge.app.metadatachange.adapter.messaging;

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataIdentity;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

class MessagingMetadataProjectionCacheTest {
    @Test void onlyTheExactNonSecretProjectionIsReusedAcrossWarmReadsAndEveryIdentityIsIndependent() {
        var clock=Clock.systemUTC();
        try (var loads=new CacheLoadCoordinator(4,Duration.ofSeconds(2))) {
            var gateway=new DefaultCacheGateway("messaging-test",(scene,scope) -> new ResolvedCachePolicy(new CachePolicy(CacheMode.LOCAL,
                    Duration.ofSeconds(30),Duration.ofSeconds(60),Duration.ZERO,100,1048576,262144,true),"local"),
                    new CaffeineCacheLayer(clock,1048576),null,loads,new SpringCacheReadGuard(),clock);
            var cache=new MessagingMetadataProjectionCache(new NativeMetadataContentCache(gateway));var calls=new AtomicInteger();
            var app11=reference(MetadataScope.APP,11L,302L);var app22=reference(MetadataScope.APP,22L,302L);var global=reference(MetadataScope.GLOBAL,null,302L);
            var first=cache.project(app11,() -> { calls.incrementAndGet();return Map.of("endpoints","cluster-a:9092"); });
            first.put("endpoints","caller changed");
            assertThat(cache.project(app11,() -> { calls.incrementAndGet();return Map.of("endpoints","unused"); })).containsEntry("endpoints","cluster-a:9092");
            assertThat(calls).hasValue(1);
            assertThat(cache.project(app22,() -> { calls.incrementAndGet();return Map.of("endpoints","cluster-b:9092"); })).containsEntry("endpoints","cluster-b:9092");
            assertThat(cache.project(global,() -> { calls.incrementAndGet();return Map.of("endpoints","global:9092"); })).containsEntry("endpoints","global:9092");
            cache.project(reference(MetadataScope.APP,11L,303L),() -> { calls.incrementAndGet();return Map.of("endpoints","new-revision:9092"); });
            assertThat(calls).hasValue(4);
        }
    }
    private static MetadataContentReference reference(MetadataScope scope,Long app,Long revision) {
        return new MetadataContentReference(new MetadataIdentity(scope,app,"MESSAGING_CONNECTION","primary"),revision,"revision:1",1,null,null);
    }
}
