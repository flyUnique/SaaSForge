package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory;
import io.saasforge.agent.adapter.agentscope.AgentScopeRuntimeAdapter;
import io.saasforge.agent.adapter.agentscope.AgentScopeSessionAssembler;
import io.saasforge.agent.adapter.agentscope.model.AgentScopeModelFactory;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeTurnCompletionRepository;
import io.saasforge.agent.adapter.agentscope.tool.AgentScopeToolkitFactory;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentNativeOutputMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRunResultMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentRunResultRepository;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeStateMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeWorkspaceMapper;
import io.saasforge.agent.application.runtime.AgentFinalResponseValidator;
import io.saasforge.agent.application.runtime.AgentNativeInputService;
import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.application.runtime.AgentRunResultAcceptanceService;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.port.context.AgentContextSupplementPort;
import io.saasforge.agent.port.context.AgentOutputAcceptancePort;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.execution.AgentExecutionPort;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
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

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(
        after = {
            AgentPersistenceAutoConfiguration.class,
            AgentRuntimeAutoConfiguration.class,
            AgentScopeSourceAutoConfiguration.class,
            AgentScopeToolAutoConfiguration.class,
            AgentScopeModelAutoConfiguration.class,
            AgentAsyncJobStatusAutoConfiguration.class
        },
        before = AgentAsyncJobAutoConfiguration.class)
