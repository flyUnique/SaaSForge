package io.saasforge.cache.autoconfigure;

import io.saasforge.cache.adapter.metadata.CachePolicyMetadataAccessPolicy;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataAdapter;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataSchema;
import io.saasforge.cache.adapter.metadata.CachePolicyRevisionLifecycleProvider;
import io.saasforge.cache.adapter.redis.CacheRedisCoordinator;
import io.saasforge.cache.adapter.scheduling.CachePolicyPoller;
import io.saasforge.cache.application.CachePolicyChangeNotifier;
import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.cache.application.CachePolicyRefreshService;
import io.saasforge.cache.application.CachePolicySnapshotLoader;
import io.saasforge.cache.core.AtomicCachePolicySnapshotStore;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.cache.port.CachePolicyVersionPort;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataChangeRecorder;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.security.AuthorizationPort;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import java.time.Clock;

@AutoConfiguration(after = {CacheCoreAutoConfiguration.class, CachePersistenceAutoConfiguration.class, MetadataChangeRuntimeAutoConfiguration.class})
@ConditionalOnBean(CachePolicyRepository.class)
public class CacheRuntimeAutoConfiguration {
    @Bean @ConditionalOnMissingBean CachePolicyMetadataSchema cachePolicyMetadataSchema(MetadataSnapshotCodec codec) { return new CachePolicyMetadataSchema(codec); }
    @Bean @ConditionalOnMissingBean CachePolicyMetadataAccessPolicy cachePolicyMetadataAccessPolicy(AuthorizationPort authorization) { return new CachePolicyMetadataAccessPolicy(authorization); }
    @Bean @ConditionalOnMissingBean
    CachePolicyRevisionLifecycleProvider cachePolicyRevisionLifecycleProvider(CachePolicyRepository repository, CachePolicyMetadataAccessPolicy access) {
        return new CachePolicyRevisionLifecycleProvider(repository, access);
    }
    @Bean @ConditionalOnMissingBean(CachePolicyVersionPort.class)
    CachePolicyVersionPort cachePolicyVersions(MetadataChangeRecorder recorder, MetadataRevisionReader reader, MetadataRevisionRepository repository, CachePolicyMetadataSchema schema) { return new CachePolicyMetadataAdapter(recorder, reader, repository, schema); }
    @Bean @ConditionalOnMissingBean
    CachePolicySnapshotLoader cachePolicySnapshotLoader(CachePolicyRepository repository, CacheSceneRegistry scenes, Clock clock, ObjectProvider<RedissonClient> redis, CacheProperties properties) {
        return new CachePolicySnapshotLoader(repository, scenes, clock, redis.getIfAvailable() != null, properties.maximumScopes(), properties.maximumPolicies());
    }
    @Bean @ConditionalOnMissingBean CachePolicyRefreshService cachePolicyRefreshService(CachePolicySnapshotLoader loader, AtomicCachePolicySnapshotStore store, io.saasforge.cache.port.CacheMetrics metrics) { return new CachePolicyRefreshService(loader, store, metrics); }
    @Bean(destroyMethod = "close") @ConditionalOnMissingBean
    CachePolicyPoller cachePolicyPoller(CachePolicyRefreshService refresh, CacheProperties properties, CacheRedisCoordinator redis) {
        var poller = new CachePolicyPoller(refresh, properties.checkInterval());
        redis.onPolicyHint(poller::requestRefresh);
        poller.start();
        return poller;
    }
    @Bean @ConditionalOnMissingBean CachePolicyChangeNotifier cachePolicyChangeNotifier(CachePolicyPoller poller, CacheRedisCoordinator redis) { return new CachePolicyChangeNotifier(poller::requestRefresh, redis::publishPolicy); }
    @Bean @ConditionalOnMissingBean
    CachePolicyManagementService cachePolicyManagementService(CachePolicyRepository repository, CachePolicyVersionPort versions, CacheSceneRegistry scenes,
            CachePolicyMetadataAccessPolicy access, Clock clock, ObjectProvider<RedissonClient> redis, CachePolicyChangeNotifier notifier) {
        return new CachePolicyManagementService(repository, versions, scenes, access, clock, redis.getIfAvailable() != null, notifier);
    }
}
