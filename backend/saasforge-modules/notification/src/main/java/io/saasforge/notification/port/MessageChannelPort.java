package io.saasforge.notification.port;

import io.saasforge.notification.domain.MessageChannel;

import java.util.function.Function;

public interface MessageChannelPort {

    MessageChannel channel();

    default String providerCode() {
        return channel().name().toLowerCase();
    }

    SendMessageResult send(SendMessageCommand command);

    default void freezeProvider(Long appId, Long tenantId, Long deliveryId) { }

    default boolean requiresSmsRoutePin() { return false; }

    default void freezeProvider(SendMessageCommand command) {
        freezeProvider(command.sourceAppId(), command.tenantId(), command.deliveryId());
    }

    default PreparedSend preparePinnedSms(SendMessageCommand command, String route) {
        return new PreparedSend(true, execution -> new SendMessageResult(false, null, "REJECTED",
                "SMS_PINNED_PROVIDER_UNAVAILABLE", "Pinned SMS provider is unavailable",
                null, SendFailureDisposition.PERMANENT));
    }

    /** Indicates that the channel can select a sender that requires trusted execution. */
    default boolean requiresProviderExecution() {
        return false;
    }

    /** Selects the sender and fixes whether this particular call uses managed execution. */
    default PreparedSend prepare(SendMessageCommand command) {
        return new PreparedSend(requiresProviderExecution(), execution -> execution == null ? send(command) : send(command, execution));
    }

    record PreparedSend(boolean managed, Function<NotificationProviderExecution, SendMessageResult> operation) {
        public SendMessageResult send(NotificationProviderExecution execution) {
            return operation.apply(execution);
        }
    }

    default SendMessageResult send(SendMessageCommand command, NotificationProviderExecution execution) {
        return send(command);
    }
}
