package io.saasforge.externalautomation.adapter.crypto;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class AesGcmExternalCredentialCipherTest {

    @Test
    void encryptsCredentialWithoutReturningPlaintext() {
        AesGcmExternalCredentialCipher cipher = new AesGcmExternalCredentialCipher(
                Base64.getEncoder().encodeToString(new byte[32])
        );

        String ciphertext = cipher.encrypt("{\"password\":\"secret\"}");

        assertThat(ciphertext).doesNotContain("secret");
        assertThat(cipher.decrypt(ciphertext)).isEqualTo("{\"password\":\"secret\"}");
    }
}
