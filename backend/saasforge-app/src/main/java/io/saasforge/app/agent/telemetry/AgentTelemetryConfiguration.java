package io.saasforge.app.agent.telemetry;

import io.saasforge.agent.autoconfigure.AgentApplicationAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentGovernanceQueryAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentManagementAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentRuntimeAutoConfiguration;
import io.saasforge.agent.port.AgentTracePort;
import io.opentelemetry.api.GlobalOpenTelemetry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        before = {
                AgentApplicationAutoConfiguration.class,
                AgentRuntimeAutoConfiguration.class,
                AgentManagementAutoConfiguration.class,
                AgentGovernanceQueryAutoConfiguration.class
        }
)
public class AgentTelemetryConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentTracePort agentTracePort() {
        return new OpenTelemetryAgentTracePort(GlobalOpenTelemetry.getTracer("io.saasforge.agent"));
    }
}
