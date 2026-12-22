package io.saasforge.metadatachange.autoconfigure;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatachange.application.OwnedMetadataChangeService;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MetadataChangeRuntimeAutoConfiguration.class,
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({MetadataRevisionRepository.class, MetadataResourceRegistry.class, MetadataOwnerAuthorizationPort.class, Clock.class})
public class OwnedMetadataChangeAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    OwnedMetadataChangeService ownedMetadataChangeService(MetadataRevisionRepository repository, MetadataResourceRegistry registry,
            MetadataOwnerAuthorizationPort authority, Clock clock) {
        return new OwnedMetadataChangeService(repository, registry, authority, clock);
    }
}
