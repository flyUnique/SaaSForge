package io.saasforge.app.agent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.util.Set;

@ConfigurationProperties("saasforge.agent.mcp-client")
public record AgentMcpClientProperties(Set<String> privateNetworkOrigins) {
    public AgentMcpClientProperties {
        privateNetworkOrigins = privateNetworkOrigins == null ? Set.of() : Set.copyOf(privateNetworkOrigins);
    }
}
