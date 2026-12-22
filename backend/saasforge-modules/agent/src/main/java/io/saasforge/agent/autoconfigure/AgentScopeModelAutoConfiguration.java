package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.agentscope.model.AgentScopeModelFactory;
import io.saasforge.agent.adapter.agentscope.model.AgentScopeModelObservation;
import io.saasforge.agent.application.runtime.AgentMonotonicTimeSource;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.autoconfigure.AiPersistenceAutoConfiguration;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.autoconfigure.AiRuntimeAutoConfiguration;
import io.saasforge.ai.port.AiModelProfileRegistry;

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
        after = {
            AgentRuntimeAutoConfiguration.class,
            AgentPersistenceAutoConfiguration.class,
            AiPersistenceAutoConfiguration.class,
            AiRuntimeAutoConfiguration.class
        },
        before = AgentManagementAutoConfiguration.class)
@ConditionalOnBean({
    AiProperties.class,
    AiModelProfileRegistry.class,
    AgentReleaseRepository.class,
    AgentSessionLeaseRepository.class
})
public class AgentScopeModelAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AgentScopeModelFactory agentScopeModelFactory(
            AiProperties properties,
            AiModelProfileRegistry profiles,
            AgentReleaseRepository releases,
            ObjectProvider<AgentScopeModelObservation.Factory> observations,
            AgentSessionLeaseRepository leases,
            ObjectProvider<AgentCurrentSecurityContextResolver> security,
            Clock clock,
            ObjectProvider<io.saasforge.agent.port.context.AgentSessionSourcePolicy> sources,
            ObjectProvider<io.saasforge.common.http.ProviderHttpCredentials> credentials) {
        return new AgentScopeModelFactory(
                properties,
                profiles,
                releases,
                observations::getObject,
                leases,
                security::getObject,
                clock,
                sources::getObject, credentials.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(AgentModelProfileCompatibilityPort.class)
    public AgentModelProfileCompatibilityPort agentModelProfileCompatibility(AgentScopeModelFactory factory) {
        return factory::requireCompatible;
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({
        AgentRuntimeGovernancePort.class,
        AiInvocationLifecycleService.class,
        AgentRunStepRepository.class
    })
    public AgentScopeModelObservation.Factory agentScopeModelObservations(
            AgentRuntimeGovernancePort governance,
            AgentRunStepRepository steps,
            AiInvocationLifecycleService lifecycle,
            AgentSessionLeaseRepository leases,
            AgentReleaseRepository releases,
            AiModelProfileRegistry profiles,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> ids,
            Clock clock,
            AgentMonotonicTimeSource monotonic,
            AgentMetrics metrics) {
        return new AgentScopeModelObservation.Factory(
                governance,
                steps,
                lifecycle,
                leases,
                releases,
                profiles,
                transactions,
                ids,
                clock,
                monotonic,
                metrics);
    }
}
