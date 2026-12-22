package io.saasforge.notification.port;

import java.net.URI;
import java.util.Objects;

public record DingTalkRobotCredential(
        URI webhookUrl,
        String signingSecret
) {

    public DingTalkRobotCredential {
        Objects.requireNonNull(webhookUrl, "webhookUrl must not be null");
        signingSecret = signingSecret == null || signingSecret.isBlank() ? null : signingSecret.trim();
    }

    @Override
    public String toString() {
        return "DingTalkRobotCredential[webhookUrl=REDACTED, signingSecret=REDACTED]";
    }
}
