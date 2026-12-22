package io.saasforge.notification.port;

import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.port.dingtalk.DingTalkRobotResponse;
import io.saasforge.security.SecurityContext;

import java.net.URI;
import java.time.Instant;

public interface DingTalkRobotCredentialPort {
    record Selection(String endpoint, Long tokenCredentialId, Long signingCredentialId) {
        @Override public String toString() { return "DingTalkSelection[REDACTED]"; }
    }

    record Configuration(String endpoint, Long tokenCredentialId, Long signingCredentialId,
            Long tokenBindingId, Long signingBindingId, long policyRevision) { }

    interface AuthorizedSend {
        DingTalkRobotResponse send(URI endpoint, String accessToken, byte[] signingKey, Instant deadline, Runnable beforeSend);
    }

    boolean ready(MessageChannelAccount account);

    record NativePolicy(long revision, String legacyVersion, String legacyDigest) { }

    NativePolicy readyPolicy(MessageChannelAccount account);

    Configuration configuration(SecurityContext context, MessageChannelAccount account);

    void configure(SecurityContext context, MessageChannelAccount account, Selection selection);

    DingTalkRobotResponse send(MessageChannelAccount account, SendMessageCommand command,
            NotificationProviderExecution execution, AuthorizedSend operation);
}
