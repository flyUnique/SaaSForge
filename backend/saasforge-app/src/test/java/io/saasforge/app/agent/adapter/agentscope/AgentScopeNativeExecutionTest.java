package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentRunResultRepository;
import io.saasforge.agent.port.context.AgentOutputAcceptancePort;
import io.saasforge.agent.port.execution.AgentExecutionResult;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;

import org.junit.jupiter.api.Test;

import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

class AgentScopeNativeExecutionTest extends AgentScopeHostFixture {
    @Test
    void completedNativeStateSurvivesFailedAcceptanceAndRedeliveryNeverCallsTheModelAgain() {
        var original = invocation(5);
        ready(original);
        var calls = new AtomicInteger();
        var fail = new java.util.concurrent.atomic.AtomicBoolean(true);
        var hooks =
                List.<AgentOutputAcceptancePort>of(
                        output -> {
                            if (fail.getAndSet(false))
                                throw new org.springframework.dao
                                        .TransientDataAccessResourceException(
                                        "simulated-commit-failure");
                        });
        var first = adapter(original, answering(calls), hooks).execute(command(original, 1));
        assertThat(first).isInstanceOf(AgentExecutionResult.RetryableFailure.class);
        assertThat(calls).hasValue(1);
        assertThat(
                        new MybatisAgentRunResultRepository(resultMapper)
                                .findByRunId(original.run().scope(), original.run().id()))
                .isEmpty();
        var second = adapter(original, answering(calls), List.of()).execute(command(original, 2));
        assertThat(second).isInstanceOf(AgentExecutionResult.Completed.class);
        var accepted =
                new MybatisAgentRunResultRepository(resultMapper)
                        .findByRunId(original.run().scope(), original.run().id())
                        .orElseThrow();
        assertThat(adapter(original, answering(calls), List.of()).execute(command(original, 3)))
                .isEqualTo(second);
        assertThat(calls).hasValue(1);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_message where run_id=? and"
                                        + " role='ASSISTANT'",
                                Integer.class,
                                original.run().id()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_run_event where run_id=? and"
                                        + " event_type='RUN_SUCCEEDED'",
                                Integer.class,
                                original.run().id()))
                .isEqualTo(1);
        assertThat(
                        messages.findById(original.run().scope(), accepted.finalMessageId())
                                .orElseThrow()
                                .createdById())
                .isNull();
    }

    @Test
    void releaseOutageCannotReplaceAnAlreadyCommittedCanonicalOutcome() {
        var original = invocation(5);
        ready(original);
        var calls = new AtomicInteger();
        var runtime = adapter(original, answering(calls), List.of());
        var failingRelease = org.mockito.Mockito.spy(leases);
        org.mockito.Mockito.doThrow(
                        new org.springframework.dao.TransientDataAccessResourceException(
                                "release outage"))
                .when(failingRelease)
                .release(org.mockito.ArgumentMatchers.any());
        org.springframework.test.util.ReflectionTestUtils.setField(
                runtime, "leases", failingRelease);
        assertThat(runtime.execute(command(original, 1)))
                .isInstanceOf(AgentExecutionResult.Completed.class);
        assertThat(calls).hasValue(1);
        assertThat(
                        new MybatisAgentRunResultRepository(resultMapper)
                                .findByRunId(original.run().scope(), original.run().id()))
                .isPresent();
    }

    @Test
    void partialStateWithoutCompletionOrSuspensionIsNeverReplayed() {
        var original = invocation(5);
        ready(original);
        var host = host(original);
        var running = host.start(host.admit(command(original, 1)).invocation());
        store(running.lease())
                .save(
                        running.lease().key().userKey(),
                        running.lease().key().sessionKey(),
                        "agent_state",
                        state("partial"));
        leases.release(running.lease());
        var calls = new AtomicInteger();
        var result = adapter(original, answering(calls), List.of()).execute(command(original, 2));
        assertThat(result)
                .isEqualTo(
                        new AgentExecutionResult.PermanentFailure(
                                original.run().id(), "AGENT_RUNTIME_OUTCOME_UNKNOWN"));
        assertThat(calls).hasValue(0);
        assertThat(leases.isExecutionBlocked(running.lease().key())).isTrue();
    }

    @Test
    void silentNativeSubscriptionStopsOnDurableCancellationFromAnotherHost() throws Exception {
        var original = invocation(5);
        ready(original);
        var entered = new java.util.concurrent.CountDownLatch(1);
        Model raw =
                new Model() {
                    public String getModelName() {
                        return "silent";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> m, List<ToolSchema> t, GenerateOptions o) {
                        entered.countDown();
                        return Flux.never();
                    }
                };
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var result =
                    executor.submit(
                            () -> adapter(original, raw, List.of()).execute(command(original, 1)));
            assertThat(entered.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            host(original)
                    .cancel(original.run().scope(), original.run().id(), "AGENT_RUN_CANCELLED");
            assertThat(result.get(5, java.util.concurrent.TimeUnit.SECONDS))
                    .isInstanceOf(AgentExecutionResult.Cancelled.class);
        }
        assertThat(
                        new MybatisAgentRunResultRepository(resultMapper)
                                .findByRunId(original.run().scope(), original.run().id()))
                .isEmpty();
    }

    @Test
    void finalSchemaAppliesOnlyToPrimaryModelCallsAndCannotBeMutatedByTheCaller() {
        var original = invocation(5);
        ready(original);
        var running = host(original).start(host(original).admit(command(original, 1)).invocation());
        var formats = new java.util.ArrayList<io.agentscope.core.formatter.ResponseFormat>();
        Model raw =
                new Model() {
                    public String getModelName() {
                        return "schema";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> m, List<ToolSchema> t, GenerateOptions o) {
                        formats.add(o.getResponseFormat());
                        return Flux.just(
                                new ChatResponse(
                                        "schema",
                                        List.of(TextBlock.builder().text("{} ").build()),
                                        new io.agentscope.core.model.ChatUsage(1, 1, 0),
                                        Map.of(),
                                        "stop"));
                    }
                };
        var schema = JsonNodeFactory.instance.objectNode().put("type", "string");
        var model = governed(running, raw).withFinalSchema(schema);
        schema.put("type", "array");
        model.stream(
                        List.of(
                                Msg.builder()
                                        .role(io.agentscope.core.message.MsgRole.USER)
                                        .textContent("test")
                                        .build()),
                        List.of(),
                        null)
                .collectList()
                .block(Duration.ofSeconds(10));
        model
                .withPurpose(
                        io.saasforge.agent.adapter.agentscope.model.AgentScopeModelPurpose
                                .COMPACTION)
                .stream(
                        List.of(
                                Msg.builder()
                                        .role(io.agentscope.core.message.MsgRole.USER)
                                        .textContent("summarize")
                                        .build()),
                        List.of(),
                        null)
                .collectList()
                .block(Duration.ofSeconds(10));
        assertThat(formats.getFirst()).isNotNull();
        assertThat(formats.getFirst().getJsonSchema().getSchema()).containsEntry("type", "object");
        assertThat(formats.getFirst().getJsonSchema().getSchema())
                .containsEntry("additionalProperties", false);
        assertThat(formats.getFirst().getJsonSchema().getSchema())
                .containsEntry("required", List.of("output"));
        var transport =
                new tools.jackson.databind.json.JsonMapper()
                        .valueToTree(formats.getFirst().getJsonSchema().getSchema());
        assertThat(transport.path("properties").path("output").path("type").asText())
                .isEqualTo("string");
        assertThat(formats.getFirst().getJsonSchema().getStrict()).isFalse();
        assertThat(formats.getLast()).isNull();
        leases.release(running.lease());
    }

    @Test
    void silentNativeSubscriptionStopsWhenTheDurableDeadlineExpires() throws Exception {
        var original = invocation(5);
        ready(original);
        var entered = new java.util.concurrent.CountDownLatch(1);
        Model raw =
                new Model() {
                    public String getModelName() {
                        return "silent";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> m, List<ToolSchema> t, GenerateOptions o) {
                        entered.countDown();
                        return Flux.never();
                    }
                };
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var result =
                    executor.submit(
                            () -> adapter(original, raw, List.of()).execute(command(original, 1)));
            assertThat(entered.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            jdbc.update(
                    "update agent_run set deadline_at=clock_timestamp() where id=?",
                    original.run().id());
            assertThat(result.get(5, java.util.concurrent.TimeUnit.SECONDS))
                    .isInstanceOf(AgentExecutionResult.Expired.class);
        }
        assertThat(
                        new MybatisAgentRunResultRepository(resultMapper)
                                .findByRunId(original.run().scope(), original.run().id()))
                .isEmpty();
    }

    @Test
    void cancellationDuringBlockingContextPreparationDoesNotWaitForTheNetworkCall()
            throws Exception {
        var original = invocation(5);
        ready(original);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var runtime =
                adapter(
                        original,
                        (invocation, firstExecution) -> {
                            entered.countDown();
                            try {
                                release.await();
                            } catch (InterruptedException cancelled) {
                                Thread.currentThread().interrupt();
                            }
                            throw new io.saasforge.agent.application.runtime
                                    .AgentRuntimePolicyException("AGENT_INPUT_STOPPED");
                        });
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var execution = executor.submit(() -> runtime.execute(command(original, 1)));
            try {
                assertThat(entered.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                host(original)
                        .cancel(original.run().scope(), original.run().id(), "AGENT_RUN_CANCELLED");
                assertThat(execution.get(3, java.util.concurrent.TimeUnit.SECONDS))
                        .isInstanceOf(AgentExecutionResult.Cancelled.class);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void unavailableNativeModelProfilePreservesItsPublicSafeCodeWithoutAnImplicitFallback() {
        var original = invocation(5);
        ready(original);
        var runtime =
                adapter(
                        original,
                        (invocation, firstExecution) -> {
                            throw new io.saasforge.error.ApplicationException(
                                    io.saasforge.error.ErrorType.BUSINESS,
                                    "AGENT_MODEL_PROFILE_UNSUPPORTED",
                                    "AGENT_MODEL_PROFILE_UNSUPPORTED");
                        });
        assertThat(runtime.execute(command(original, 1)))
                .isEqualTo(
                        new AgentExecutionResult.PermanentFailure(
                                original.run().id(), "AGENT_MODEL_PROFILE_UNSUPPORTED"));
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from ai_invocation where biz_id=?",
                                Integer.class,
                                original.run().id().toString()))
                .isZero();
    }

    private Model answering(AtomicInteger calls) {
        return new Model() {
            public String getModelName() {
                return "native-host";
            }

            public Flux<ChatResponse> stream(List<Msg> m, List<ToolSchema> t, GenerateOptions o) {
                calls.incrementAndGet();
                return Flux.just(
                        new ChatResponse(
                                "answer",
                                List.of(TextBlock.builder().text("durable-answer").build()),
                                null,
                                Map.of(),
                                "stop"));
            }
        };
    }
}
