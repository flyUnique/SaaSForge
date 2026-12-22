package io.saasforge.notification.adapter.channel.sms.tencent;

import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsRequest;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsResponse;
import okhttp3.OkHttpClient;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/** The exact delivery pin or App selection chooses native execution before any material or network operation. */
public final class SwitchingTencentCloudSmsGateway implements TencentCloudSmsGateway {
    private final TencentCloudSmsCredentialPort credentials;
    private final SdkTencentCloudSmsGateway nativeGateway;
    private final SdkTencentCloudSmsGateway legacy;

    public SwitchingTencentCloudSmsGateway(TencentCloudSmsProperties properties, TencentCloudSmsCredentialPort credentials,
            Clock clock, Duration timeout, OkHttpClient transport) {
        this.credentials = credentials;
        nativeGateway = new SdkTencentCloudSmsGateway(credentials, clock, timeout, transport);
        if (properties.isEnabled() && !credentials.nativeAccepted()) properties.validate();
        boolean raw = properties.getSecretId() != null && !properties.getSecretId().isBlank()
                && properties.getSecretKey() != null && !properties.getSecretKey().isBlank();
        legacy = properties.isEnabled() && raw ? new SdkTencentCloudSmsGateway(properties, credentials::requireLegacyRoute) : null;
    }

    @Override public boolean managed() { return true; }
    @Override public boolean managed(SendMessageCommand command) { return credentials.managed(command); }
    @Override public boolean configured() { return legacy != null || credentials.nativeAccepted(); }
    @Override public boolean legacyAvailable() { return legacy != null && !credentials.nativeAccepted(); }
    @Override public boolean available(SendMessageCommand command) {
        return credentials.managed(command) || legacy != null && credentials.available(command);
    }
    @Override public TencentCloudSmsCredentialPort.Target managedTarget() { return credentials.target(); }
    @Override public TencentCloudSmsCredentialPort.Target managedTarget(SendMessageCommand command) {
        return credentials.managed(command) ? credentials.target(command) : null;
    }
    @Override public Optional<TencentCloudSmsCredentialPort.NativePolicy> readyPolicy() { return credentials.readyPolicy(); }
    @Override public Optional<TencentCloudSmsCredentialPort.NativePolicy> readyPolicy(Long appId) { return credentials.readyPolicy(appId); }
    @Override public void freeze(SendMessageCommand command) { credentials.freeze(command); }
    @Override public TencentCloudSmsResponse send(TencentCloudSmsRequest request) { throw new TencentCloudSmsCredentialPort.Denied(); }

    @Override
    public TencentCloudSmsResponse send(SendMessageCommand command, NotificationProviderExecution execution, TencentCloudSmsRequest request) {
        if (credentials.managed(command)) return nativeGateway.send(command, execution, request);
        if (!available(command) || legacy == null) throw new TencentCloudSmsCredentialPort.Denied();
        return legacy.send(request);
    }
}
