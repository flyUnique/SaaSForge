package io.saasforge.notification.adapter.channel.sms.aliyun;

import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsResponse;

@FunctionalInterface
public interface AliyunWrappedSmsGateway {

    AliyunWrappedSmsResponse send(String route, SendMessageCommand command, NotificationProviderExecution execution,
            AliyunWrappedSmsRequest request);

    default boolean ready(String route) { return true; }
}
