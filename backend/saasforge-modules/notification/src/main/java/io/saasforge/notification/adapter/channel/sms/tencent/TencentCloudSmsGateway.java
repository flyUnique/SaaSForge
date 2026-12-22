package io.saasforge.notification.adapter.channel.sms.tencent;

import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.NativePolicy;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Target;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsRequest;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsResponse;

import java.util.Optional;

public interface TencentCloudSmsGateway {
    TencentCloudSmsResponse send(TencentCloudSmsRequest request);

    default Target managedTarget() {
        return null;
    }

    default boolean managed() {
        return managedTarget() != null;
    }

    default boolean managed(SendMessageCommand command) { return managed(); }

    default boolean configured() { return true; }

    default boolean legacyAvailable() { return !managed(); }

    default boolean available(SendMessageCommand command) { return true; }

    default Optional<NativePolicy> readyPolicy(Long appId) { return readyPolicy(); }

    default Target managedTarget(SendMessageCommand command) {
        return managedTarget();
    }

    default void freeze(SendMessageCommand command) { }

    default Optional<NativePolicy> readyPolicy() {
        return Optional.empty();
    }

    default TencentCloudSmsResponse send(SendMessageCommand command, NotificationProviderExecution execution,
            TencentCloudSmsRequest request) {
        return send(request);
    }
}
