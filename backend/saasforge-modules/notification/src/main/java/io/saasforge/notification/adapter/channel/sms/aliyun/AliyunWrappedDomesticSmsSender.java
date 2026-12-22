package io.saasforge.notification.adapter.channel.sms.aliyun;

import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.SmsSenderContext;
import io.saasforge.notification.port.SendMessageResult;

import java.util.Objects;

public class AliyunWrappedDomesticSmsSender implements SmsSender {

    private final AliyunWrappedSmsMessageChannelPort delegate;

    public AliyunWrappedDomesticSmsSender(AliyunWrappedSmsMessageChannelPort delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
    }

    @Override
    public String providerCode() {
        return delegate.providerCode();
    }

    @Override
    public String providerRoute() {
        return delegate.providerRoute();
    }

    @Override
    public int order() {
        return delegate.order();
    }

    @Override
    public boolean requiresTrustedExecution() { return true; }

    public boolean isCredentialReady() { return delegate.ready(); }

    @Override
    public boolean supports(SmsSenderContext context) {
        return delegate.supports(context);
    }

    @Override
    public SendMessageResult send(SmsSenderContext context) {
        return delegate.send(context);
    }
}
