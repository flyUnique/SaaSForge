package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.mcp.AgentMcpSkillResourceAdmission;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.metadata.AgentSkillResourcePort;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = AgentMcpAutoConfiguration.class, before = AgentSkillInstallationAutoConfiguration.class,
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({AgentMcpConnectionRepository.class, MetadataOwnerAuthorizationPort.class})
public class AgentMcpSkillResourceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(AgentSkillResourcePort.class)
    @ConditionalOnProperty(prefix = "saasforge.agent", name = "mcp-skill-resource-manifest")
    AgentSkillResourcePort agentSkillResourcePort(AgentMcpConnectionRepository connections, org.springframework.beans.factory.ObjectProvider<AgentMcpClient> client,
            MetadataOwnerAuthorizationPort authority,
            @Value("${saasforge.agent.mcp-skill-resource-manifest}") String deploymentManifest) {
        return new AgentMcpSkillResourceAdmission(connections, java.util.Optional.ofNullable(client.getIfAvailable()), authority, deploymentManifest);
    }
}
