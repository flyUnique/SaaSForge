package io.saasforge.agent.adapter.agentscope.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.agentscope.core.message.AudioBlock;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.URLSource;
import io.agentscope.core.model.GenerateOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

class AgentScopeMediaFormatterTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void toolMediaIsNativeUserContentAfterAllToolResponses(boolean withOptions) {
        var image = new ImageBlock(new Base64Source("image/png", "AQID"));
        var audio = new AudioBlock(new Base64Source("audio/mpeg", "BAUG"));
        var formatter = new AgentScopeOpenAiFormatter();
        var messages = List.of(
                tool("image-call", List.of(TextBlock.builder().text("image context").build(), image)),
                tool("audio-call", List.of(audio)));
        var result = withOptions
                ? formatter.format(messages, GenerateOptions.builder().build())
                : formatter.format(messages);
        assertThat(result).extracting(value -> value.getRole()).containsExactly("tool", "tool", "user");
        assertThat(result.get(0).getToolCallId()).isEqualTo("image-call");
        assertThat(result.get(0).getContentAsString()).contains("image context").doesNotContain("AQID");
        assertThat(result.get(1).getToolCallId()).isEqualTo("audio-call");
        var parts = result.get(2).getContentAsList();
        assertThat(parts).extracting(value -> value.getType()).containsExactly("text", "image_url", "text", "input_audio");
        assertThat(parts.get(0).getText()).contains("image-call");
        assertThat(parts.get(1).getImageUrl().getUrl()).isEqualTo("data:image/png;base64,AQID");
        assertThat(parts.get(2).getText()).contains("audio-call");
        assertThat(parts.get(3).getInputAudio().getData()).isEqualTo("BAUG");
        assertThat(parts.get(3).getInputAudio().getFormat()).isEqualTo("mp3");
    }

    @Test
    void unresolvedMediaNeverBecomesExternalFetchOrTextPlaceholder() {
        for (var source : List.of(new URLSource("agent-skill://1/2/" + "a".repeat(64)),
                new URLSource("https://example.invalid/private"))) {
            assertThatThrownBy(() -> new AgentScopeOpenAiFormatter().format(List.of(
                    tool("call", List.of(new ImageBlock(source))))))
                    .hasMessageContaining("AGENT_MEDIA_SOURCE_INVALID");
            assertThatThrownBy(() -> new AgentScopeOpenAiFormatter().format(List.of(
                    tool("call", List.of(new AudioBlock(source))))))
                    .hasMessageContaining("AGENT_MEDIA_SOURCE_INVALID");
        }
    }

    @Test
    void unsupportedAudioMimeAndMissingMediaAreRejectedInsteadOfDefaultedOrDropped() {
        assertThatThrownBy(() -> new AgentScopeOpenAiFormatter().format(List.of(
                tool("call", List.of(new AudioBlock(new Base64Source("audio/ogg", "AQID")))))))
                .hasMessageContaining("AGENT_MEDIA_TYPE_UNSUPPORTED");
        assertThatThrownBy(() -> new AgentScopeOpenAiFormatter().format(List.of(
                tool("call", List.of(new ImageBlock(new Base64Source("image/png", "%%%")))))))
                .hasMessageContaining("AGENT_MEDIA_SOURCE_INVALID");
    }

    private static Msg tool(String id, List<io.agentscope.core.message.ContentBlock> output) {
        return Msg.builder().role(MsgRole.TOOL).content(ToolResultBlock.of(id, "load_skill", output)).build();
    }
}
