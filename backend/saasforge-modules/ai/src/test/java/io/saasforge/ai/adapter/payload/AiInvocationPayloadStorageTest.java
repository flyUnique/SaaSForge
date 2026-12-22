package io.saasforge.ai.adapter.payload;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiInvocationPayloadContext;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.core.AiStoredPayload;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiInvocationPayloadStorageTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final JsonAiInvocationPayloadCodec codec = new JsonAiInvocationPayloadCodec(json);

    @Test
    void persistsDirectJsonAndReadsItWithoutAnyKeyConfiguration() {
        var value = json.createObjectNode().put("prompt", "sensitive prompt text");
        var stored = codec.encode(context(11L), value);
        assertThat(stored.payload()).isEqualTo("{\"prompt\":\"sensitive prompt text\"}");
        assertThat(codec.decode(context(11L), stored)).isEqualTo(value);
        assertThat(stored.toString()).doesNotContain("sensitive prompt text", "prompt");
        assertThat(codec.encode(context(22L), value).fingerprint()).isEqualTo(stored.fingerprint());
    }

    @Test
    void rejectsChangedTextDigestMalformedJsonAndRedactedContent() {
        var value = codec.encode(context(11L), json.createObjectNode().put("text", "original"));
        assertThatThrownBy(() -> codec.decode(context(11L), new AiStoredPayload(
                "{\"text\":\"changed\"}", value.fingerprint()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.decode(context(11L), new AiStoredPayload(
                value.payload(), new AiPayloadDigest("0".repeat(64))))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.decode(context(11L), new AiStoredPayload(
                null, value.fingerprint()))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requiresTrustedPositiveAppTenantAndInvocationContext() {
        assertThatThrownBy(() -> codec.encode(null, json.createObjectNode())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AiInvocationPayloadContext(0L, 21L, 31L,
                AiInvocationType.STRUCTURED_USE_CASE, AiInvocationPayloadContext.Purpose.REQUEST))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private AiInvocationPayloadContext context(Long appId) {
        return new AiInvocationPayloadContext(appId, 21L, 31L, AiInvocationType.STRUCTURED_USE_CASE,
                AiInvocationPayloadContext.Purpose.REQUEST);
    }
}
