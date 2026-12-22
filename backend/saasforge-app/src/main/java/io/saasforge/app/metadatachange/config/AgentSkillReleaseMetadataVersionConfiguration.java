package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.agent.AgentSkillReleaseMetadataVersionProvider;
import io.saasforge.agent.autoconfigure.AgentPersistenceAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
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
@ConditionalOnBean({AgentSkillReleaseRepository.class, AgentSkillDefinitionRepository.class, MetadataRevisionRepository.class})
public class AgentSkillReleaseMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(AgentSkillReleaseMetadataVersionProvider.class)
    AgentSkillReleaseMetadataVersionProvider agentSkillReleaseMetadataVersionProvider(AgentSkillReleaseRepository p0, AgentSkillDefinitionRepository p1, MetadataSnapshotCodec codec) {
        return new AgentSkillReleaseMetadataVersionProvider(p0, p1, codec);
    }
}
