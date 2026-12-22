package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.security.AgentManagementAccess;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.security.AuthorizationPort;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration
@EnableConfigurationProperties(AgentProperties.class)
public class AgentFoundationAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock agentClock(AgentProperties properties) {
        properties.validateFoundation();
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentManagementAccess agentManagementAccess(
            @Lazy AgentCurrentSecurityContextResolver identities, @Lazy AuthorizationPort authorization) {
        return new AgentManagementAccess(identities, authorization);
    }

    @Bean("agentIdSupplier")
    @ConditionalOnMissingBean(name = "agentIdSupplier")
    public Supplier<Long> agentIdSupplier(AgentProperties properties) {
        properties.validateFoundation();
        return MybatisPlusIdGenerator::nextId;
    }

    @Bean("agentObjectMapper")
    @ConditionalOnMissingBean(ObjectMapper.class)
    public JsonMapper agentObjectMapper(AgentProperties properties) {
        properties.validateFoundation();
        return JsonMapper.builder().findAndAddModules().build();
    }

    @Bean
    @ConditionalOnMissingBean
    public PlatformHardPolicy platformHardPolicy(AgentProperties properties) {
        properties.validateFoundation();
        return properties.platformHardPolicy();
    }
}
