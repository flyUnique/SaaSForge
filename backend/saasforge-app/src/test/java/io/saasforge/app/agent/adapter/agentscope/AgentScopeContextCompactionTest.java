package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration;
import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.util.JsonUtils;
import io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.publisher.Flux;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

class AgentScopeContextCompactionTest extends AgentScopeRuntimeFixture {
    @TempDir Path hostWorkspace;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void longHistoryCompactsBeforeAdmissionLimitAndSurvivesReopening(boolean chinese) throws Exception {
        var invocation = invocation(10);
        var requests = new ArrayList<List<Msg>>();
        var model = governed(invocation, recordingModel(requests));
        var lease = invocation.lease();
        var config = new AgentScopeHarnessConfiguration(
                "test", "Keep project decisions.", model, new Toolkit(), store(lease),
                new RemoteFilesystem(workspace(lease), List.of("workspace")), hostWorkspace, 10);
        var runtime = RuntimeContext.builder()
                .userId(lease.key().userKey()).sessionId(lease.key().sessionKey()).build();
        String padding = chinese ? "测".repeat(5500) : "a".repeat(16500);
        for (int turn = 0; turn < 4; turn++) {
            // Recreate the Harness on every turn, as separate IM dispatches do.
            try (var harness = new AgentScopeHarnessFactory().create(config)) {
                harness.call("turn-" + turn + ": " + padding, runtime).block(Duration.ofSeconds(15));
            }
        }
        assertThat(count("ai_invocation", invocation,
                "result_summary_payload::jsonb->>'purpose'='COMPACTION'")).isGreaterThanOrEqualTo(1);
        assertThat(count("ai_invocation", invocation,
                "result_summary_payload::jsonb->>'purpose'='PRIMARY'")).isEqualTo(4);
        String last = JsonUtils.getJsonCodec().toJson(requests.getLast());
        assertThat(last).contains("PROJECT-42", "turn-3").doesNotContain("turn-0");
        try (var files = Files.walk(hostWorkspace)) {
            assertThat(files.filter(Files::isRegularFile).toList()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedOrEmptySummaryNeverReplacesPersistedHistory(boolean empty) {
        var invocation = invocation(10);
        Model delegate = new Model() {
            public String getModelName() { return "fixture-model"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                if (messages.getFirst().getTextContent().contains("Context Extraction Assistant")) {
                    return empty ? Flux.empty() : Flux.error(new IllegalStateException("fixture outage"));
                }
                return recordingModel(new ArrayList<>()).stream(messages, tools, options);
            }
        };
        var model = governed(invocation, delegate);
        var lease = invocation.lease();
        var stateStore = store(lease);
        var config = new AgentScopeHarnessConfiguration("test", "Keep decisions.", model,
                new Toolkit(), stateStore, new RemoteFilesystem(workspace(lease), List.of("workspace")),
                hostWorkspace, 10, 3, 1);
        var runtime = RuntimeContext.builder().userId(lease.key().userKey())
                .sessionId(lease.key().sessionKey()).build();
        try (var harness = new AgentScopeHarnessFactory().create(config)) {
            harness.call("Decision ORIGINAL-DECISION", runtime).block(Duration.ofSeconds(15));
            assertThatThrownBy(() -> harness.call("second message", runtime)
                    .block(Duration.ofSeconds(15))).hasMessage(empty ? "AGENT_COMPACTION_EMPTY" : "AGENT_MODEL_PROVIDER_FAILURE");
        }
        var state = store(lease).get(lease.key().userKey(), lease.key().sessionKey(), "agent_state",
                io.agentscope.core.state.AgentState.class).orElseThrow();
        assertThat(JsonUtils.getJsonCodec().toJson(state))
                .contains("ORIGINAL-DECISION", "second message")
                .doesNotContain("__compaction_summary__", "Summarization failed", "Summary unavailable");
        assertThat(count("ai_invocation", invocation,
                "result_summary_payload::jsonb->>'purpose'='PRIMARY'")).isEqualTo(1);
    }

    @Test
    void singleOversizedMessageIsRejectedWithoutDispatchingOrDroppingIt() {
        var invocation = invocation(4);
        var requests = new ArrayList<List<Msg>>();
        var model = governed(invocation, recordingModel(requests));
        var lease = invocation.lease();
        var config = new AgentScopeHarnessConfiguration(
                "test", "Answer.", model, new Toolkit(), store(lease),
                new RemoteFilesystem(workspace(lease), List.of("workspace")), hostWorkspace, 4);
        var runtime = RuntimeContext.builder()
                .userId(lease.key().userKey()).sessionId(lease.key().sessionKey()).build();
        try (var harness = new AgentScopeHarnessFactory().create(config)) {
            assertThatThrownBy(() -> harness.call("测".repeat(22000), runtime)
                    .block(Duration.ofSeconds(15))).hasMessageContaining("AGENT_CONTEXT_LIMIT_EXCEEDED");
        }
        assertThat(requests).isEmpty();
        assertThat(count("ai_invocation", invocation, "1=1")).isZero();
    }

    private static Model recordingModel(List<List<Msg>> requests) {
        return new Model() {
            public String getModelName() { return "fixture-model"; }

            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                requests.add(List.copyOf(messages));
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("项目决定：PROJECT-42").build()))
                        .usage(new ChatUsage(7, 4, 0)).build());
            }
        };
    }
}
