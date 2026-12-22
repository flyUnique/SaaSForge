package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.agent.AgentCapabilityMetadataVersionProvider;
import io.saasforge.agent.autoconfigure.AgentPersistenceAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentPersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class},
        before = MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({AgentCapabilityRepository.class, MetadataRevisionRepository.class})
public class AgentCapabilityMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(AgentCapabilityMetadataVersionProvider.class)
    AgentCapabilityMetadataVersionProvider agentCapabilityMetadataVersionProvider(AgentCapabilityRepository p0, MetadataSnapshotCodec codec) {
        return new AgentCapabilityMetadataVersionProvider(p0, codec);
    }
}
