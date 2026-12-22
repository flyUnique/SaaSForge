package io.saasforge.notification.adapter.channel.sms.tencent;

import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.SmsSenderContext;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.NativePolicy;

import java.util.Objects;
import java.util.Optional;

public class TencentCloudSmsSender implements SmsSender {

    private final TencentCloudSmsMessageChannelPort delegate;

    public TencentCloudSmsSender(TencentCloudSmsMessageChannelPort delegate) {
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
    public boolean requiresTrustedExecution() {
        return delegate.requiresTrustedExecution();
    }

    @Override
    public boolean requiresTrustedExecution(SmsSenderContext context) { return delegate.requiresTrustedExecution(context); }

    @Override
    public boolean configured() { return delegate.configured(); }

    public boolean legacyAvailable() { return delegate.legacyAvailable(); }

    public Optional<NativePolicy> readyPolicy(Long appId) { return delegate.readyPolicy(appId); }

    @Override
    public boolean pinsRoute() {
        return requiresTrustedExecution();
    }

    @Override
    public void freeze(SendMessageCommand command) {
        delegate.freeze(command);
    }

    public Optional<NativePolicy> readyPolicy() {
        return delegate.readyPolicy();
    }

    @Override
    public boolean supports(SmsSenderContext context) {
        return delegate.supports(context);
    }

    @Override
    public SendMessageResult send(SmsSenderContext context) {
        return delegate.send(context);
    }
}
