package io.saasforge.app.agent.adapter.agentscope;


import static org.assertj.core.api.Assertions.assertThat;

import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory;
import io.saasforge.agent.adapter.agentscope.AgentScopeRuntimeAdapter;
import io.saasforge.agent.adapter.agentscope.AgentScopeSessionAssembler;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeTurnCompletionRepository;
import io.saasforge.agent.application.runtime.AgentNativeInputService;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.execution.AgentExecutionResult;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.tool.Toolkit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import reactor.core.publisher.Flux;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

class AgentScopeAssemblyTest extends AgentScopeHostFixture {
    @Autowired AgentSkillReleaseRepository skills;
    @Autowired org.springframework.context.ApplicationContext application;

    @Test
    void applicationAssemblesTheNativeExecutionPortAndHost() {
        assertThat(
                        application.getBeansOfType(
                                io.saasforge.agent.port.execution.AgentExecutionPort.class))
                .hasSize(1);
        assertThat(
                        application.getBean(
                                io.saasforge.agent.application.runtime.AgentRunHostService.class))
                .isNotNull();
        assertThat(application.getBean(AgentScopeSessionAssembler.class)).isNotNull();
    }

    @Test
    void realAssemblyUsesNewInputRegisteredSourcesTypedEventsAndCanonicalJson() {
        var original = invocation(5);
        ready(original);
        var calls = new AtomicInteger();
        var seenInput = new java.util.concurrent.atomic.AtomicReference<List<Msg>>();
        var seenTools = new java.util.concurrent.atomic.AtomicReference<List<ToolSchema>>();
        var seenOptions = new java.util.concurrent.atomic.AtomicReference<GenerateOptions>();
        Model raw =
                new Model() {
                    public String getModelName() {
                        return "assembly";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> input, List<ToolSchema> tools, GenerateOptions options) {
                        calls.incrementAndGet();
                        seenInput.set(input);
                        seenTools.set(tools);
                        seenOptions.set(options);
                        return Flux.just(
                                new ChatResponse(
                                        "one",
                                        List.of(
                                                TextBlock.builder()
                                                        .text("{\"output\":{\"text\":\"answer\"}}")
                                                        .build()),
                                        new ChatUsage(1, 1, 0),
                                        Map.of(),
                                        "stop"));
                    }
                };
        var assembler = assembler(original, raw);
        var clock = Clock.systemUTC();
        var completed =
                new AgentScopeTurnCompletionRepository(
                        states,
                        leases,
                        new AgentScopeStateCodec(payloadCodec),
                        sources,
                        snapshot -> original.securityContext(),
                        clock,
                        IDS::incrementAndGet);
        var runtime =
                new AgentScopeRuntimeAdapter(
                        host(original),
                        assembler,
                        acceptance(original, List.of()),
                        completed,
                        completed,
                        leases,
                        runs,
                        toolCalls,
                        approvals,
                        receipts,
                        clock);
        var result = runtime.execute(command(original, 1));
        assertThat(seenInput.get().stream().anyMatch(m -> "Question".equals(m.getTextContent())))
                .isTrue();
        assertThat(seenOptions.get().getResponseFormat()).isNotNull();
        assertThat(seenTools.get()).isEmpty();
        assertThat(result).isInstanceOf(AgentExecutionResult.Completed.class);
        assertThat(calls).hasValue(1);
        var message =
                messages.findById(
                                original.run().scope(),
                                ((AgentExecutionResult.Completed) result).finalMessageId())
                        .orElseThrow();
        assertThat(
                        payloadCodec
                                .decode(
                                        io.saasforge.agent.core.payload
                                                .AgentPayloadContexts.messageContent(
                                                message.scope(), message.id()),
                                        message.storedContent())
                                .path("text")
                                .asText())
                .isEqualTo("answer");
        assertThat(
                        jdbc.queryForList(
                                "select source_kind from agent_scope_source_dependency where"
                                        + " run_id=?",
                                String.class,
                                original.run().id()))
                .contains("AGENT_MESSAGE", "AGENT_RELEASE");
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_run_event where run_id=? and"
                                        + " event_type='ANSWER_DELTA'",
                                Integer.class,
                                original.run().id()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from information_schema.tables where"
                                    + " table_schema='public' and table_name='agent_checkpoint'",
                                Integer.class))
                .isZero();
    }

    private AgentScopeSessionAssembler assembler(AgentScopeInvocation original, Model raw) {
        var clock = Clock.systemUTC();
        var inputs =
                new AgentNativeInputService(
                        runs,
                        messages,
                        steps,
                        leases,
                        sources,
                        snapshot -> original.securityContext(),
                        payloadCodec,
                        List.of(),
                        IDS::incrementAndGet,
                        clock,
                        262144);
        return new AgentScopeSessionAssembler(
                releases,
                skills,
                states,
                workspaces,
                leases,
                sources,
                snapshot -> original.securityContext(),
                payloadCodec,
                inputs,
                invocation ->
                        governed(invocation, raw)
                                .withFinalSchema(
                                        releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(
                                                        io.saasforge.metadata.MetadataOwner.tenant(
                                                                invocation
                                                                        .run()
                                                                        .scope()
                                                                        .sourceAppId(),
                                                                invocation
                                                                        .run()
                                                                        .scope()
                                                                        .tenantId())),
                                                        invocation.run().agentReleaseId())
                                                .orElseThrow()
                                                .content()
                                                .outputSchema()),
                invocation -> new Toolkit(),
                new AgentScopeHarnessFactory(),
                receipts,
                runs,
                events,
                IDS::incrementAndGet,
                clock);
    }
}
