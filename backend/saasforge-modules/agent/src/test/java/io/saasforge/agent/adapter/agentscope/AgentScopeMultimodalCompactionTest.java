package io.saasforge.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.AudioBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ThinkingBlock;
import io.agentscope.core.message.URLSource;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.util.JsonUtils;
import io.agentscope.harness.agent.filesystem.local.LocalFilesystem;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.publisher.Flux;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

class AgentScopeMultimodalCompactionTest {
    @TempDir Path workspace;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reopenedMediaHistoryReachesSummaryAsNativeReferencesWithoutDuplicateAttachments(
            boolean withThinking) throws Exception {
        var requests = new ArrayList<List<Msg>>();
        Model model = new Model() {
            public String getModelName() { return "fixture"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                requests.add(List.copyOf(messages));
                var text = TextBlock.builder().text("DECISION-42").build();
                if (withThinking && messages.getFirst().getTextContent().contains("Context Extraction Assistant")) {
                    return Flux.just(ChatResponse.builder().content(List.of(
                            ThinkingBlock.builder().thinking("private-summary-reasoning").build(), text)).build());
                }
                return Flux.just(ChatResponse.builder().content(List.of(text)).build());
            }
        };
        var originalStore = new InMemoryAgentStateStore();
        var runtime = RuntimeContext.builder().userId("user").sessionId("session").build();
        String imageRef = "agent-skill://71/81/" + "a".repeat(64);
        String audioRef = "agent-skill://71/81/" + "b".repeat(64);
        var media = Msg.builder().id("user-media").role(MsgRole.USER).content(List.of(
                TextBlock.builder().text("Remember the user image and the skill audio. "
                        + "Background detail. ".repeat(40)).build(),
                new ImageBlock(new URLSource(imageRef)))).build();
        var toolUse = Msg.builder().role(MsgRole.ASSISTANT).content(
                io.agentscope.core.message.ToolUseBlock.builder().id("skill-call").name("load_skill")
                        .input(java.util.Map.of()).build()).build();
        var toolResult = Msg.builder().id("skill-result").role(MsgRole.TOOL).content(
                io.agentscope.core.message.ToolResultBlock.of("skill-call", "load_skill", List.of(
                        TextBlock.builder().text("Skill audio context.").build(),
                        new ImageBlock(new URLSource(imageRef)), new AudioBlock(new URLSource(audioRef))))).build();
        var firstConfig = config(model, originalStore);
        try (var harness = new AgentScopeHarnessFactory().create(firstConfig)) {
            harness.call(List.of(media, toolUse, toolResult), runtime).block(Duration.ofSeconds(10));
        }
        var state = originalStore.get("user", "session", "agent_state", AgentState.class).orElseThrow();
        String persisted = JsonUtils.getJsonCodec().toJson(state);
        assertThat(persisted).contains(imageRef, audioRef).doesNotContain("base64");
        var reopenedStore = new InMemoryAgentStateStore();
        reopenedStore.save("user", "session", "agent_state", JsonUtils.getJsonCodec().fromJson(persisted, AgentState.class));
        try (var harness = new AgentScopeHarnessFactory().create(config(model, reopenedStore))) {
            harness.call("Continue after reopening.", runtime).block(Duration.ofSeconds(10));
        }
        var summary = requests.stream().filter(messages -> messages.getFirst().getTextContent()
                .contains("Context Extraction Assistant")).findFirst().orElseThrow();
        var blocks = summary.stream().flatMap(message -> message.getContent().stream()).toList();
        assertThat(blocks.stream().filter(ImageBlock.class::isInstance).toList()).hasSize(1);
        assertThat(blocks.stream().filter(AudioBlock.class::isInstance).toList()).hasSize(1);
        assertThat(JsonUtils.getJsonCodec().toJson(summary)).contains(imageRef, audioRef).doesNotContain("base64");
        var mediaContext = summary.getLast().getContent();
        assertThat(mediaContext.get(1)).isInstanceOf(TextBlock.class);
        assertThat(((TextBlock) mediaContext.get(1)).getText())
                .contains("messageId=user-media", "toolCallId=none", "reference=" + imageRef)
                .doesNotContain("skill-result");
        assertThat(mediaContext.get(2)).isInstanceOf(ImageBlock.class);
        assertThat(((TextBlock) mediaContext.get(3)).getText())
                .contains("messageId=skill-result", "toolCallId=skill-call", "reference=" + audioRef);
        assertThat(mediaContext.get(4)).isInstanceOf(AudioBlock.class);
        var updated = reopenedStore.get("user", "session", "agent_state", AgentState.class).orElseThrow();
        assertThat(JsonUtils.getJsonCodec().toJson(updated)).contains("__compaction_summary__", "DECISION-42")
                .doesNotContain("private-summary-reasoning");
        try (var files = Files.walk(workspace)) { assertThat(files.filter(Files::isRegularFile).toList()).isEmpty(); }
    }

    private AgentScopeHarnessConfiguration config(Model model, InMemoryAgentStateStore store) {
        return new AgentScopeHarnessConfiguration("test", "Keep decisions.", model, new Toolkit(), store,
                new LocalFilesystem(workspace), workspace, 10, 5, 1);
    }
}
