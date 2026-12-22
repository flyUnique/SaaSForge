package io.saasforge.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.agent.adapter.agentscope.stream.AgentScopeEventProjector;
import io.saasforge.agent.core.run.AgentOutputEvent;

import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.message.GenerateReason;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ThinkingBlock;
import io.agentscope.core.message.ToolUseBlock;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class AgentScopeEventProjectionTest {
    @Test
    void publishesOnlyTerminalDisplayTextAndDoesNotClaimCanonicalCompletion() {
        List<AgentOutputEvent> published = new ArrayList<>();
        var projector = new AgentScopeEventProjector(11L, () -> {}, published::add);
        projector.accept(new ThinkingBlockDeltaEvent("reply", "t", "thinking-marker"), 22L, "33:1");
        projector.accept(
                new TextBlockDeltaEvent("reply", "t", "ordinary-intermediate-marker"), 22L, "33:1");
        var pending =
                Msg.builder()
                        .role(MsgRole.ASSISTANT)
                        .generateReason(GenerateReason.TOOL_SUSPENDED)
                        .content(
                                List.of(
                                        ToolUseBlock.builder()
                                                .id("call")
                                                .name("tool")
                                                .input(Map.of("secret", "tool-secret-argument"))
                                                .build(),
                                        TextBlock.builder().text("intermediate-marker").build()))
                        .build();
        projector.accept(new AgentResultEvent(pending), 22L, "33:1");
        var finalAnswer =
                new AgentResultEvent(
                        Msg.builder()
                                .role(MsgRole.ASSISTANT)
                                .generateReason(GenerateReason.MODEL_STOP)
                                .content(
                                        List.of(
                                                ThinkingBlock.builder()
                                                        .thinking("thinking-marker")
                                                        .build(),
                                                TextBlock.builder()
                                                        .text("final-answer-marker")
                                                        .build()))
                                .build());
        projector.accept(finalAnswer, 24L, "35:1");
        projector.accept(finalAnswer, 24L, "35:1");
        assertThat(published).hasSize(1);
        assertThat(published.getFirst())
                .isEqualTo(
                        new AgentOutputEvent(
                                11L,
                                24L,
                                "35:1",
                                1,
                                AgentOutputEvent.Kind.ANSWER_DELTA,
                                "final-answer-marker"));
    }

    @Test
    void rechecksSourcesBeforePublishingAndIgnoresNestedAgents() {
        List<AgentOutputEvent> published = new ArrayList<>();
        var projector =
                new AgentScopeEventProjector(
                        11L,
                        () -> {
                            throw new SecurityException("revoked");
                        },
                        published::add);
        var event =
                new AgentResultEvent(
                        Msg.builder()
                                .role(MsgRole.ASSISTANT)
                                .generateReason(GenerateReason.MODEL_STOP)
                                .content(
                                        List.of(
                                                TextBlock.builder()
                                                        .text("private-source-marker")
                                                        .build()))
                                .build());
        assertThatThrownBy(() -> projector.accept(event, 22L, "33:1")).hasMessage("revoked");
        projector.accept(event.withSource("other-agent"), 22L, "33:1");
        assertThat(published).isEmpty();
    }
}
