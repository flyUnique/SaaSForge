package io.saasforge.agent.adapter.agentscope.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.session.AgentSessionLease;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiModelProfile;
import io.agentscope.core.message.AudioBlock;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.URLSource;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

class AgentScopeModelMediaTest {
    private static final String REFERENCE = "agent-skill://71/81/" + "a".repeat(64);
    private static final AiModelProfile MULTIMODAL = new AiModelProfile("p", "provider", "model", 64000, 4096,
            Set.of(AiInputModality.TEXT, AiInputModality.IMAGE, AiInputModality.AUDIO), 4096, 8192);

    @Test
    void defaultProfileRejectsMediaAndExplicitProfileAccountsEachOccurrence() {
        var messages = List.of(tool(new ImageBlock(new URLSource(REFERENCE)),
                new ImageBlock(new URLSource(REFERENCE)), new AudioBlock(new URLSource(REFERENCE))));
        assertThatThrownBy(() -> AgentScopeModelMedia.tokenReserve(messages,
                new AiModelProfile("p", "provider", "model", 64000, 4096), 71L))
                .hasMessageContaining("AGENT_MODEL_INPUT_MODALITY_UNSUPPORTED");
        assertThat(AgentScopeModelMedia.tokenReserve(messages, MULTIMODAL, 71L)).isEqualTo(16384);
    }

    @Test
    void hydrationLeavesOriginalReferencesUntouchedAndRunsResolverOnEveryDispatch() {
        var original = List.of(tool(new ImageBlock(new URLSource(REFERENCE))));
        var calls = new AtomicInteger();
        var data = new Base64Source("image/png", Base64.getEncoder().encodeToString(new byte[200_000]));
        for (int i = 0; i < 2; i++) {
            var dispatch = AgentScopeModelMedia.resolve(original, 71L, reference -> {
                assertThat(reference).isEqualTo(REFERENCE);
                calls.incrementAndGet();
                return data;
            });
            var result = (ToolResultBlock) dispatch.getFirst().getFirstContentBlock();
            assertThat(((ImageBlock) result.getOutput().getFirst()).getSource()).isSameAs(data);
        }
        assertThat(calls.get()).isEqualTo(2);
        var originalResult = (ToolResultBlock) original.getFirst().getFirstContentBlock();
        assertThat(((ImageBlock) originalResult.getOutput().getFirst()).getSource()).isInstanceOf(URLSource.class);
        assertThat(AgentScopeModelMedia.tokenReserve(original, MULTIMODAL, 71L)).isEqualTo(4096);
    }

    @Test
    void originalUserAttachmentUsesTheSameSessionFenceAndReferenceOnlyHistory() {
        String reference = "agent-input://71/82/93";
        var original = Msg.builder().role(MsgRole.USER).content(new ImageBlock(new URLSource(reference))).build();
        var image = new Base64Source("image/png", "AQID");
        assertThat(AgentScopeModelMedia.tokenReserve(List.of(original), MULTIMODAL, 71L)).isEqualTo(4096);
        assertThatThrownBy(() -> AgentScopeModelMedia.resolve(List.of(original), 72L, value -> image))
                .hasMessageContaining("AGENT_MEDIA_SOURCE_INVALID");
        var resolved = AgentScopeModelMedia.resolve(List.of(original), 71L, value -> {
            assertThat(value).isEqualTo(reference);
            return image;
        });
        assertThat(((ImageBlock) resolved.getFirst().getFirstContentBlock()).getSource()).isSameAs(image);
        assertThat(((ImageBlock) original.getFirstContentBlock()).getSource()).isInstanceOf(URLSource.class);
    }

    @Test
    void crossSessionRawBase64AndExternalUrlsCannotBypassTheResolver() {
        for (var source : List.of(new URLSource(REFERENCE.replace("//71/", "//72/")),
                new URLSource("https://example.invalid/image.png"), new Base64Source("image/png", "AQID"))) {
            var calls = new AtomicInteger();
            assertThatThrownBy(() -> AgentScopeModelMedia.resolve(List.of(tool(new ImageBlock(source))), 71L,
                    reference -> { calls.incrementAndGet(); return new Base64Source("image/png", "AQID"); }))
                    .hasMessageContaining("AGENT_MEDIA_SOURCE_INVALID");
            assertThat(calls.get()).isZero();
        }
    }

    @Test
    void decodedPerItemAndWholeRequestLimitsAreIndependentOfBase64TextSize() {
        var image = new ImageBlock(new URLSource(REFERENCE));
        var tooLarge = new Base64Source("image/png", Base64.getEncoder().encodeToString(new byte[262145]));
        assertThatThrownBy(() -> AgentScopeModelMedia.resolve(List.of(tool(image)), 71L, ref -> tooLarge))
                .hasMessageContaining("AGENT_MEDIA_REQUEST_LIMIT_EXCEEDED");
        var max = new Base64Source("image/png", Base64.getEncoder().encodeToString(new byte[262144]));
        assertThatThrownBy(() -> AgentScopeModelMedia.resolve(List.of(tool(image, image, image, image, image)),
                71L, ref -> max)).hasMessageContaining("AGENT_MEDIA_REQUEST_LIMIT_EXCEEDED");
        var blocks = java.util.Collections.<ContentBlock>nCopies(17, image).toArray(ContentBlock[]::new);
        // Sizing must still permit the compaction middleware to see that history is over budget.
        assertThat(AgentScopeModelMedia.tokenReserve(List.of(tool(blocks)), MULTIMODAL, 71L)).isEqualTo(69632);
        assertThatThrownBy(() -> AgentScopeModelMedia.resolve(List.of(tool(blocks)), 71L,
                ref -> new Base64Source("image/png", "AQID")))
                .hasMessageContaining("AGENT_MEDIA_REQUEST_LIMIT_EXCEEDED");
    }

    @Test
    void durableRequestAndCompactionEstimateUseReferencesPlusMediaReserve() {
        var messages = List.of(tool(new ImageBlock(new URLSource(REFERENCE))));
        var invocation = mock(AgentScopeInvocation.class);
        var run = mock(AgentRun.class);
        var lease = mock(AgentSessionLease.class);
        when(invocation.run()).thenReturn(run);
        when(invocation.lease()).thenReturn(lease);
        when(run.id()).thenReturn(1L);
        when(lease.fence()).thenReturn(1L);
        var request = AgentScopeModelRequest.create(invocation, 2L, messages, List.of(), null,
                AgentScopeModelPurpose.PRIMARY);
        var serialized = request.toString();
        assertThat(serialized).contains(REFERENCE).doesNotContain("base64");
        assertThat(AgentScopeModelRequest.estimateInputTokens(request, messages, MULTIMODAL, 71L))
                .isEqualTo(serialized.getBytes(StandardCharsets.UTF_8).length + 4096L);
        var large = new tools.jackson.databind.json.JsonMapper().createObjectNode().put("text", "x".repeat(262144));
        assertThatThrownBy(() -> AgentScopeModelRequest.estimateInputTokens(large,
                List.of(Msg.builder().role(MsgRole.USER).content(TextBlock.builder().text("text").build()).build()),
                MULTIMODAL, 71L)).hasMessageContaining("AGENT_MODEL_REQUEST_LIMIT_EXCEEDED");
    }

    private static Msg tool(ContentBlock... output) {
        return Msg.builder().role(MsgRole.TOOL)
                .content(ToolResultBlock.of("call", "load_skill", List.of(output))).build();
    }
}
