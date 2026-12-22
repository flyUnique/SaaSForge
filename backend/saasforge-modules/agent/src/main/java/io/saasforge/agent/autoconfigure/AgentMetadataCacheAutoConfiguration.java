package io.saasforge.agent.autoconfigure;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentNativeMetadataDefinitions;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentCapabilityVersionEntity;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentReleaseEntity;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillReleaseEntity;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentPolicyEntity;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = CacheCoreAutoConfiguration.class, before = AgentPersistenceAutoConfiguration.class)
public class AgentMetadataCacheAutoConfiguration {
    @Bean public NativeMetadataContentDefinition<AgentCapabilityVersionEntity> agentCapabilityContentDefinition() { return AgentNativeMetadataDefinitions.CAPABILITY; }
    @Bean public NativeMetadataContentDefinition<AgentReleaseEntity> agentReleaseContentDefinition() { return AgentNativeMetadataDefinitions.RELEASE; }
    @Bean public NativeMetadataContentDefinition<AgentSkillReleaseEntity> agentSkillReleaseContentDefinition() { return AgentNativeMetadataDefinitions.SKILL_RELEASE; }
    @Bean public NativeMetadataContentDefinition<AgentPolicyEntity> agentPolicyContentDefinition() { return AgentNativeMetadataDefinitions.POLICY; }
}
