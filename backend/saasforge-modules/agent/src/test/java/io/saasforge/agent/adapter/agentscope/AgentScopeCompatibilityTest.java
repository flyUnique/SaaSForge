package io.saasforge.agent.adapter.agentscope;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.ObjectMapper;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.util.JsonUtils;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.filesystem.local.LocalFilesystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Characterizes the real SDK against SaaSForge's dependency-managed classpath. */
class AgentScopeCompatibilityTest {

    @TempDir
    Path workspace;

    @Test
    void restoredHarnessPreservesConversationThroughSdkJsonCodec() {
        ScriptedModel model = new ScriptedModel();
        AgentStateStore firstStore = new InMemoryAgentStateStore();
        RuntimeContext context = RuntimeContext.builder()
                .userId("11:21:SYS_USER:31").sessionId("41:51").build();

        try (HarnessAgent first = controlledHarness(model, firstStore, workspace)) {
            assertThat(first.call("first-marker", context).block(Duration.ofSeconds(10)))
                    .isNotNull().extracting(Msg::getTextContent).isEqualTo("probe-ok");
        }
        AgentState state = firstStore.get(context.getUserId(), context.getSessionId(),
                "agent_state", AgentState.class).orElseThrow();
        String persisted = JsonUtils.getJsonCodec().toJson(state);
        AgentState restored = JsonUtils.getJsonCodec().fromJson(persisted, AgentState.class);
        AgentStateStore secondStore = new InMemoryAgentStateStore();
        secondStore.save(context.getUserId(), context.getSessionId(), "agent_state", restored);

        try (HarnessAgent second = controlledHarness(model, secondStore, workspace)) {
            second.call("second-marker", context).block(Duration.ofSeconds(10));
        }

        assertThat(model.requests).hasSize(2);
        assertThat(model.requests.getLast().stream().map(Msg::getTextContent)
                .collect(Collectors.joining("\n")))
                .contains("first-marker", "probe-ok", "second-marker");
    }

    @Test
    void canonicalPayloadRestoresTwoLargeNativeTurnsWithoutRaisingInlinePayloadLimit() {
        new ApplicationContextRunner()
                .withConfiguration(
                        AutoConfigurations.of(
                                io.saasforge.agent.autoconfigure
                                        .AgentPayloadAutoConfiguration.class))
                .withBean(tools.jackson.databind.ObjectMapper.class, tools.jackson.databind.ObjectMapper::new)

                .run(
                        beans -> {
                            assertThat(beans).hasNotFailed();
                            var payloadCodec =
                                    beans.getBean(
                                            io.saasforge.agent.port.payload
                                                    .AgentPayloadCodec.class);
                            var codec =
                                    new io.saasforge.agent.adapter.agentscope.state
                                            .AgentScopeStateCodec(payloadCodec);
                            var key =
                                    new io.saasforge.agent.core.session.AgentSessionKey(
                                            new io.saasforge.agent.core.scope.AgentRuntimeScope(
                                                    11L, 21L),
                                            io.saasforge.security.PrincipalType.SYS_USER,
                                            31L,
                                            41L,
                                            51L);
                            var runtime =
                                    RuntimeContext.builder()
                                            .userId(key.userKey())
                                            .sessionId(key.sessionKey())
                                            .build();
                            var model = new ScriptedModel();
                            AgentState restored = null;
                            for (String marker : List.of("first-large-", "second-large-")) {
                                var store = new InMemoryAgentStateStore();
                                if (restored != null)
                                    store.save(
                                            key.userKey(),
                                            key.sessionKey(),
                                            "agent_state",
                                            restored);
                                try (var harness = controlledHarness(model, store, workspace)) {
                                    harness.call(marker + "x".repeat(35000), runtime)
                                            .block(Duration.ofSeconds(10));
                                }
                                var state =
                                        store.get(
                                                        key.userKey(),
                                                        key.sessionKey(),
                                                        "agent_state",
                                                        AgentState.class)
                                                .orElseThrow();
                                var stored = codec.encodeState(key, 61L, "agent_state", state);
                                restored =
                                        codec.decodeState(
                                                key,
                                                61L,
                                                "agent_state",
                                                stored,
                                                AgentState.class);
                            }
                            assertThat(restored.getContext()).hasSize(4);
                            assertThat(JsonUtils.getJsonCodec().toJson(restored))
                                    .contains("first-large-", "second-large-")
                                    .hasSizeGreaterThan(65536);
                            assertThat(model.requests).hasSize(2);
                            var workspaceValue =
                                    Map.<String, Object>of("content", "w".repeat(70000));
                            var storedWorkspace =
                                    codec.encodeWorkspace(
                                            key, 61L, "workspace", "history.txt", workspaceValue);
                            assertThat(
                                            codec.decodeWorkspace(
                                                    key,
                                                    61L,
                                                    "workspace",
                                                    "history.txt",
                                                    storedWorkspace))
                                    .isEqualTo(workspaceValue);
                            assertThatThrownBy(
                                            () ->
                                                    payloadCodec.encode(
                                                            io.saasforge.agent.core.payload
                                                                    .AgentPayloadContexts
                                                                    .messageContent(
                                                                            key.scope(), 71L),
                                                            new tools.jackson.databind.json.JsonMapper()
                                                                    .createObjectNode()
                                                                    .put(
                                                                            "text",
                                                                            "m".repeat(70000))))
                                    .isInstanceOf(
                                            io.saasforge.agent.core.payload
                                                    .AgentPayloadException.class);
                            assertThatThrownBy(
                                            () ->
                                                    codec.encodeWorkspace(
                                                            key,
                                                            61L,
                                                            "workspace",
                                                            "oversize.txt",
                                                            Map.of(
                                                                    "content",
                                                                    "w".repeat(1024 * 1024))))
                                    .isInstanceOf(
                                            io.saasforge.agent.core.payload
                                                    .AgentPayloadException.class);
                        });
    }

