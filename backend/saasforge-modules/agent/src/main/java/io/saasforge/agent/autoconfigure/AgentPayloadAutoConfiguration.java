package io.saasforge.agent.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.payload.JsonAgentPayloadCodec;
import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = AgentFoundationAutoConfiguration.class)
@EnableConfigurationProperties(AgentProperties.class)
public class AgentPayloadAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentCanonicalJson agentCanonicalJson(AgentProperties properties) {
        properties.validateFoundation();
        return new AgentCanonicalJson();
    }

    @Bean
    @ConditionalOnMissingBean(AgentPayloadCodec.class)
    public AgentPayloadCodec agentPayloadCodec(
            AgentProperties properties,
            ObjectMapper json
    ) {
        properties.validateFoundation();
        return new JsonAgentPayloadCodec(json, properties.getMaxInlineSensitivePayloadBytes());
    }
}