@ConditionalOnBean({
    AgentSessionLeaseRepository.class,
    AgentSessionSourcePolicy.class,
    AgentRunRepository.class,
    AgentScopeToolkitFactory.class,
    AgentAsyncJobStatusPort.class
})
public class AgentScopeAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AgentRunResultRepository agentRunResultRepository(AgentRunResultMapper mapper) {
        return new MybatisAgentRunResultRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentScopeTurnCompletionRepository agentScopeTurnCompletionRepository(
            AgentScopeStateMapper states,
            AgentSessionLeaseRepository leases,
            AgentPayloadCodec payloadCodec,
            AgentSessionSourcePolicy sources,
            AgentCurrentSecurityContextResolver identities,
            Clock clock,
            @Qualifier("agentIdSupplier") Supplier<Long> ids) {
        return new AgentScopeTurnCompletionRepository(
                states,
                leases,
                new AgentScopeStateCodec(payloadCodec),
                sources,
                identities,
                clock,
                ids);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.saasforge.agent.application.telemetry.AgentRunTelemetry agentRunTelemetry(
            io.saasforge.agent.port.AgentMetrics metrics) {
        return new io.saasforge.agent.application.telemetry.AgentRunTelemetry(metrics);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunHostService agentRunHostService(
            AgentRunRepository runs,
            AgentRunResultRepository results,
            AgentSessionLeaseRepository leases,
            AgentAsyncJobStatusPort jobs,
            AgentCurrentSecurityContextResolver identities,
            AgentRunStepRepository steps,
            AgentToolCallRepository tools,
            AgentApprovalRepository approvals,
            AgentBudgetRepository budgets,
            AgentRunEventRepository events,
            @Qualifier("agentIdSupplier") Supplier<Long> ids,
            Clock clock,
            io.saasforge.agent.application.telemetry.AgentRunTelemetry telemetry) {
        return new AgentRunHostService(
                runs,
                results,
                leases,
                jobs,
                identities,
                steps,
                tools,
                approvals,
                budgets,
                events,
                ids,
                clock,
                telemetry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunResultAcceptanceService agentRunResultAcceptanceService(
            AgentRunRepository runs,
            AgentThreadRepository threads,
            AgentMessageRepository messages,
            AgentRunResultRepository results,
            AgentScopeTurnCompletionRepository completed,
            AgentRunStepRepository steps,
            AgentReleaseRepository releases,
            AgentCurrentSecurityContextResolver identities,
            EffectiveAgentPolicyResolver policies,
            AgentPayloadCodec payloadCodec,
            ObjectProvider<AgentOutputAcceptancePort> hooks,
            AgentBudgetRepository budgets,
            AgentToolCallRepository tools,
            AgentApprovalRepository approvals,
            AgentRunEventRepository events,
            @Qualifier("agentIdSupplier") Supplier<Long> ids,
            Clock clock,
            io.saasforge.agent.application.telemetry.AgentRunTelemetry telemetry) {
        return new AgentRunResultAcceptanceService(
                runs,
                threads,
                messages,
                results,
                completed,
                steps,
                releases,
                identities,
                policies,
                new AgentFinalResponseValidator(),
                payloadCodec,
                hooks.orderedStream().toList(),
                budgets,
                tools,
                approvals,
                events,
                ids,
                clock,
                telemetry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentNativeInputService agentNativeInputService(
            AgentRunRepository runs,
            AgentMessageRepository messages,
            AgentRunStepRepository steps,
            AgentSessionLeaseRepository leases,
            AgentSessionSourcePolicy sources,
            AgentCurrentSecurityContextResolver identities,
            AgentPayloadCodec payloadCodec,
            ObjectProvider<AgentContextSupplementPort> supplements,
            ObjectProvider<io.saasforge.agent.port.context.AgentInputAttachmentPort> attachments,
            @Qualifier("agentIdSupplier") Supplier<Long> ids,
            Clock clock,
            AgentProperties properties) {
        return new AgentNativeInputService(
                runs,
                messages,
                steps,
                leases,
                sources,
                identities,
                payloadCodec,
                supplements.orderedStream().toList(),
                attachments.orderedStream().toList(),
                ids,
                clock,
                properties.getMaxContextBytes());
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentScopeSessionAssembler agentScopeSessionAssembler(
            AgentReleaseRepository releases,
            AgentSkillReleaseRepository skills,
            AgentScopeStateMapper states,
            AgentScopeWorkspaceMapper workspaces,
            AgentSessionLeaseRepository leases,
            AgentSessionSourcePolicy sources,
            AgentCurrentSecurityContextResolver identities,
            AgentPayloadCodec payloadCodec,
            AgentNativeInputService inputs,
            ObjectProvider<AgentScopeModelFactory> models,
            AgentScopeToolkitFactory toolkits,
            AgentNativeOutputMapper receipts,
            AgentRunRepository runs,
            AgentRunEventRepository events,
            @Qualifier("agentIdSupplier") Supplier<Long> ids,
            Clock clock,
            ObjectProvider<io.saasforge.agent.port.runtime.AgentProvisionalOutputObserver>
                    observers,
            ObjectProvider<io.saasforge.agent.application.mcp.AgentMcpSkillContextService> mcpContexts) {
        return new AgentScopeSessionAssembler(
                        releases,
                        skills,
                        states,
                        workspaces,
                        leases,
                        sources,
                        identities,
                        payloadCodec,
                        inputs,
                        invocation -> {
                            var model = models.getIfAvailable();
                            if (model == null)
                                throw new AgentRuntimePolicyException(
                                        "AGENT_MODEL_PROFILE_UNSUPPORTED");
                            return model.create(invocation);
                        },
                        toolkits::create,
                        new AgentScopeHarnessFactory(),
                        receipts,
                        runs,
                        events,
                        ids,
                        clock)
                .withOutputObservers(() -> observers.orderedStream().toList())
                .withMcpContexts(mcpContexts::getIfAvailable);
    }

    @Bean
    @ConditionalOnMissingBean(AgentExecutionPort.class)
    public AgentExecutionPort agentExecutionPort(
            AgentRunHostService host,
            AgentScopeSessionAssembler sessions,
            AgentRunResultAcceptanceService acceptance,
            AgentScopeTurnCompletionRepository completed,
            AgentSessionLeaseRepository leases,
            AgentRunRepository runs,
            AgentToolCallRepository tools,
            AgentApprovalRepository approvals,
            AgentNativeOutputMapper receipts,
            Clock clock) {
        return new AgentScopeRuntimeAdapter(
                host,
                sessions,
                acceptance,
                completed,
                completed,
                leases,
                runs,
                tools,
                approvals,
                receipts,
                clock);
    }
}
