package io.saasforge.iam.adapter.directory.dingtalk;

import io.saasforge.common.crypto.RsaPrivateKeyOperations;

import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.time.Clock;
import java.util.Base64;
import java.util.Objects;

public final class DingtalkDirectoryRequestSigner {
    private final PrivateKey key;
    private final Clock clock;

    public DingtalkDirectoryRequestSigner(String encodedPrivateKey, Clock clock) {
        key = RsaPrivateKeyOperations.decodePkcs8(encodedPrivateKey);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public SignedTimestamp sign() {
        String timestamp = Long.toString(clock.millis());
        String signature = Base64.getEncoder().encodeToString(
                RsaPrivateKeyOperations.pkcs1PrivateOperation(key, timestamp.getBytes(StandardCharsets.UTF_8)));
        return new SignedTimestamp(timestamp, signature);
    }

    public record SignedTimestamp(String timestamp, String signature) {
        @Override
        public String toString() {
            return "SignedTimestamp[signature=redacted]";
        }
    }
}
