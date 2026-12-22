package io.saasforge.notification.adapter.channel.sms;

import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;

public interface SmsSender {

    String providerCode();

    default String providerRoute() {
        return providerCode();
    }

    default int order() {
        return 0;
    }

    default boolean requiresTrustedExecution() { return false; }

    default boolean requiresTrustedExecution(SmsSenderContext context) { return requiresTrustedExecution(); }

    default boolean configured() { return true; }

    default boolean pinsRoute() { return false; }

    default void freeze(SendMessageCommand command) { }

    boolean supports(SmsSenderContext context);

    SendMessageResult send(SmsSenderContext context);
}
