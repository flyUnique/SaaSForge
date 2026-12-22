package io.saasforge.notification.adapter.channel.sms;

import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;

import java.util.Objects;

public record SmsSenderContext(
        SendMessageCommand command,
        String phoneNumber,
        NotificationProviderExecution execution
) {

    public SmsSenderContext(SendMessageCommand command, String phoneNumber) {
        this(command, phoneNumber, null);
    }

    public SmsSenderContext {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(phoneNumber, "phoneNumber must not be null");
    }

    public boolean hasProviderRoute(String providerRoute) {
        return providerRoute != null && providerRoute.equals(command.providerRoute());
    }

    public boolean isMainlandChinaNumber() {
        return phoneNumber.matches("^\\+861\\d{10}$");
    }

    public boolean isInternationalNumber() {
        return phoneNumber.startsWith("+") && !isMainlandChinaNumber();
    }

    public String providerOption(String key) {
        return command.providerOptions().get(key);
    }
}
