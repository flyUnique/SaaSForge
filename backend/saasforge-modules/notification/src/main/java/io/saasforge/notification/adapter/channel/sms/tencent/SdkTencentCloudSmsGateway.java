package io.saasforge.notification.adapter.channel.sms.tencent;

import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.sms.v20210111.SmsClient;
import com.tencentcloudapi.sms.v20210111.models.SendSmsRequest;
import com.tencentcloudapi.sms.v20210111.models.SendSmsResponse;
import com.tencentcloudapi.sms.v20210111.models.SendStatus;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Denied;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.DispatchAdmission;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.NativePolicy;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Target;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.TransportFailure;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Unknown;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsRequest;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsResponse;
import okhttp3.OkHttpClient;

import java.io.IOException;
import java.net.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

public class SdkTencentCloudSmsGateway implements TencentCloudSmsGateway {
    private static final String REGION = "ap-guangzhou";
    private static final String ENDPOINT = "sms.tencentcloudapi.com";
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final Pattern STATUS = Pattern.compile("[A-Za-z][A-Za-z0-9_.-]{0,59}");
    private static final Pattern SERIAL = Pattern.compile("[A-Za-z0-9_:-][A-Za-z0-9_.:-]{0,127}");

    private final SmsClient legacyClient;
    private final Runnable legacyRoute;
    private final TencentCloudSmsCredentialPort credentials;
    private final Clock clock;
    private final Duration timeout;
    private final OkHttpClient transport;

    public SdkTencentCloudSmsGateway(TencentCloudSmsProperties properties) {
        this(properties, () -> { });
    }

    public SdkTencentCloudSmsGateway(TencentCloudSmsProperties properties, Runnable legacyRoute) {
        Objects.requireNonNull(properties, "properties must not be null");
        this.legacyRoute = Objects.requireNonNull(legacyRoute);
        legacyClient = sdkClient(new Credential(properties.getSecretId(), properties.getSecretKey()), REGION, ENDPOINT, null);
        credentials = null;
        clock = null;
        timeout = null;
        transport = null;
    }

    public SdkTencentCloudSmsGateway(TencentCloudSmsCredentialPort credentials, Clock clock, Duration timeout,
            OkHttpClient transport) {
        legacyClient = null;
        legacyRoute = null;
        this.credentials = Objects.requireNonNull(credentials);
        this.clock = Objects.requireNonNull(clock);
        this.timeout = Objects.requireNonNull(timeout);
        this.transport = Objects.requireNonNull(transport);
        if (timeout.toMillis() < 1 || timeout.compareTo(Duration.ofSeconds(60)) > 0) {
            throw new IllegalArgumentException("TENCENT_SMS_TIMEOUT_INVALID");
        }
    }

    @Override
    public Target managedTarget() {
        return credentials == null ? null : credentials.target();
    }

    @Override
    public boolean managed() {
        return credentials != null;
    }

    @Override
    public Target managedTarget(SendMessageCommand command) {
        return credentials == null ? null : credentials.target(command);
    }

    @Override
    public void freeze(SendMessageCommand command) {
        if (credentials != null) credentials.freeze(command);
    }

    @Override
    public Optional<NativePolicy> readyPolicy() {
        return credentials == null ? Optional.empty() : credentials.readyPolicy();
    }

    @Override
    public TencentCloudSmsResponse send(TencentCloudSmsRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        if (legacyClient == null) throw new Denied();
        legacyRoute.run();
        try {
            SendStatus status = singleStatus(legacyClient.SendSms(sdkRequest(request)));
            return new TencentCloudSmsResponse(status.getSerialNo(), status.getCode(), status.getMessage());
        } catch (TencentCloudSDKException exception) {
            throw new IllegalStateException("Tencent Cloud SMS request failed", exception);
        }
    }

    @Override
    public TencentCloudSmsResponse send(SendMessageCommand command, NotificationProviderExecution execution,
            TencentCloudSmsRequest request) {
        if (credentials == null) return send(request);
        var target = credentials.target(command);
        if (execution == null || !target.matches(request)
                || !Objects.equals(command.sourceAppId(), execution.context().appId())
                || !Objects.equals(command.tenantId(), execution.context().tenantId())) throw new Denied();
        Instant deadline = earlier(execution.deadline(), clock.instant().plus(timeout));
        remaining(deadline);
        return credentials.send(target, command, execution, request, (key, leaseDeadline, admit) ->
                sendWithMaterial(target, request, key, earlier(deadline, leaseDeadline), admit));
    }

