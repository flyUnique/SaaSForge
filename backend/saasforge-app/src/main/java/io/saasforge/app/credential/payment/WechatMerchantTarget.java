package io.saasforge.app.credential.payment;

import com.wechat.pay.java.core.http.HostName;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.payment.adapter.channel.wechat.WechatPaySdkCryptography;

import java.net.URI;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

public record WechatMerchantTarget(Long id, String merchantId, String providerAppId, HostName host, URI notifyUrl,
        String merchantSerial, String providerSerial, String publicKeyBase64, Instant aesOverlapUntil) {

    public static final String CONSUMER = "WECHAT_PAYMENT_MERCHANT";
    private static final String CALLBACK_PATH = "/api/v1/payment/notifications/wechat";

    public enum Use {
        WECHAT_REQUEST_SIGN(CredentialAuthenticationScheme.NATIVE_RSA_SHA256),
        WECHAT_CALLBACK_DECRYPT(CredentialAuthenticationScheme.NATIVE_AES_256_GCM),
        WECHAT_CALLBACK_OVERLAP(CredentialAuthenticationScheme.NATIVE_AES_256_GCM);

        private final CredentialAuthenticationScheme scheme;

        Use(CredentialAuthenticationScheme scheme) {
            this.scheme = scheme;
        }

        public CredentialAuthenticationScheme scheme() {
            return scheme;
        }
    }

    public WechatMerchantTarget {
        Objects.requireNonNull(id);
        Objects.requireNonNull(host);
        if (id <= 0 || !valid(merchantId, 64) || !valid(providerAppId, 64) || !valid(merchantSerial, 128)
                || !valid(providerSerial, 128) || publicKeyBase64 == null || publicKeyBase64.length() > 2048) {
            throw new IllegalArgumentException("WECHAT_PAYMENT_TARGET_INVALID");
        }
        HttpsOrigins.canonical(notifyUrl);
        if (!CALLBACK_PATH.equals(notifyUrl.getRawPath()) || notifyUrl.getRawQuery() != null) {
            throw new IllegalArgumentException("WECHAT_PAYMENT_CALLBACK_TARGET_INVALID");
        }
        decodePublicKey(publicKeyBase64);
        if (aesOverlapUntil != null) aesOverlapUntil = aesOverlapUntil.truncatedTo(ChronoUnit.MICROS);
    }

    public CredentialConsumerRef consumer() {
        return new CredentialConsumerRef(CONSUMER, id);
    }

    public CredentialConsumerPolicy policy(Use use) {
        URI endpoint = use == Use.WECHAT_REQUEST_SIGN
                ? URI.create("https://" + host.getValue() + "/v3/pay/transactions") : notifyUrl;
        var target = CredentialTarget.nativeProvider(use.scheme(), "WECHAT_PAY", "3", List.of(endpoint));
        return new CredentialConsumerPolicy(target, 1L, Sha256Digests.framed(configurationDigest(), use.name()));
    }

    public String configurationDigest() {
        return Sha256Digests.framed(CONSUMER, merchantId, providerAppId, host.getValue(), notifyUrl.toASCIIString(),
                merchantSerial, providerSerial, publicKeyBase64, aesOverlapUntil == null ? "" : aesOverlapUntil.toString());
    }

    WechatPaySdkCryptography.NotificationTrust notificationTrust() {
        return new WechatPaySdkCryptography.NotificationTrust(merchantId, providerAppId, providerSerial, publicKey());
    }

    PublicKey publicKey() {
        return decodePublicKey(publicKeyBase64);
    }

    boolean sameMerchant(WechatMerchantTarget other) {
        return merchantId.equals(other.merchantId) && providerAppId.equals(other.providerAppId);
    }

    private static boolean valid(String value, int max) {
        return value != null && value.length() <= max && value.matches("[A-Za-z0-9_-]+");
    }

    private static PublicKey decodePublicKey(String encoded) {
        try {
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(encoded)));
        } catch (GeneralSecurityException | IllegalArgumentException invalid) {
            throw new IllegalArgumentException("WECHAT_PAYMENT_PUBLIC_KEY_INVALID");
        }
    }
}
