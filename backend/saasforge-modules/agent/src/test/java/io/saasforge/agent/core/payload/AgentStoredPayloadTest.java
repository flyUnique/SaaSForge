package io.saasforge.agent.core.payload;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentStoredPayloadTest {

    @Test
    void storedPayloadKeepsCanonicalTextAndDigest() {
        String digest = hexDigest("aa");
        AgentStoredPayload payload = new AgentStoredPayload("{\"marker\":1}", digest);

        assertThat(payload.payload()).isEqualTo("{\"marker\":1}");
        assertThat(payload.digest()).isEqualTo(digest);
        assertThat(payload.isRedacted()).isFalse();
        assertThat(payload.redactedAt()).isNull();
    }

    @Test
    void storedPayloadRejectsBlankPayloadAndInvalidDigest() {
        assertThatThrownBy(() -> new AgentStoredPayload(" ", hexDigest("aa")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("payload");
        assertThatThrownBy(() -> new AgentPayloadDigest("ABC"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("digest");
    }

    @Test
    void payloadContextRejectsMissingAndInvalidRuntimeIdentity() {
        AgentPayloadContext context = new AgentPayloadContext(
                new AgentRuntimeScope(202L, 101L),
                "agent_message",
                2_001L,
                "message_content"
        );

        assertThat(context.sourceAppId()).isEqualTo(101L);
        assertThat(context.tenantId()).isEqualTo(202L);
        assertThatThrownBy(() -> new AgentPayloadContext(null, "message", 1L, "content"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AgentPayloadContext(new AgentRuntimeScope(202L, 101L), "message", 0L, "content"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void redactedPayloadKeepsDigestWithoutPayload() {
        AgentStoredPayload redacted = AgentStoredPayload.redacted(
                hexDigest("bb"), Instant.parse("2026-08-26T08:10:00Z"));

        assertThat(redacted.isRedacted()).isTrue();
        assertThat(redacted.payload()).isNull();
        assertThat(redacted.digest()).isEqualTo(hexDigest("bb"));
        assertThat(redacted.redactedAt()).isEqualTo(Instant.parse("2026-08-26T08:10:00Z"));
    }

    private static String hexDigest(String prefix) {
        return prefix + "0".repeat(64 - prefix.length());
    }
}
