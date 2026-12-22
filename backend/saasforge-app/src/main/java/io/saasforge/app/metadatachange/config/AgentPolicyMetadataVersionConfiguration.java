package io.saasforge.app.metadatachange.config;

import io.saasforge.agent.autoconfigure.AgentPersistenceAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.app.metadatachange.adapter.agent.AgentPolicyMetadataVersionProvider;
import io.saasforge.app.metadatapublication.adapter.intelligence.AgentPolicyPublicationProvider;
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
@ConditionalOnBean({AgentPolicyRepository.class, MetadataRevisionRepository.class})
public class AgentPolicyMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean
    AgentPolicyMetadataVersionProvider agentPolicyMetadataVersionProvider(AgentPolicyRepository repository, MetadataSnapshotCodec codec) {
        return new AgentPolicyMetadataVersionProvider(repository, codec);
    }
    @Bean
    @ConditionalOnMissingBean
    AgentPolicyPublicationProvider agentPolicyPublicationProvider(AgentPolicyMetadataVersionProvider history) {
        return new AgentPolicyPublicationProvider(history);
    }
}
