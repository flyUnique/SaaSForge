package io.saasforge.agent.adapter.payload;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.payload.AgentPayloadException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonAgentPayloadCodecTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final JsonAgentPayloadCodec codec = new JsonAgentPayloadCodec(json, 1024);
    private final AgentPayloadContext context = new AgentPayloadContext(new AgentRuntimeScope(21L, 11L), "message", 31L, "content");

    @Test
    void storesDirectCanonicalJsonWithContentOnlyDigestAndNoKeys() throws Exception {
        var value = json.readTree("{\"z\":2,\"a\":\"private-marker\"}");
        var stored = codec.encode(context, value);
        assertThat(stored.payload()).isEqualTo("{\"a\":\"private-marker\",\"z\":2}");
        assertThat(codec.decode(context, stored)).isEqualTo(value);
        var anotherApp = new AgentPayloadContext(new AgentRuntimeScope(21L, 12L), "message", 31L, "content");
        assertThat(codec.fingerprint(anotherApp, json.readTree("{\"a\":\"private-marker\",\"z\":2}"))
                .digest()).isEqualTo(stored.digest());
    }

    @Test
    void rejectsChangedContentDigestAndRedactedValues() {
        var stored = codec.encode(context, json.createObjectNode().put("text", "original"));
        assertThatThrownBy(() -> codec.decode(context, new AgentStoredPayload(
                "{\"text\":\"changed\"}", stored.digest()))).isInstanceOf(AgentPayloadException.class);
        assertThatThrownBy(() -> codec.decode(context, new AgentStoredPayload(
                stored.payload(), "a".repeat(64)))).isInstanceOf(AgentPayloadException.class);
        assertThatThrownBy(() -> codec.decode(context, AgentStoredPayload.redacted(
                stored.digest(), Instant.parse("2026-10-01T00:00:00Z")))).isInstanceOf(AgentPayloadException.class);
    }

    @Test
    void appliesUtf8SizeLimitOnEncodingFingerprintingAndStoredReads() {
        var small = new JsonAgentPayloadCodec(json, 7);
        var oversized = json.getNodeFactory().textNode("超限值");
        assertThatThrownBy(() -> small.encode(context, oversized)).isInstanceOf(AgentPayloadException.class);
        assertThatThrownBy(() -> small.fingerprint(context, oversized)).isInstanceOf(AgentPayloadException.class);
        var stored = codec.encode(context, oversized);
        assertThatThrownBy(() -> small.decode(context, stored)).isInstanceOf(AgentPayloadException.class);
        assertThat(small.decode(context, small.encode(context, json.getNodeFactory().textNode("ok"))).textValue()).isEqualTo("ok");
    }

    @Test
    void requiresTrustedContextOnEncodeAndDecode() {
        var stored = codec.encode(context, json.createObjectNode());
        assertThatThrownBy(() -> codec.encode(null, json.createObjectNode())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> codec.decode(null, stored)).isInstanceOf(NullPointerException.class);
    }
}
