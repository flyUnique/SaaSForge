package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration;
import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import reactor.core.publisher.Flux;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

class AgentScopeTurnCommitTest extends AgentScopePersistenceFixture {
    @TempDir Path directory;

    @Test
    void actualHarnessCompletionSurvivesRebuildWithoutAnotherModelCallAndRejectsLaterWrites() {
        var lease = session();
        var store = store(lease);
        var calls = new AtomicInteger();
        Model model =
                new Model() {
                    public String getModelName() {
                        return "completion-fixture";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                        calls.incrementAndGet();
                        return Flux.just(
                                new ChatResponse(
                                        "one",
                                        List.of(TextBlock.builder().text("durable-answer").build()),
                                        null,
                                        Map.of(),
                                        "stop"));
                    }
                };
        var context =
                RuntimeContext.builder()
                        .userId(lease.key().userKey())
                        .sessionId(lease.key().sessionKey())
                        .build();
        var output = JsonNodeFactory.instance.objectNode().put("text", "durable-answer");
        try (var harness =
                new AgentScopeHarnessFactory()
                        .create(
                                new AgentScopeHarnessConfiguration(
                                        "commit",
                                        "Answer",
                                        model,
                                        new Toolkit(),
                                        store,
                                        new RemoteFilesystem(
                                                workspace(lease), List.of("workspace")),
                                        directory,
                                        4))) {
            assertThat(
                            harness.call("input", context)
                                    .block(Duration.ofSeconds(10))
                                    .getTextContent())
                    .isEqualTo("durable-answer");
            var complete =
                    store.commitCompleted(
                            "turn-one",
                            99L,
                            output,
                            () -> harness.getDelegate().saveAgentState(context));
            assertThat(complete.finalContent()).isEqualTo(output);
            assertThatThrownBy(
                            () ->
                                    store.save(
                                            lease.key().userKey(),
                                            lease.key().sessionKey(),
                                            "agent_state",
                                            state("late")))
                    .hasMessageContaining("TURN_SEALED");
        }
        leases.release(lease);
        var replacement =
                leases.claim(lease.key(), lease.runId(), lease.asyncJobId(), TTL).orElseThrow();
        var restored = store(replacement).completed().orElseThrow();
        assertThat(restored.turnId()).isEqualTo("turn-one");
        assertThat(restored.fence()).isEqualTo(lease.fence());
        assertThat(restored.finalContent()).isEqualTo(output);
        output.put("text", "mutated");
        assertThat(restored.finalContent().path("text").asText()).isEqualTo("durable-answer");
        assertThat(calls).hasValue(1);
        jdbc.update(
                "update agent_scope_session_state set revision=revision+1 where session_id=? and"
                        + " state_key='agent_state'",
                lease.sessionId());
        assertThatThrownBy(() -> store(replacement).completed())
                .hasMessageContaining("TURN_STATE_MISMATCH");
    }

    @Test
    void suspendedTurnRestoresItsExactPendingToolIdsAndRejectsPartialResumeState() {
        var lease = session();
        var store = store(lease);
        var nativeState =
                AgentState.builder()
                        .context(
                                List.of(
                                        Msg.builder()
                                                .role(io.agentscope.core.message.MsgRole.ASSISTANT)
                                                .content(
                                                        io.agentscope.core.message.ToolUseBlock
                                                                .builder()
                                                                .id("pending-a")
                                                                .name("cap_a")
                                                                .input(Map.of("value", "frozen"))
                                                                .content("{\"value\":\"frozen\"}")
                                                                .build(),
                                                        io.agentscope.core.message.ToolUseBlock
                                                                .builder()
                                                                .id("pending-b")
                                                                .name("cap_b")
                                                                .input(Map.of())
                                                                .content("{}")
                                                                .build())
                                                .build()))
                        .build();
        var saved =
                store.commitSuspended(
                        99L,
                        java.util.Set.of("pending-a", "pending-b"),
                        () ->
                                store.save(
                                        lease.key().userKey(),
                                        lease.key().sessionKey(),
                                        "agent_state",
                                        nativeState));
        leases.release(lease);
        var replacement =
                leases.claim(lease.key(), lease.runId(), lease.asyncJobId(), TTL).orElseThrow();
        var restored = store(replacement).suspended().orElseThrow();
        assertThat(restored).isEqualTo(saved);
        assertThat(restored.pendingToolIds()).containsExactlyInAnyOrder("pending-a", "pending-b");
        assertThat(restored.modelObservationId()).isEqualTo(99L);
        assertThat(store(replacement).completed()).isEmpty();
        store(replacement)
                .save(
                        replacement.key().userKey(),
                        replacement.key().sessionKey(),
                        "agent_state",
                        state("partially-resumed"));
        assertThatThrownBy(() -> store(replacement).suspended())
                .hasMessageContaining("AGENT_TURN_STATE_MISMATCH");
    }

