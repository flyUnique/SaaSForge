package io.saasforge.notification.adapter.crypto;

import io.saasforge.notification.port.EncryptedMessageChannelCredential;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AesGcmMessageChannelCredentialCipherTest {

    private static final String ACTIVE_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String LEGACY_KEY = "YWJjZGVmMDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODk=";

    @Test
    void encryptsAndDecryptsWithActiveKey() {
        AesGcmMessageChannelCredentialCipher cipher = new AesGcmMessageChannelCredentialCipher(
                "v2",
                ACTIVE_KEY,
                Map.of()
        );

        EncryptedMessageChannelCredential encrypted = cipher.encrypt("webhook=secret-token");

        assertThat(encrypted.keyVersion()).isEqualTo("v2");
        assertThat(encrypted.ciphertext()).doesNotContain("secret-token");
        assertThat(cipher.decrypt(encrypted)).isEqualTo("webhook=secret-token");
    }

    @Test
    void decryptsPreviousKeyAndEncryptsWithActiveKey() {
        AesGcmMessageChannelCredentialCipher previousKeyCipher = new AesGcmMessageChannelCredentialCipher(
                "v1",
                LEGACY_KEY,
                Map.of()
        );
        EncryptedMessageChannelCredential previousCredential = previousKeyCipher.encrypt("payload");
        AesGcmMessageChannelCredentialCipher currentCipher = new AesGcmMessageChannelCredentialCipher(
                "v2",
                ACTIVE_KEY,
                Map.of("v1", LEGACY_KEY)
        );

        assertThat(currentCipher.decrypt(previousCredential)).isEqualTo("payload");
        assertThat(currentCipher.encrypt("next").keyVersion()).isEqualTo("v2");
    }
}
