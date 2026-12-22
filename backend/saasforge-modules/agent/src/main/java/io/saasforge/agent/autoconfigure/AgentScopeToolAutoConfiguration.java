package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.agentscope.tool.AgentScopeToolkitFactory;
import io.saasforge.agent.application.runtime.AgentNativeToolService;
import io.saasforge.agent.application.runtime.AgentRuntimeBudgetGuard;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityGateway;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(
        after = {AgentRuntimeAutoConfiguration.class, AgentPersistenceAutoConfiguration.class})
@ConditionalOnBean({
    AgentSessionLeaseRepository.class,
    AgentCurrentSecurityContextResolver.class,
    CapabilityGateway.class,
    AgentReleaseRepository.class,
    AgentCapabilityRepository.class,
    AgentToolCallRepository.class,
    AgentRunStepRepository.class,
    AgentApprovalRepository.class,
    AgentPayloadCodec.class,
    EffectiveAgentPolicyResolver.class,
    AgentRuntimeBudgetGuard.class
})
public class AgentScopeToolAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AgentNativeToolService agentNativeTools(
            AgentSessionLeaseRepository leases,
            AgentCurrentSecurityContextResolver security,
            AgentReleaseRepository releases,
            AgentCapabilityRepository capabilities,
            AgentToolCallRepository tools,
            AgentRunStepRepository steps,
            AgentApprovalRepository approvals,
            AgentPayloadCodec payloadCodec,
            CapabilityGateway gateway,
            EffectiveAgentPolicyResolver policies,
            AgentRuntimeBudgetGuard budget,
            @Qualifier("agentIdSupplier") Supplier<Long> ids,
            Clock clock) {
        return new AgentNativeToolService(
                leases,
                security,
                releases,
                capabilities,
                tools,
                steps,
                approvals,
                payloadCodec,
                gateway,
                policies,
                budget,
                ids,
                clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentScopeToolkitFactory agentScopeToolkitFactory(
            AgentNativeToolService tools,
            org.springframework.beans.factory.ObjectProvider<
                            io.saasforge.agent.port.context.AgentSessionSourcePolicy>
                    sources,
            org.springframework.beans.factory.ObjectProvider<AgentCurrentSecurityContextResolver>
                    security) {
        return new AgentScopeToolkitFactory(tools, sources::getObject, security::getObject);
    }

}
