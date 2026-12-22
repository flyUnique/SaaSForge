package io.saasforge.notification.port;


import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsResponse;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsRoute;
import java.time.Instant;

/** The owning application authorizes the exact wrapper route before any token can enter the HTTP adapter. */
public interface AliyunWrappedSmsCredentialPort {
    boolean ready(AliyunWrappedSmsRoute route);

    AliyunWrappedSmsResponse send(AliyunWrappedSmsRoute route, SendMessageCommand command,
            NotificationProviderExecution execution, String wireRecipient, AuthorizedSend operation);

    @FunctionalInterface
    interface AuthorizedSend {
        AliyunWrappedSmsResponse send(String token, Instant deadline, Runnable admitDispatch);
    }
}
