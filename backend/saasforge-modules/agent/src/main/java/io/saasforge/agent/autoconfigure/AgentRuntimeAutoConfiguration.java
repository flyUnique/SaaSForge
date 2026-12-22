package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.metrics.MicrometerAgentMetrics;
import io.saasforge.agent.application.runtime.AgentFinalResponseValidator;
import io.saasforge.agent.application.runtime.AgentMonotonicTimeSource;
import io.saasforge.agent.application.runtime.AgentRuntimeBudgetGuard;
import io.saasforge.agent.application.runtime.DefaultAgentRuntimeGovernanceService;
import io.saasforge.agent.application.runtime.DefaultCapabilityGateway;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.application.runtime.LocalTrustedCapabilityExecutor;
import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.agent.port.runtime.CapabilityGateway;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;

import io.micrometer.core.instrument.MeterRegistry;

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
            AgentApplicationAutoConfiguration.class,
            AgentPersistenceAutoConfiguration.class,
            AgentPayloadAutoConfiguration.class
        })
@ConditionalOnBean({
    AgentThreadRepository.class,
    AgentMessageRepository.class,
    AgentRunRepository.class,
    AgentRunStepRepository.class,
    AgentToolCallRepository.class,
    AgentRunEventRepository.class,
    AgentReleaseRepository.class,
    AgentCapabilityRepository.class,
    AgentPolicyRepository.class,
    AgentSkillReleaseRepository.class,
    AgentApprovalRepository.class,
    AgentBudgetRepository.class,
    AgentPayloadCodec.class,
    TransactionOperations.class
})
public class AgentRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public EffectiveAgentPolicyResolver effectiveAgentPolicyResolver(
            AgentPolicyRepository policies, AgentProperties properties) {
        return new EffectiveAgentPolicyResolver(policies, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRuntimeBudgetGuard agentRuntimeBudgetGuard(
            AgentBudgetRepository budgets,
            AgentRunRepository runs,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock) {
        return new AgentRuntimeBudgetGuard(budgets, runs, transactions, idSupplier, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentMetrics agentMetrics(ObjectProvider<MeterRegistry> meterRegistry) {
        MeterRegistry registry = meterRegistry.getIfAvailable();
        return registry == null ? AgentMetrics.noop() : new MicrometerAgentMetrics(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentTracePort agentTracePort() {
        return AgentTracePort.noop();
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentFinalResponseValidator agentFinalResponseValidator() {
        return new AgentFinalResponseValidator();
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRuntimeGovernancePort agentRuntimeGovernancePort(
            AgentBudgetRepository budgets,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            EffectiveAgentPolicyResolver policies,
            AgentRuntimeBudgetGuard budgetGuard) {
        return new DefaultAgentRuntimeGovernanceService(
                budgets, transactions, idSupplier, clock, policies, budgetGuard);
    }

    @Bean
    @ConditionalOnMissingBean
    public LocalTrustedCapabilityExecutor localTrustedCapabilityExecutor(
            ObjectProvider<LocalTrustedCapabilityHandler> handlers) {
        return new LocalTrustedCapabilityExecutor(handlers.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean
    public CapabilityGateway capabilityGateway(
            AgentCapabilityRepository capabilities,
            AgentToolCallRepository toolCalls,
            AgentPayloadCodec payloadPayloadCodec,
            AgentApprovalRepository approvals,
            ObjectProvider<CapabilityExecutor> executors,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            AgentMetrics metrics,
            AgentTracePort tracePort,
            EffectiveAgentPolicyResolver policies,
            AgentReleaseRepository releases,
            AgentRuntimeBudgetGuard budgetGuard,
            ObjectProvider<io.saasforge.agent.port.session.AgentSessionLeaseRepository> leases,
            ObjectProvider<io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver>
                    security) {
        return new DefaultCapabilityGateway(
                capabilities,
                executors.orderedStream().toList(),
                toolCalls,
                payloadPayloadCodec,
                approvals,
                idSupplier,
                transactions,
                clock,
                metrics,
                tracePort,
                policies,
                releases,
                budgetGuard,
                leases.getIfAvailable(),
                snapshot -> security.getObject().resolve(snapshot));
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentMonotonicTimeSource agentMonotonicTimeSource() {
        return AgentMonotonicTimeSource.system();
    }
}
