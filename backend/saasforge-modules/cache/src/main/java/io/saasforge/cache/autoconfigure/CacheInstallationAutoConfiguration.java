package io.saasforge.cache.autoconfigure;

import io.saasforge.cache.application.CachePolicyChangeNotifier;
import io.saasforge.cache.application.CachePolicyInstallationService;
import io.saasforge.cache.application.RegisteredCachePolicyGlobalDefault;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.port.CachePolicyGlobalDefaultPort;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.cache.port.CachePolicyVersionPort;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import java.time.Clock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = CacheRuntimeAutoConfiguration.class,
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({CachePolicyRepository.class, CachePolicyVersionPort.class, MetadataPublicationHeadRepository.class,
        MetadataOwnerAuthorizationPort.class, CacheSceneRegistry.class, Clock.class,
        CachePolicyChangeNotifier.class})
public class CacheInstallationAutoConfiguration {
    @Bean @ConditionalOnMissingBean(CachePolicyGlobalDefaultPort.class)
    CachePolicyGlobalDefaultPort cachePolicyGlobalDefault(CacheSceneRegistry scenes, CachePolicyRepository repository,
            MetadataOwnerAuthorizationPort ownership, ObjectProvider<RedissonClient> redis) {
        return new RegisteredCachePolicyGlobalDefault(scenes, repository, ownership, redis.getIfAvailable() != null);
    }

    @Bean @ConditionalOnMissingBean
    CachePolicyInstallationService cachePolicyInstallationService(CachePolicyRepository repository, CachePolicyVersionPort versions,
            MetadataPublicationHeadRepository heads, MetadataOwnerAuthorizationPort ownership, CacheSceneRegistry scenes,
            CachePolicyGlobalDefaultPort globalDefault, Clock clock,
            ObjectProvider<RedissonClient> redis, CachePolicyChangeNotifier changes) {
        return new CachePolicyInstallationService(repository, versions, heads, ownership, scenes, globalDefault, clock,
                redis.getIfAvailable() != null, changes);
    }
}
