package io.saasforge.app.im.channel;

import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;

/** IM-HTTP/1 authenticates the envelope and exact bytes before any JSON decoding. */
public final class ImSignedProtocol {
    public static final int MAX_BODY_BYTES = 65_536;
    public static final long MAX_CLOCK_SKEW_SECONDS = 300;
    private final Clock clock;

    public record VerificationWindow(Instant signedAt, Instant deadline) { }

    public ImSignedProtocol(Clock clock) { this.clock = Objects.requireNonNull(clock); }

    public byte[] readBounded(InputStream input) throws IOException {
        byte[] body = input.readNBytes(MAX_BODY_BYTES + 1);
        ImRules.require(body.length <= MAX_BODY_BYTES, "IM_PAYLOAD_TOO_LARGE");
        return body;
    }

    public void verify(byte[] key, String purpose, String method, String channel, String timestamp,
                       byte[] body, String signature) {
        verificationWindow(timestamp, body, signature);
        byte[] expected = digest(key, purpose, method, channel, timestamp, body);
        ImRules.require(MessageDigest.isEqual(expected, HexFormat.of().parseHex(signature)), "IM_SIGNATURE_INVALID");
    }

    public VerificationWindow verificationWindow(String timestamp, byte[] body, String signature) {
        ImRules.require(body != null && body.length <= MAX_BODY_BYTES, "IM_PAYLOAD_TOO_LARGE");
        ImRules.require(timestamp != null && timestamp.matches("[0-9]{1,12}"), "IM_SIGNATURE_INVALID");
        long time = Long.parseLong(timestamp);
        long now = clock.instant().getEpochSecond();
        ImRules.require(time >= now - MAX_CLOCK_SKEW_SECONDS && time <= now + MAX_CLOCK_SKEW_SECONDS, "IM_SIGNATURE_EXPIRED");
        ImRules.require(signature != null && signature.matches("[0-9a-f]{64}"), "IM_SIGNATURE_INVALID");
        return new VerificationWindow(Instant.ofEpochSecond(time), Instant.ofEpochSecond(time + MAX_CLOCK_SKEW_SECONDS + 1));
    }

    public String sign(byte[] key, String purpose, String method, String channel, String timestamp, byte[] body) {
        return HexFormat.of().formatHex(digest(key, purpose, method, channel, timestamp, body));
    }

    private byte[] digest(byte[] key, String purpose, String method, String channel, String timestamp, byte[] body) {
        ImRules.require(key != null && key.length >= 32 && key.length <= 64, "IM_SECRET_UNAVAILABLE");
        ImRules.require(body != null && body.length <= MAX_BODY_BYTES, "IM_PAYLOAD_TOO_LARGE");
        for (String field : new String[]{purpose, method, channel, timestamp}) {
            ImRules.require(field != null && field.matches("[A-Za-z0-9:_-]{1,256}"), "IM_SIGNATURE_INVALID");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update(("IM-HTTP/1\n" + purpose + "\n" + method + "\n" + channel + "\n" + timestamp + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException exception) {
            throw new ImException("IM_SIGNATURE_UNAVAILABLE");
        }
    }
}
