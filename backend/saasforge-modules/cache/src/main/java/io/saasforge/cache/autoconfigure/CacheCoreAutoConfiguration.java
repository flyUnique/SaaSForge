package io.saasforge.cache.autoconfigure;

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.metadata.MetadataContentCache;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.port.MetadataSnapshotCache;
import io.saasforge.cache.adapter.metrics.MeteredCacheGateway;
import io.saasforge.cache.adapter.metrics.MicrometerCacheMetrics;
import io.saasforge.cache.adapter.redis.CacheRedisCoordinator;
import io.saasforge.cache.adapter.redis.RedisCacheLayer;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.AtomicCachePolicySnapshotStore;
import io.saasforge.cache.core.CacheGateway;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.CachePolicyResolver;
import io.saasforge.cache.core.CacheSceneDefinition;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.DefaultCachePolicyResolver;
import io.saasforge.cache.port.CacheMetrics;
import io.saasforge.common.redis.autoconfigure.SaaSForgeRedisAutoConfiguration;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = {SaaSForgeRedisAutoConfiguration.class, EventRuntimeAutoConfiguration.class})
@EnableConfigurationProperties(CacheProperties.class)
public class CacheCoreAutoConfiguration {
    @Bean @ConditionalOnMissingBean(name = "metadataVersionContentScene")
    CacheSceneDefinition<MetadataContentReference, MetadataSnapshot> metadataVersionContentScene() { return MetadataContentCache.SCENE; }
    @Bean @ConditionalOnMissingBean(MetadataSnapshotCache.class)
    MetadataContentCache metadataSnapshotCache(CacheGateway gateway) { return new MetadataContentCache(gateway); }
    @Bean @ConditionalOnMissingBean AtomicCachePolicySnapshotStore cachePolicySnapshotStore() { return new AtomicCachePolicySnapshotStore(); }
    @Bean @ConditionalOnMissingBean NativeMetadataContentCache nativeMetadataContentCache(CacheGateway gateway) { return new NativeMetadataContentCache(gateway); }
    @Bean @ConditionalOnMissingBean CacheSceneRegistry cacheSceneRegistry(List<CacheSceneDefinition<?, ?>> scenes,
            List<NativeMetadataContentDefinition<?>> definitions) {
        var all = new java.util.ArrayList<CacheSceneDefinition<?, ?>>(scenes);
        definitions.forEach(definition -> all.add(definition.scene()));
        return new CacheSceneRegistry(all);
    }
    @Bean @ConditionalOnMissingBean CachePolicyResolver cachePolicyResolver(AtomicCachePolicySnapshotStore store, Clock clock, CacheProperties properties, CacheSceneRegistry scenes) { return new DefaultCachePolicyResolver(store, clock, properties.maximumStale(), scenes); }
    @Bean @ConditionalOnMissingBean CaffeineCacheLayer cacheLocalLayer(Clock clock, CacheProperties properties) { return new CaffeineCacheLayer(clock, properties.localBudgetBytes()); }
    @Bean @ConditionalOnBean(RedissonClient.class) @ConditionalOnMissingBean RedisCacheLayer cacheRedisLayer(RedissonClient client, Clock clock) { return new RedisCacheLayer(client, clock); }
    @Bean(destroyMethod = "close") @ConditionalOnMissingBean CacheLoadCoordinator cacheLoadCoordinator(CacheProperties properties) { return new CacheLoadCoordinator(properties.maximumSourceLoads(), properties.sourceTimeout()); }
    @Bean(initMethod = "start", destroyMethod = "close") @ConditionalOnMissingBean
    CacheRedisCoordinator cacheRedisCoordinator(ObjectProvider<RedissonClient> redis, Environment environment, CaffeineCacheLayer local, AtomicCachePolicySnapshotStore store, Clock clock) {
        return new CacheRedisCoordinator(redis.getIfAvailable(), environment.getProperty("saasforge.env", "local"), local, store, clock);
    }
    @Bean(destroyMethod = "close") @ConditionalOnMissingBean
    io.saasforge.cache.core.CacheInvalidationRetry cacheInvalidationRetry() { return new io.saasforge.cache.core.CacheInvalidationRetry(64, 3, java.time.Duration.ofMillis(250)); }
    @Bean @ConditionalOnMissingBean
    CacheMetrics cacheMetrics(ObjectProvider<MeterRegistry> registries, CaffeineCacheLayer local, CacheLoadCoordinator loads,
            io.saasforge.cache.core.CacheInvalidationRetry retries, AtomicCachePolicySnapshotStore store, Clock clock) {
        var registry = registries.getIfAvailable();
        if (registry == null) return CacheMetrics.noop();
        io.saasforge.cache.adapter.metrics.CacheRuntimeMetrics.bind(registry, local, loads, retries, store, clock);
        return new MicrometerCacheMetrics(registry);
    }
    @Bean @ConditionalOnMissingBean(CacheGateway.class)
    CacheGateway cacheGateway(Environment environment, CachePolicyResolver policies, CaffeineCacheLayer local, ObjectProvider<RedisCacheLayer> redis,
            CacheLoadCoordinator loads, Clock clock, CacheSceneRegistry scenes, CacheMetrics metrics, CacheRedisCoordinator hints, io.saasforge.cache.core.CacheInvalidationRetry retries) {
        return new MeteredCacheGateway(new DefaultCacheGateway(environment.getProperty("saasforge.env", "local"), policies, local, redis.getIfAvailable(), loads, new SpringCacheReadGuard(), clock, hints::publishInvalidation, retries, metrics), scenes, policies, metrics);
    }
}
