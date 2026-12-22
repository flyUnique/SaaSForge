package io.saasforge.app.agent.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.autoconfigure.AgentMcpAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.app.agent.mcp.StreamableHttpAgentMcpClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import io.saasforge.agent.port.mcp.AgentMcpCredentialResolver;
import io.saasforge.app.agent.mcp.AgentMcpNetworkPolicy;
import io.saasforge.app.agent.mcp.PinnedAgentMcpHttpTransport;
import java.net.InetAddress;

@EnableConfigurationProperties(AgentMcpClientProperties.class)
@AutoConfiguration(after = JacksonAutoConfiguration.class, before = AgentMcpAutoConfiguration.class)
@ConditionalOnClass(StreamableHttpAgentMcpClient.class)
public class AgentMcpRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(AgentMcpClient.class)
    public StreamableHttpAgentMcpClient streamableHttpAgentMcpClient(ObjectMapper objectMapper,
            AgentMcpCredentialResolver credentials, AgentMcpClientProperties properties) {
        return new StreamableHttpAgentMcpClient(objectMapper, new PinnedAgentMcpHttpTransport(), credentials,
                new AgentMcpNetworkPolicy(properties.privateNetworkOrigins(), InetAddress::getAllByName));
    }
}
