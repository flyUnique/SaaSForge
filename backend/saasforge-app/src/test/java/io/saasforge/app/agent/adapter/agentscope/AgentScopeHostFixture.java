package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;

import io.saasforge.agent.adapter.agentscope.AgentScopeExecutionSession;
import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration;
import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory;
import io.saasforge.agent.adapter.agentscope.AgentScopeRuntimeAdapter;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeTurnCompletionRepository;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentNativeOutputMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRunResultMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentRunResultRepository;
import io.saasforge.agent.application.runtime.AgentFinalResponseValidator;
import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.application.runtime.AgentRunResultAcceptanceService;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.context.AgentOutputAcceptancePort;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.execution.AgentExecutionCommand;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem;

import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.util.List;

abstract class AgentScopeHostFixture extends AgentScopeRuntimeFixture {
    @Autowired AgentRunResultMapper resultMapper;
    @Autowired AgentSessionSourcePolicy sources;
    @Autowired AgentApprovalRepository approvals;
    @Autowired AgentToolCallRepository toolCalls;
    @Autowired AgentRunEventRepository events;
    @Autowired AgentAsyncJobStatusPort jobStatus;
    @Autowired AgentNativeOutputMapper receipts;

    protected AgentExecutionCommand command(AgentScopeInvocation original, int attempt) {
        return new AgentExecutionCommand(
                original.run().scope(), original.run().id(), original.run().asyncJobId(), attempt);
    }

    protected AgentScopeRuntimeAdapter adapter(
            AgentScopeInvocation original, Model raw, List<AgentOutputAcceptancePort> hooks) {
        var clock = Clock.systemUTC();
        var completions =
                new AgentScopeTurnCompletionRepository(
                        states,
                        leases,
                        new AgentScopeStateCodec(payloadCodec),
                        sources,
                        snapshot -> original.securityContext(),
                        clock,
                        IDS::incrementAndGet);
        return new AgentScopeRuntimeAdapter(
                host(original),
                (invocation, firstExecution) -> {
                    var store = store(invocation.lease());
                    var harness =
                            new AgentScopeHarnessFactory()
                                    .create(
                                            new AgentScopeHarnessConfiguration(
                                                    "native-host",
                                                    "Answer",
                                                    governed(invocation, raw),
                                                    new Toolkit(),
                                                    store,
                                                    new RemoteFilesystem(
                                                            workspace(invocation.lease()),
                                                            List.of("workspace")),
                                                    java.nio.file.Path.of("/workspace"),
                                                    5));
                    return new AgentScopeExecutionSession(
                            harness,
                            store,
                            RuntimeContext.builder()
                                    .userId(invocation.lease().key().userKey())
                                    .sessionId(invocation.lease().key().sessionKey())
                                    .build(),
                            List.of(
                                    Msg.builder()
                                            .role(io.agentscope.core.message.MsgRole.USER)
                                            .content(TextBlock.builder().text("Question").build())
                                            .build()),
                            false);
                },
                acceptance(original, hooks),
                completions,
                completions,
                leases,
                runs,
                toolCalls,
                approvals,
                receipts,
                clock);
    }

    protected AgentScopeRuntimeAdapter adapter(
            AgentScopeInvocation original, AgentScopeExecutionSession.Factory factory) {
        var clock = Clock.systemUTC();
        var completions =
                new AgentScopeTurnCompletionRepository(
                        states,
                        leases,
                        new AgentScopeStateCodec(payloadCodec),
                        sources,
                        snapshot -> original.securityContext(),
                        clock,
                        IDS::incrementAndGet);
        return new AgentScopeRuntimeAdapter(
                host(original),
                factory,
                acceptance(original, List.of()),
                completions,
                completions,
                leases,
                runs,
                toolCalls,
                approvals,
                receipts,
                clock);
    }

    protected void ready(AgentScopeInvocation invocation) {
        leases.release(invocation.lease());
        var job =
                jobs.findById(invocation.run().scope().tenantId(), invocation.run().asyncJobId())
                        .orElseThrow();
        long version = job.versionNo();
        job.markRunning(Clock.systemUTC().instant());
        assertThat(jobs.updateIfVersionMatches(job, version)).isTrue();
    }

    protected AgentRunHostService host(AgentScopeInvocation invocation) {
        return new AgentRunHostService(
                runs,
                new MybatisAgentRunResultRepository(resultMapper),
                leases,
                jobStatus,
                snapshot -> invocation.securityContext(),
                steps,
                toolCalls,
                approvals,
                budgets,
                events,
                IDS::incrementAndGet,
                Clock.systemUTC(),
                new io.saasforge.agent.application.telemetry.AgentRunTelemetry(io.saasforge.agent.port.AgentMetrics.noop())
        );
    }

    protected AgentRunResultAcceptanceService acceptance(
            AgentScopeInvocation invocation, List<AgentOutputAcceptancePort> hooks) {
        return acceptance(invocation, hooks, Clock.systemUTC());
    }

    protected AgentRunResultAcceptanceService acceptance(
            AgentScopeInvocation invocation, List<AgentOutputAcceptancePort> hooks, Clock clock) {
        var results = new MybatisAgentRunResultRepository(resultMapper);
        var completions =
                new AgentScopeTurnCompletionRepository(
                        states,
                        leases,
                        new AgentScopeStateCodec(payloadCodec),
                        sources,
                        snapshot -> invocation.securityContext(),
                        clock,
                        IDS::incrementAndGet);
        var properties = new AgentProperties();
        properties.getPlatformHardPolicy().setExecutionEnabled(true);
        return new AgentRunResultAcceptanceService(
                runs,
                threads,
                messages,
                results,
                completions,
                steps,
                releases,
                snapshot -> invocation.securityContext(),
                new EffectiveAgentPolicyResolver(policies, properties),
                new AgentFinalResponseValidator(),
                payloadCodec,
                hooks,
                budgets,
                toolCalls,
                approvals,
                events,
                IDS::incrementAndGet,
                clock,
                new io.saasforge.agent.application.telemetry.AgentRunTelemetry(io.saasforge.agent.port.AgentMetrics.noop())
        );
    }
}
