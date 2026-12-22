package io.saasforge.payment.adapter.channel.wechat;

import com.wechat.pay.java.core.cipher.AeadAesCipher;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.port.PaymentNotificationRequest;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WechatPaySdkCryptographyTest {
    private static final String MERCHANT = "1234567890";
    private static final String APP = "wx-registered-app";
    private static final String SERIAL = "PUB_KEY_ID_SYNTHETIC";
    private static final String TIMESTAMP = "1794357000";
    private static final String HEADER_NONCE = "controlled-notification-nonce";
    private static final byte[] AAD = "transaction".getBytes(UTF_8);
    private static final byte[] NONCE = "test-nonce12".getBytes(UTF_8);
    private static final Instant NOW = Instant.parse("2026-11-11T00:30:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static KeyPair provider;
    private static KeyPair merchant;

    @BeforeAll
    static void generateSyntheticTrust() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        provider = generator.generateKeyPair();
        merchant = generator.generateKeyPair();
    }

    @Test
    void validatesTheExactSignedNotificationBeforeUsingAnyAesKey() throws Exception {
        var uses = new AtomicInteger();
        var key = key((byte) 4);
        var original = notification(key, MERCHANT, APP);
        var trust = trust();
        var accepted = WechatPaySdkCryptography.verifyNotification(trust, original, decrypt(key, uses), null, null, CLOCK);
        assertThat(accepted.providerEventId()).isEqualTo("event-1");
        assertThat(accepted.merchantTradeNo()).isEqualTo("trade-1");
        assertThat(accepted.amount()).isEqualByComparingTo(new BigDecimal("88.50"));
        assertThat(uses).hasValue(1);

        var changed = new PaymentNotificationRequest(original.headers(), original.rawBody().replace("event-1", "event-2"));
        assertThatThrownBy(() -> WechatPaySdkCryptography.verifyNotification(trust, changed, decrypt(key, uses), null, null, CLOCK))
                .isInstanceOf(PaymentException.class);
        var wrongSerial = new PaymentNotificationRequest(headers("PUB_KEY_ID_DIFFERENT", original.headers().get("Wechatpay-Signature")),
                original.rawBody());
        assertThatThrownBy(() -> WechatPaySdkCryptography.verifyNotification(trust, wrongSerial, decrypt(key, uses), null, null, CLOCK))
                .isInstanceOf(PaymentException.class);
        assertThat(uses).hasValue(1);
    }

    @Test
    void onlyUsesTheRegisteredOverlapAfterAnAuthenticatedTagFailureAndBeforeItsExpiry() throws Exception {
        var currentUses = new AtomicInteger();
        var oldUses = new AtomicInteger();
        var current = decrypt(key((byte) 2), currentUses);
        var oldKey = key((byte) 7);
        var overlap = decrypt(oldKey, oldUses);
        var request = notification(oldKey, MERCHANT, APP);
        assertThat(WechatPaySdkCryptography.verifyNotification(trust(), request, current, overlap, NOW.plusSeconds(1), CLOCK)
                .providerEventId()).isEqualTo("event-1");
        assertThat(currentUses).hasValue(1);
        assertThat(oldUses).hasValue(1);

        assertThatThrownBy(() -> WechatPaySdkCryptography.verifyNotification(trust(), request, current, overlap, NOW, CLOCK))
                .isInstanceOf(PaymentException.class);
        assertThat(currentUses).hasValue(2);
        assertThat(oldUses).hasValue(1);
    }

    @Test
    void authenticPayloadMustStillMatchTheRegisteredMerchantAndProviderApp() throws Exception {
        var key = key((byte) 9);
        var decrypt = decrypt(key, new AtomicInteger());
        assertThatThrownBy(() -> WechatPaySdkCryptography.verifyNotification(trust(), notification(key, "another-merchant", APP),
                decrypt, null, null, CLOCK)).isInstanceOf(PaymentException.class);
        assertThatThrownBy(() -> WechatPaySdkCryptography.verifyNotification(trust(), notification(key, MERCHANT, "another-app"),
                decrypt, null, null, CLOCK)).isInstanceOf(PaymentException.class);
    }

    @Test
    void outboundSdkSignsWithTheMerchantRsaKeyWithoutADecryptionKey() throws Exception {
        var config = WechatPaySdkCryptography.merchantSigning(MERCHANT, "merchant-serial", merchant.getPrivate(), SERIAL, provider.getPublic());
        String message = "signed launch payload";
        var signature = config.createSigner().sign(message);
        var verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(merchant.getPublic());
        verifier.update(message.getBytes(UTF_8));
        assertThat(verifier.verify(Base64.getDecoder().decode(signature.getSign()))).isTrue();
    }

    private static WechatPaySdkCryptography.NotificationTrust trust() {
        return new WechatPaySdkCryptography.NotificationTrust(MERCHANT, APP, SERIAL, provider.getPublic());
    }

    private static WechatPaySdkCryptography.CallbackDecryption decrypt(byte[] key, AtomicInteger counter) {
        return (aad, nonce, ciphertext) -> {
            counter.incrementAndGet();
            return WechatPaySdkCryptography.decryptAes(key, aad, nonce, ciphertext);
        };
    }

    private static byte[] key(byte value) {
        byte[] key = new byte[32];
        Arrays.fill(key, value);
        return key;
    }

    private static PaymentNotificationRequest notification(byte[] key, String merchantId, String appId) throws Exception {
        String transaction = """
                {"mchid":"%s","appid":"%s","out_trade_no":"trade-1","transaction_id":"tx-1","trade_state":"SUCCESS",
                 "amount":{"total":8850,"currency":"CNY"}}
                """.formatted(merchantId, appId);
        String ciphertext = new AeadAesCipher(key).encrypt(AAD, NONCE, transaction.getBytes(UTF_8));
        String rawBody = """
                {"id":"event-1","resource":{"algorithm":"AEAD_AES_256_GCM","associated_data":"transaction",
                 "nonce":"test-nonce12","ciphertext":"%s"}}
                """.formatted(ciphertext);
        var signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(provider.getPrivate());
        signature.update((TIMESTAMP + "\n" + HEADER_NONCE + "\n" + rawBody + "\n").getBytes(UTF_8));
        return new PaymentNotificationRequest(headers(SERIAL, Base64.getEncoder().encodeToString(signature.sign())), rawBody);
    }

    private static Map<String, String> headers(String serial, String signature) {
        return Map.of("Wechatpay-Serial", serial, "Wechatpay-Nonce", HEADER_NONCE,
                "Wechatpay-Signature", signature, "Wechatpay-Timestamp", TIMESTAMP);
    }
}
