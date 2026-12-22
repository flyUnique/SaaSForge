package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.agent.AgentReleaseMetadataVersionProvider;
import io.saasforge.agent.autoconfigure.AgentPersistenceAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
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
@ConditionalOnBean({AgentReleaseRepository.class, AgentDefinitionRepository.class, MetadataRevisionRepository.class})
public class AgentReleaseMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(AgentReleaseMetadataVersionProvider.class)
    AgentReleaseMetadataVersionProvider agentReleaseMetadataVersionProvider(AgentReleaseRepository p0, AgentDefinitionRepository p1, MetadataSnapshotCodec codec) {
        return new AgentReleaseMetadataVersionProvider(p0, p1, codec);
    }
}