    @Test
    void explicitConfigurationPreventsWorkspacePromptAndBuiltinToolInjection() throws Exception {
        Files.writeString(workspace.resolve("AGENTS.md"), "host-agent-secret-marker");
        Files.writeString(workspace.resolve("MEMORY.md"), "host-memory-secret-marker");
        ScriptedModel model = new ScriptedModel();
        try (HarnessAgent harness = controlledHarness(model, new InMemoryAgentStateStore(), workspace)) {
            harness.call("hello", RuntimeContext.builder().userId("11:21:SYS_USER:31")
                    .sessionId("41:51").build()).block(Duration.ofSeconds(10));
            assertThat(harness.getDelegate().getToolkit().getToolSchemas())
                    .extracting(ToolSchema::getName).isEmpty();
        }
        assertThat(model.requests.getFirst().stream().map(Msg::getTextContent)
                .collect(Collectors.joining("\n")))
                .doesNotContain("host-agent-secret-marker", "host-memory-secret-marker");
    }

    @Test
    void harnessRunsAlongsideBootJacksonAutoConfiguration() {
        ScriptedModel model = new ScriptedModel();
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withBean(HarnessAgent.class,
                        () -> controlledHarness(model, new InMemoryAgentStateStore(), workspace))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ObjectMapper.class);
                    Msg response = context.getBean(HarnessAgent.class)
                            .call("boot-context", RuntimeContext.builder()
                                    .userId("11:21:SYS_USER:31").sessionId("41:51").build())
                            .block(Duration.ofSeconds(10));
                    assertThat(response).isNotNull();
                    assertThat(context.getBean(ObjectMapper.class).writeValueAsString(
                            Map.of("answer", response.getTextContent())))
                            .isEqualTo("{\"answer\":\"probe-ok\"}");
                });
    }

    @Test
    void sdkKeepsApprovedExecutorWithoutRegisteringItsImplicitWebTools() {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new ApprovedWebTool());
        try (HarnessAgent harness = new AgentScopeHarnessFactory().create(new AgentScopeHarnessConfiguration(
                "web-tool-probe", "Answer the user.", new ScriptedModel(), toolkit,
                new InMemoryAgentStateStore(), new LocalFilesystem(workspace), workspace, 4))) {
            Toolkit actual = harness.getDelegate().getToolkit();
            assertThat(actual.getToolNames()).containsExactly("web_fetch");
            assertThat(actual.getTool("web_fetch")).isSameAs(toolkit.getTool("web_fetch"));
        }
    }

    @Test
    void normalExecutionDoesNotWriteConversationTextToSdkTraceLogs() {
        Logger traceLogger = (Logger) LoggerFactory.getLogger(
                "io.agentscope.harness.agent.middleware.AgentTraceMiddleware");
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        traceLogger.addAppender(events);
        try (HarnessAgent harness = controlledHarness(new ScriptedModel(), new InMemoryAgentStateStore(), workspace)) {
            harness.call("secret-input-marker", RuntimeContext.builder().userId("11:21:SYS_USER:31")
                    .sessionId("41:51").build()).block(Duration.ofSeconds(10));
            assertThat(events.list).extracting(ILoggingEvent::getFormattedMessage)
                    .noneMatch(message -> message.contains("probe-ok") || message.contains("secret-input-marker"));
        } finally {
            traceLogger.detachAppender(events);
            events.stop();
        }
    }

    public static final class ApprovedWebTool {
        @Tool(name = "web_fetch", description = "Only the approved web gateway")
        public String execute() {
            return "approved-response";
        }
    }

    private static HarnessAgent controlledHarness(Model model, AgentStateStore stateStore, Path workspace) {
        return new AgentScopeHarnessFactory().create(new AgentScopeHarnessConfiguration(
                "saasforge-compatibility-probe", "Answer the user.", model, new Toolkit(),
                stateStore, new LocalFilesystem(workspace), workspace, 4));
    }

    private static final class ScriptedModel implements Model {

        private final List<List<Msg>> requests = new CopyOnWriteArrayList<>();

        @Override
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            requests.add(List.copyOf(messages));
            return Flux.just(new ChatResponse("probe-response-" + requests.size(),
                    List.of(TextBlock.builder().text("probe-ok").build()), null, Map.of(), "stop"));
        }

        @Override
        public String getModelName() {
            return "controlled-probe";
        }
    }
}
