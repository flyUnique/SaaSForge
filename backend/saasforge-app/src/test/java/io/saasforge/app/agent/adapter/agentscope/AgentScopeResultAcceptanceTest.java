package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeTurnCompletionRepository;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRunResultMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentRunResultRepository;
import io.saasforge.agent.application.runtime.AgentFinalResponseValidator;
import io.saasforge.agent.application.runtime.AgentRunResultAcceptanceService;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.context.AgentOutputAcceptancePort;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.security.PrincipalType;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

class AgentScopeResultAcceptanceTest extends AgentScopeRuntimeFixture {
    @Autowired AgentRunResultMapper resultMapper;
    @Autowired AgentSessionSourcePolicy sources;
    @Autowired AgentApprovalRepository approvals;
    @Autowired AgentToolCallRepository toolCalls;
    @Autowired AgentRunEventRepository events;

    @Test
    void savedTurnIsAcceptedOnceByFreshServicesAndUsesActualSystemActor() {
        var invocation = invocation(5);
        start(invocation);
        var calls = new AtomicInteger();
        Long observation = saveCompleted(invocation, calls);
        var first = acceptance(invocation, List.of()).accept(invocation, "turn-result");
        var repeated = acceptance(invocation, List.of()).accept(invocation, "turn-result");
        assertThat(repeated).isEqualTo(first);
        assertThat(first.modelObservationId()).isEqualTo(observation);
        assertThat(first.acceptedByType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(first.acceptedById()).isNull();
        assertThat(first.asyncJobId()).isEqualTo(invocation.run().asyncJobId());
        assertThat(calls).hasValue(1);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_message where run_id=? and"
                                        + " role='ASSISTANT'",
                                Integer.class,
                                invocation.run().id()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_run_event where run_id=? and"
                                        + " event_type='RUN_SUCCEEDED'",
                                Integer.class,
                                invocation.run().id()))
                .isEqualTo(1);
        var message =
                messages.findById(invocation.run().scope(), first.finalMessageId()).orElseThrow();
        assertThat(message.createdByType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(message.createdById()).isNull();
        assertThatThrownBy(() -> acceptance(invocation, List.of()).accept(invocation, "wrong-turn"))
                .hasMessageContaining("AGENT_RESULT_IDENTITY_MISMATCH");
    }

    @Test
    void citationFailureRollsBackMessageResultAndTerminalEventButKeepsCompletedSdkTurn() {
        var invocation = invocation(5);
        start(invocation);
        var calls = new AtomicInteger();
        saveCompleted(invocation, calls);
        assertThatThrownBy(
                        () ->
                                acceptance(
                                                invocation,
                                                List.of(
                                                        output -> {
                                                            throw new IllegalStateException(
                                                                    "fixture-citation-failure");
                                                        }))
                                        .accept(invocation, "turn-result"))
                .hasMessageContaining("fixture-citation-failure");
        assertThat(
                        new MybatisAgentRunResultRepository(resultMapper)
                                .findByRunId(invocation.run().scope(), invocation.run().id()))
                .isEmpty();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_message where run_id=? and"
                                        + " role='ASSISTANT'",
                                Integer.class,
                                invocation.run().id()))
                .isZero();
        assertThat(store(invocation.lease()).completed()).isPresent();
        assertThat(acceptance(invocation, List.of()).accept(invocation, "turn-result")).isNotNull();
        assertThat(calls).hasValue(1);
    }

    @Test
    void deadlinePassingDuringAcceptanceRollsBackAllAcceptedOutput() {
        var invocation = invocation(5);
        start(invocation);
        saveCompleted(invocation, new AtomicInteger());
        var instant = new java.util.concurrent.atomic.AtomicReference<>(java.time.Instant.now());
        Clock advancing =
                new Clock() {
                    public java.time.ZoneId getZone() {
                        return java.time.ZoneOffset.UTC;
                    }

                    public Clock withZone(java.time.ZoneId zone) {
                        return this;
                    }

                    public java.time.Instant instant() {
                        return instant.get();
                    }
                };
        assertThatThrownBy(
                        () ->
                                acceptance(
                                                invocation,
                                                List.of(
                                                        output ->
                                                                instant.set(
                                                                        invocation
                                                                                .run()
                                                                                .deadlineAt()
                                                                                .plusSeconds(1))),
                                                advancing)
                                        .accept(invocation, "turn-result"))
                .hasMessageContaining("AGENT_RESULT_EXPIRED");
        assertThat(
                        new MybatisAgentRunResultRepository(resultMapper)
                                .findByRunId(invocation.run().scope(), invocation.run().id()))
                .isEmpty();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_message where run_id=? and"
                                        + " role='ASSISTANT'",
                                Integer.class,
                                invocation.run().id()))
                .isZero();
    }

    private void start(AgentScopeInvocation invocation) {
        var run = invocation.run();
        assertThat(
                        runs.updateIfVersionMatches(
                                run.start(
                                        run.identitySnapshot().principalId(),
                                        Clock.systemUTC().instant()),
                                run.versionNo()))
                .isTrue();
    }

    private Long saveCompleted(AgentScopeInvocation invocation, AtomicInteger calls) {
        Model raw =
                new Model() {
                    public String getModelName() {
                        return "fixture";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> input, List<ToolSchema> tools, GenerateOptions options) {
                        calls.incrementAndGet();
                        return Flux.just(
                                new ChatResponse(
                                        "fixture",
                                        List.of(TextBlock.builder().text("answer").build()),
                                        null,
                                        Map.of(),
                                        "stop"));
                    }
                };
        governed(invocation, raw).stream(
                        List.of(
                                Msg.builder()
                                        .role(io.agentscope.core.message.MsgRole.USER)
                                        .content(TextBlock.builder().text("input").build())
                                        .build()),
                        List.of(),
                        null)
                .collectList()
                .block(Duration.ofSeconds(10));
        Long observation =
                steps.listByRunId(invocation.run().scope(), invocation.run().id(), 0, 100)
                        .getLast()
                        .id();
        var store = store(invocation.lease());
        store.commitCompleted(
                "turn-result",
                observation,
                JsonNodeFactory.instance.objectNode().put("text", "answer"),
                () ->
                        store.save(
                                invocation.lease().key().userKey(),
                                invocation.lease().key().sessionKey(),
                                "agent_state",
                                state("answer")));
        return observation;
    }

    private AgentRunResultAcceptanceService acceptance(
            AgentScopeInvocation invocation, List<AgentOutputAcceptancePort> hooks) {
        return acceptance(invocation, hooks, Clock.systemUTC());
    }

    private AgentRunResultAcceptanceService acceptance(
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
