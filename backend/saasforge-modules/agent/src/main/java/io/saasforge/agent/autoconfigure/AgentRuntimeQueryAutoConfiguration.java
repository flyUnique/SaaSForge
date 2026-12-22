package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.event.AgentRunEventQueryService;
import io.saasforge.agent.application.query.AgentRuntimeQueryService;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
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
        after = {
            AgentApplicationAutoConfiguration.class,
            AgentRuntimeAutoConfiguration.class,
            AgentManagementAutoConfiguration.class,
            AgentScopeAutoConfiguration.class
        })
@ConditionalOnBean({
    AgentThreadRepository.class,
    AgentRunRepository.class,
    AgentRunStepRepository.class,
    AgentToolCallRepository.class,
    AgentRunResultRepository.class
})
public class AgentRuntimeQueryAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({
        AgentAliasRepository.class,
        AgentReleaseRepository.class,
        AgentMessageRepository.class,
        AgentSessionLeaseRepository.class,
        AgentPayloadCodec.class,
        TransactionOperations.class,
        Clock.class
    })
    public AgentThreadService agentThreadService(
            AgentAliasRepository aliases,
            AgentReleaseRepository releases,
            AgentThreadRepository threads,
            AgentMessageRepository messages,
            AgentPayloadCodec payloadPayloadCodec,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            ObjectProvider<AgentSessionSourcePolicy> sourcePolicy,
            AgentSessionLeaseRepository leases) {
        return new AgentThreadService(
                aliases,
                releases,
                threads,
                messages,
                payloadPayloadCodec,
                transactions,
                idSupplier,
                clock,
                sourcePolicy::getIfAvailable,
                leases);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRuntimeQueryService agentRuntimeQueryService(
            AgentRunRepository runs,
            AgentThreadRepository threads,
            AgentRunStepRepository steps,
            AgentToolCallRepository toolCalls,
            AgentRunResultRepository results) {
        return new AgentRuntimeQueryService(runs, threads, steps, toolCalls, results);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({
        AgentRunEventRepository.class,
        AgentPolicyRepository.class,
        PlatformHardPolicy.class
    })
    public AgentRunEventQueryService agentRunEventQueryService(
            AgentRunRepository runs,
            AgentThreadRepository threads,
            AgentRunEventRepository events,
            AgentPolicyRepository policies,
            PlatformHardPolicy platformHardPolicy,
            org.springframework.beans.factory.ObjectProvider<
                            io.saasforge.agent.port.runtime.AgentOutputEventProjection>
                    projections) {
        return new AgentRunEventQueryService(
                runs,
                threads,
                events,
                policies,
                platformHardPolicy,
                (context, run, event) -> projections.getObject().project(context, run, event));
    }
}
