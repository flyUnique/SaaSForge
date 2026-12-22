package io.saasforge.notification.port;

import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsRequest;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsResponse;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** A registered Tencent SMS target and its owning application's scoped material access. */
public interface TencentCloudSmsCredentialPort {
    Target target();

    default boolean managed() {
        return true;
    }

    default boolean managed(SendMessageCommand command) { return managed(); }

    default boolean nativeAccepted() { return managed(); }

    default boolean available(SendMessageCommand command) { return true; }

    default Optional<NativePolicy> readyPolicy(Long appId) { return readyPolicy(); }

    default void requireLegacyRoute() { }

    default Target target(SendMessageCommand command) {
        return target();
    }

    default void freeze(SendMessageCommand command) { }

    default Optional<NativePolicy> readyPolicy() {
        return Optional.empty();
    }

    record NativePolicy(String version, String configurationDigest) { }

    TencentCloudSmsResponse send(Target target, SendMessageCommand command, NotificationProviderExecution execution,
            TencentCloudSmsRequest request, AuthorizedSend operation);

    @FunctionalInterface
    interface AuthorizedSend {
        TencentCloudSmsResponse send(CloudAccessKey material, Instant deadline, DispatchAdmission admit);
    }

    @FunctionalInterface
    interface DispatchAdmission {
        Instant admit();
    }

    record Target(URI origin, String region, String providerCode, String sdkAppId, String sign, String senderId) {
        public Target {
            origin = URI.create(HttpsOrigins.requireOrigin(origin));
            if (region == null || !region.matches("[a-z][a-z0-9-]{1,63}")
                    || providerCode == null || providerCode.isBlank() || providerCode.length() > 60
                    || sdkAppId == null || sdkAppId.isBlank()) {
                throw new IllegalArgumentException("TENCENT_SMS_TARGET_INVALID");
            }
        }

        public String authority() {
            return origin.getPort() == 443 ? origin.getHost() : origin.getRawAuthority();
        }

        public boolean matches(TencentCloudSmsRequest request) {
            return sdkAppId.equals(request.sdkAppId())
                    && Objects.equals(sign, request.sign())
                    && Objects.equals(senderId, request.senderId());
        }
    }

    final class Denied extends RuntimeException {
        public Denied() {
            super("TENCENT_SMS_CREDENTIAL_DENIED");
        }
    }

    final class TransportFailure extends RuntimeException {
        public TransportFailure() {
            super("TENCENT_SMS_TRANSPORT_UNAVAILABLE");
        }
    }

    final class Unknown extends RuntimeException {
        public Unknown() {
            super("TENCENT_SMS_ACCEPTANCE_UNKNOWN");
        }
    }
}
