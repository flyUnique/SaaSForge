package io.saasforge.app.auth.dingtalk;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import java.time.Instant;
import java.util.Objects;
public record DecodedDingtalkIdentity(DirectorySourceKey sourceKey, String externalUuid, Instant expiresAt) {
    public DecodedDingtalkIdentity {
        Objects.requireNonNull(sourceKey); Objects.requireNonNull(expiresAt);
        if (externalUuid == null || externalUuid.length() > 80 || !externalUuid.matches("0|-?[1-9][0-9]*")) {
            throw new IllegalArgumentException("Invalid external UUID");
        }
    }
}
