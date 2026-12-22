package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentOutputEventProjection;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentSessionSourceMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.MybatisAgentSessionSourcePolicy;
import io.saasforge.agent.application.runtime.AgentMetadataSourceValidator;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.context.AgentSessionSourceValidator;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.AgentOutputEventProjection;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(
        after = AgentPersistenceAutoConfiguration.class,
        before = {
            AgentScopeModelAutoConfiguration.class,
            AgentScopeToolAutoConfiguration.class,
            AgentRuntimeQueryAutoConfiguration.class
        })
@ConditionalOnBean({
    AgentSessionLeaseRepository.class,
    io.saasforge.agent.port.runtime.AgentMessageRepository.class,
    AgentReleaseRepository.class,
    AgentCapabilityRepository.class,
    AgentSkillReleaseRepository.class,
    AgentPayloadCodec.class
})
public class AgentScopeSourceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public io.saasforge.agent.application.mcp.AgentMcpSkillContextService agentMcpSkillContextService(
            ObjectProvider<io.saasforge.agent.port.metadata.AgentMcpConnectionRepository> connections,
            ObjectProvider<io.saasforge.agent.port.mcp.AgentMcpClient> clients, Clock clock) {
        return new io.saasforge.agent.application.mcp.AgentMcpSkillContextService(
                connections::getIfAvailable, clients::getIfAvailable, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentMetadataSourceValidator agentMetadataSourceValidator(
            AgentReleaseRepository releases,
            AgentCapabilityRepository capabilities,
            AgentSkillReleaseRepository skills) {
        return new AgentMetadataSourceValidator(releases, capabilities, skills);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.saasforge.agent.application.runtime.AgentMessageSourceValidator
            agentMessageSourceValidator(
                    io.saasforge.agent.port.runtime.AgentMessageRepository messages, Clock clock) {
        return new io.saasforge.agent.application.runtime.AgentMessageSourceValidator(
                messages, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentSessionSourcePolicy agentSessionSourcePolicy(
            AgentSessionSourceMapper mapper,
            AgentSessionLeaseRepository leases,
            ObjectProvider<AgentSessionSourceValidator> validators,
            @Qualifier("agentTransactionOperations") TransactionOperations tx,
            @Qualifier("agentIdSupplier") Supplier<Long> ids,
            Clock clock) {
        return new MybatisAgentSessionSourcePolicy(
                mapper, leases, validators.orderedStream().toList(), tx, ids, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentOutputEventProjection agentOutputEventProjection(
            AgentSessionSourcePolicy sources,
            AgentPayloadCodec payloadCodec,
            Clock clock) {
        return new MybatisAgentOutputEventProjection(sources, payloadCodec, clock);
    }
}
