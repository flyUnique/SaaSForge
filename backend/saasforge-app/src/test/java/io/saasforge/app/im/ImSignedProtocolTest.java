package io.saasforge.app.im;

import io.saasforge.app.im.channel.ImSignedProtocol;
import io.saasforge.im.core.ImException;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImSignedProtocolTest {
    private final Instant now = Instant.parse("2026-09-08T09:00:00Z");
    private final ImSignedProtocol protocol = new ImSignedProtocol(Clock.fixed(now, ZoneOffset.UTC));
    private final byte[] key = "local-protocol-fixture-key-32bytes".getBytes(StandardCharsets.UTF_8);

    @Test
    void verifiesExactRawBytesAndRejectsPurposeMethodChannelAndTimestampSubstitution() {
        byte[] body = "{ \"text\": \"hello\" }".replace("\\", "").getBytes(StandardCharsets.UTF_8);
        String time = Long.toString(now.getEpochSecond());
        String signature = protocol.sign(key, "message", "POST", "opaque-channel", time, body);
        protocol.verify(key, "message", "POST", "opaque-channel", time, body, signature);
        assertThatThrownBy(() -> protocol.verify(key, "binding", "POST", "opaque-channel", time, body, signature))
                .isInstanceOf(ImException.class);
        assertThatThrownBy(() -> protocol.verify(key, "message", "GET", "opaque-channel", time, body, signature))
                .isInstanceOf(ImException.class);
        assertThatThrownBy(() -> protocol.verify(key, "message", "POST", "other-channel", time, body, signature))
                .isInstanceOf(ImException.class);
        assertThatThrownBy(() -> protocol.verify(key, "message", "POST", "opaque-channel", time,
                "{}".getBytes(StandardCharsets.UTF_8), signature)).isInstanceOf(ImException.class);
        assertThatThrownBy(() -> protocol.verify(key, "message", "POST", "opaque-channel", "0", body, signature))
                .isInstanceOf(ImException.class);
    }

    @Test
    void boundsInputBeforeJsonAndRejectsMalformedSignatureWithoutEchoingContent() throws Exception {
        assertThat(protocol.readBounded(new ByteArrayInputStream(new byte[65_536]))).hasSize(65_536);
        assertThatThrownBy(() -> protocol.readBounded(new ByteArrayInputStream(new byte[65_537])))
                .isInstanceOf(ImException.class).hasMessage("IM_PAYLOAD_TOO_LARGE");
        assertThatThrownBy(() -> protocol.verify(key, "message", "POST", "channel", Long.toString(now.getEpochSecond()),
                new byte[0], "malformed-sensitive-signature")).isInstanceOf(ImException.class)
                .hasMessage("IM_SIGNATURE_INVALID");
    }
}
