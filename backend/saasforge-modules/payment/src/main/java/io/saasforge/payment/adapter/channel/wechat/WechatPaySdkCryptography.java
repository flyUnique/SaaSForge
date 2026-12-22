package io.saasforge.payment.adapter.channel.wechat;

import com.wechat.pay.java.core.AbstractRSAConfig;
import com.wechat.pay.java.core.Config;
import com.wechat.pay.java.core.cipher.AeadAesCipher;
import com.wechat.pay.java.core.cipher.AeadCipher;
import com.wechat.pay.java.core.cipher.RSAVerifier;
import com.wechat.pay.java.core.exception.DecryptionException;
import com.wechat.pay.java.core.notification.Constant;
import com.wechat.pay.java.core.notification.NotificationParser;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.payment.port.VerifiedPaymentNotification;

import javax.crypto.AEADBadTagException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Uses the official SDK's independent outbound RSA and inbound verification contracts. */
public final class WechatPaySdkCryptography {

    private WechatPaySdkCryptography() { }

    public static Config merchantSigning(String merchantId, String merchantSerial, PrivateKey merchantPrivateKey,
            String wechatKeyId, PublicKey wechatPublicKey) {
        return new MerchantSigning(merchantId, merchantSerial, merchantPrivateKey, wechatKeyId, wechatPublicKey);
    }

    public record NotificationTrust(String merchantId, String appId, String publicKeyId, PublicKey publicKey) {
        public NotificationTrust {
            requireIdentity(merchantId);
            requireIdentity(appId);
            requireIdentity(publicKeyId);
            Objects.requireNonNull(publicKey);
        }
    }

    /** Application resolves the exact registered use only when the SDK reaches authenticated decryption. */
    @FunctionalInterface
    public interface CallbackDecryption {
        String decrypt(byte[] associatedData, byte[] nonce, byte[] ciphertext);
    }

    public static VerifiedPaymentNotification verifyNotification(NotificationTrust trust, PaymentNotificationRequest request,
            CallbackDecryption current, CallbackDecryption overlap, Instant overlapUntil, Clock clock) {
        Objects.requireNonNull(trust);
        Objects.requireNonNull(request);
        Objects.requireNonNull(current);
        Objects.requireNonNull(clock);
        if (!trust.publicKeyId().equals(request.headers().get("Wechatpay-Serial"))
                || (overlap == null) != (overlapUntil == null)) {
            throw PaymentException.notificationInvalid();
        }

        AeadCipher callbackCipher = new AeadCipher() {
            @Override public String encrypt(byte[] associatedData, byte[] nonce, byte[] plaintext) {
                throw new UnsupportedOperationException("Notification decryption only");
            }

            @Override public String decrypt(byte[] associatedData, byte[] nonce, byte[] ciphertext) {
                try {
                    return current.decrypt(associatedData, nonce, ciphertext);
                } catch (DecryptionException invalid) {
                    if (overlap == null || !overlapUntil.isAfter(clock.instant())
                            || !(invalid.getCause() instanceof AEADBadTagException)) throw invalid;
                    return overlap.decrypt(associatedData, nonce, ciphertext);
                }
            }
        };
        var verifier = new RSAVerifier(trust.publicKey(), trust.publicKeyId());
        var parser = new NotificationParser(Map.of(Constant.RSA_SIGN_TYPE, verifier),
                Map.of(Constant.AES_CIPHER_ALGORITHM, callbackCipher));
        return SdkWechatJsapiGateway.verifyNotification(parser, request, trust.merchantId(), trust.appId());
    }

    public static String decryptAes(byte[] key, byte[] associatedData, byte[] nonce, byte[] ciphertext) {
        if (key == null || key.length != 32) throw PaymentException.notificationInvalid();
        return new AeadAesCipher(key).decrypt(associatedData, nonce, ciphertext);
    }

    private static final class MerchantSigning extends AbstractRSAConfig {
        private MerchantSigning(String merchantId, String merchantSerial, PrivateKey merchantPrivateKey,
                String wechatKeyId, PublicKey wechatPublicKey) {
            super(requireIdentity(merchantId), Objects.requireNonNull(merchantPrivateKey), requireIdentity(merchantSerial),
                    Objects.requireNonNull(wechatPublicKey), requireIdentity(wechatKeyId));
        }
    }

    private static String requireIdentity(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Registered WeChat identity required");
        return value;
    }
}