    private TencentCloudSmsResponse sendWithMaterial(Target target, TencentCloudSmsRequest request, CloudAccessKey key,
            Instant deadline, DispatchAdmission admit) {
        if (key == null || key.vendor() != CloudVendor.TENCENT) throw new Denied();
        Instant cutoff = key.expiresAt() == null ? deadline : earlier(deadline, key.expiresAt());
        Duration remaining = remaining(cutoff);
        var state = new AtomicReference<>(WireState.PENDING);
        var client = sdkClient(new Credential(key.accessKeyId(), key.secretAccessKey(), key.sessionToken()), target.region(),
                target.authority(), transport.newBuilder()
                        .proxy(Proxy.NO_PROXY)
                        .followRedirects(false)
                        .followSslRedirects(false)
                        .retryOnConnectionFailure(false)
                        .callTimeout(remaining)
                        .connectTimeout(remaining)
                        .writeTimeout(remaining)
                        .readTimeout(remaining)
                        .addInterceptor(chain -> {
                            var response = chain.proceed(chain.request());
                            try (var peek = response.peekBody(MAX_RESPONSE_BYTES + 1)) {
                                if (peek.contentLength() <= MAX_RESPONSE_BYTES) return response;
                            } catch (IOException | RuntimeException failure) {
                                response.close();
                                throw failure;
                            }
                            response.close();
                            throw new IOException("TENCENT_SMS_RESPONSE_TOO_LARGE");
                        })
                        .addNetworkInterceptor(chain -> {
                            var wire = chain.request();
                            var endpoint = wire.url().uri();
                            try {
                                if (state.get() != WireState.PENDING || chain.call().isCanceled()
                                        || Thread.currentThread().isInterrupted()
                                        || !target.origin().toString().equals(HttpsOrigins.canonical(endpoint))
                                        || !"/".equals(endpoint.getRawPath()) || endpoint.getRawQuery() != null
                                        || !"POST".equals(wire.method()) || !"SendSms".equals(wire.header("X-TC-Action"))) {
                                    throw new Denied();
                                }
                                remaining(cutoff);
                                Instant admittedUntil = admit.admit();
                                state.set(WireState.ADMITTED);
                                remaining(earlier(cutoff, admittedUntil));
                                if (chain.call().isCanceled() || Thread.currentThread().isInterrupted()) throw new Denied();
                            } catch (RuntimeException failure) {
                                state.compareAndSet(WireState.PENDING, WireState.DENIED);
                                throw new IOException("TENCENT_SMS_WIRE_DENIED");
                            }
                            return chain.proceed(wire);
                        }).build());
        try {
            var status = singleStatus(client.SendSms(sdkRequest(request)));
            if (state.get() != WireState.ADMITTED) throw new Denied();
            return managedResponse(request, key, status);
        } catch (TencentCloudSDKException | RuntimeException failure) {
            throw switch (state.get()) {
                case ADMITTED -> new Unknown();
                case DENIED -> new Denied();
                case PENDING -> new TransportFailure();
            };
        }
    }

    private static TencentCloudSmsResponse managedResponse(TencentCloudSmsRequest request, CloudAccessKey key, SendStatus status) {
        String code = status.getCode();
        String serial = status.getSerialNo();
        if (!request.phoneNumber().equals(status.getPhoneNumber()) || !valid(code, STATUS, key)
                || code.startsWith("InternalError") || ("Ok".equals(code) || serial != null && !serial.isEmpty())
                && !valid(serial, SERIAL, key)) throw new Unknown();
        return new TencentCloudSmsResponse(serial, code, null);
    }

    private enum WireState { PENDING, DENIED, ADMITTED }

    private Duration remaining(Instant deadline) {
        Duration result = Duration.between(clock.instant(), deadline);
        if (result.toMillis() < 1) throw new Denied();
        return result;
    }

    private static boolean valid(String value, Pattern shape, CloudAccessKey key) {
        return value != null && shape.matcher(value).matches() && !value.contains(key.accessKeyId())
                && !value.contains(key.secretAccessKey()) && (key.sessionToken() == null || !value.contains(key.sessionToken()));
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private static SendStatus singleStatus(SendSmsResponse response) {
        SendStatus[] statuses = response.getSendStatusSet();
        if (statuses == null || statuses.length != 1 || statuses[0] == null) {
            throw new IllegalStateException("Tencent Cloud SMS returned an unexpected status count");
        }
        return statuses[0];
    }

    private static SmsClient sdkClient(Credential credential, String region, String endpoint, OkHttpClient transport) {
        var httpProfile = new HttpProfile();
        httpProfile.setEndpoint(endpoint);
        if (transport != null) {
            httpProfile.setProtocol(HttpProfile.REQ_HTTPS);
            httpProfile.setHttpClient(transport);
        }
        var clientProfile = new ClientProfile();
        clientProfile.setHttpProfile(httpProfile);
        return new SmsClient(credential, region, clientProfile);
    }

    private static SendSmsRequest sdkRequest(TencentCloudSmsRequest request) {
        SendSmsRequest sdkRequest = new SendSmsRequest();
        sdkRequest.setSmsSdkAppId(request.sdkAppId());
        sdkRequest.setPhoneNumberSet(new String[]{request.phoneNumber()});
        sdkRequest.setTemplateId(request.templateId());
        sdkRequest.setTemplateParamSet(request.templateParameters().toArray(String[]::new));
        sdkRequest.setSignName(request.sign());
        sdkRequest.setSenderId(request.senderId());
        sdkRequest.setSessionContext(request.sessionContext());
        return sdkRequest;
    }
}
