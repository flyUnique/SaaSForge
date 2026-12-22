package io.saasforge.notification.port;

import java.time.Instant;

/** Owner admission for one authenticated SMTP operation. Material stays inside the native send callback. */
public interface SmtpCredentialSendPort {
    SendMessageResult send(SendMessageCommand command, NotificationProviderExecution execution, NativeSend operation);

    default void freezeProvider(Long appId, Long tenantId, Long deliveryId) { }

    default boolean hasPinnedProvider(Long appId, Long tenantId, Long deliveryId) {
        return false;
    }

    default boolean hasReadyBinding() {
        return false;
    }

    @FunctionalInterface
    interface NativeSend {
        SendMessageResult send(String username, String password, Instant deadline, Runnable beforeAuth, Runnable beforeAuthResponse,
                Runnable beforeData);
    }
}
