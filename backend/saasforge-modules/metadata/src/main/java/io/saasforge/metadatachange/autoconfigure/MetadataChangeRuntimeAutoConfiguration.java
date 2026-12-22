package io.saasforge.metadatachange.autoconfigure;

import io.saasforge.metadatachange.application.MetadataChangeService;
import io.saasforge.metadatachange.application.MetadataRevisionQueryService;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataResourceSchema;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.metadatachange.port.MetadataResourceAccessPolicy;
import io.saasforge.metadatachange.port.MetadataChangeRecorder;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatachange.port.MetadataRevisionLifecycleProvider;
import io.saasforge.metadatachange.port.MetadataSnapshotCache;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = MetadataChangePersistenceAutoConfiguration.class)
@ConditionalOnBean(MetadataRevisionRepository.class)
public class MetadataChangeRuntimeAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    MetadataResourceRegistry metadataResourceRegistry(List<MetadataResourceSchema> schemas, List<MetadataResourceAccessPolicy> policies, List<MetadataVersionProvider> providers) {
        return new MetadataResourceRegistry(schemas, policies, providers);
    }
    @Bean @ConditionalOnMissingBean
    MetadataSnapshotCodec metadataSnapshotCodec(ObjectProvider<MetadataSnapshotCache> caches) {
        return new MetadataSnapshotCodec(MetadataSnapshotCodec.DEFAULT_MAXIMUM_BYTES, caches.getIfAvailable(MetadataSnapshotCache::direct));
    }
    @Bean @ConditionalOnMissingBean(MetadataChangeRecorder.class)
    MetadataChangeRecorder metadataChangeRecorder(MetadataRevisionRepository repository, MetadataResourceRegistry registry, Clock clock) {
        return new MetadataChangeService(repository, registry, clock);
    }
    @Bean @ConditionalOnMissingBean(MetadataRevisionReader.class)
    MetadataRevisionQueryService metadataRevisionReader(MetadataRevisionRepository repository, MetadataResourceRegistry registry, MetadataSnapshotCodec codec,
            List<MetadataRevisionLifecycleProvider> lifecycles) {
        return new MetadataRevisionQueryService(repository, registry, codec, lifecycles);
    }
}