    @Test
    void writeAlreadyQueuedBehindTheCommitCannotOverwriteSealedState() throws Exception {
        var lease = session();
        var admitted = new java.util.concurrent.CountDownLatch(1);
        var writer = new java.util.concurrent.atomic.AtomicReference<Thread>();
        var store =
                new io.saasforge.agent.adapter.agentscope.state.ScopedAgentStateStore(
                        lease,
                        states,
                        new io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec(
                                payloadCodec),
                        leases,
                        options(),
                        () -> {
                            if (Thread.currentThread() == writer.get()) admitted.countDown();
                        });
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        var pending =
                new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<?>>();
        try {
            store.commitCompleted(
                    "concurrent",
                    99L,
                    JsonNodeFactory.instance.objectNode().put("text", "accepted"),
                    () -> {
                        store.save(
                                lease.key().userKey(),
                                lease.key().sessionKey(),
                                "agent_state",
                                state("accepted"));
                        pending.set(
                                executor.submit(
                                        () -> {
                                            writer.set(Thread.currentThread());
                                            store.save(
                                                    lease.key().userKey(),
                                                    lease.key().sessionKey(),
                                                    "agent_state",
                                                    state("late-overwrite"));
                                        }));
                        try {
                            assertThat(admitted.await(5, java.util.concurrent.TimeUnit.SECONDS))
                                    .isTrue();
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(ex);
                        }
                    });
            assertThatThrownBy(() -> pending.get().get(5, java.util.concurrent.TimeUnit.SECONDS))
                    .hasRootCauseMessage("AGENT_SCOPE_TURN_SEALED");
            assertThat(store(lease).completed()).isPresent();
            assertThat(
                            text(
                                    store(lease)
                                            .get(
                                                    lease.key().userKey(),
                                                    lease.key().sessionKey(),
                                                    "agent_state",
                                                    AgentState.class)
                                            .orElseThrow()))
                    .isEqualTo("accepted");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void unchangedPriorStateIsNotEvidenceThatThisTurnWasSaved() {
        var lease = session();
        var store = store(lease);
        store.save(
                lease.key().userKey(), lease.key().sessionKey(), "agent_state", state("old-turn"));
        assertThatThrownBy(
                        () ->
                                store.commitCompleted(
                                        "empty-save",
                                        99L,
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("text", "not-saved"),
                                        () -> {}))
                .hasMessageContaining("AGENT_TURN_STATE_NOT_SAVED");
        assertThat(store(lease).completed()).isEmpty();
    }

    @Test
    void failedManifestBatchRollsBackEverySdkKeyAndCannotBeRecoveredAsCompleted() {
        var lease = session();
        var store = store(lease);
        String user = lease.key().userKey(), session = lease.key().sessionKey();
        store.save(user, session, "agent_state", state("before"));
        long before = store.getVersioned(user, session, "agent_state", AgentState.class).version();
        assertThatThrownBy(
                        () ->
                                store.commitCompleted(
                                        "turn-failed",
                                        99L,
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("text", "uncommitted"),
                                        () -> {
                                            store.save(
                                                    user, session, "agent_state", state("after"));
                                            store.save(
                                                    user, session, "extra_state", state("partial"));
                                            throw new IllegalStateException("fixture-save-failure");
                                        }))
                .hasMessageContaining("fixture-save-failure");
        var rebuilt = store(lease);
        assertThat(rebuilt.getVersioned(user, session, "agent_state", AgentState.class).version())
                .isEqualTo(before);
        assertThat(text(rebuilt.get(user, session, "agent_state", AgentState.class).orElseThrow()))
                .isEqualTo("before");
        assertThat(rebuilt.get(user, session, "extra_state", AgentState.class)).isEmpty();
        assertThat(rebuilt.completed()).isEmpty();
    }
}
