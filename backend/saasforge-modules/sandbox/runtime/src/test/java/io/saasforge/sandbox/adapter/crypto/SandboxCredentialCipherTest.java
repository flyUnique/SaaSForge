package io.saasforge.sandbox.adapter.crypto;

import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.security.crypto.EncryptedCredential;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxCredentialCipherTest {
    @Test
    void encryptedPayloadAuthenticatesPurposeIdentityAndContent() {
        var cipher = TestSandboxProtectorFactory.cipher();
        byte[] plaintext = "credential-secret".getBytes(StandardCharsets.UTF_8);
        EncryptedCredential payload = cipher.encrypt(plaintext, "SESSION", "tenant-1", "app-2", "sandbox-3");
        assertThat(payload.ciphertext()).doesNotContain("credential-secret");
        assertThat(cipher.decrypt(payload, "SESSION", "tenant-1", "app-2", "sandbox-3")).isEqualTo(plaintext);
        assertThatThrownBy(() -> cipher.decrypt(payload, "BINDING", "tenant-1", "app-2", "sandbox-3"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cipher.decrypt(payload, "SESSION", "tenant-1", "app-4", "sandbox-3"))
                .isInstanceOf(IllegalArgumentException.class);
        String altered = (payload.ciphertext().startsWith("A") ? "B" : "A") + payload.ciphertext().substring(1);
        var tampered = new EncryptedCredential(altered, payload.nonce(), payload.keyVersion());
        assertThatThrownBy(() -> cipher.decrypt(tampered, "SESSION", "tenant-1", "app-2", "sandbox-3"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void configuredKeyVersionsSupportRotationWithoutReencryptingStoredMaterial() {
        byte[] firstKey = new byte[32];
        byte[] secondKey = new byte[32];
        secondKey[0] = 1;
        var first = new SandboxCredentialCipher(new AesGcmCredentialCipher(Map.of("v1", firstKey), "v1", new SecureRandom()));
        var rotated = new SandboxCredentialCipher(new AesGcmCredentialCipher(Map.of("v1", firstKey, "v2", secondKey), "v2", new SecureRandom()));
        EncryptedCredential stored = first.encrypt("secret".getBytes(StandardCharsets.UTF_8), "SESSION", "1");
        assertThat(new String(rotated.decrypt(stored, "SESSION", "1"), StandardCharsets.UTF_8)).isEqualTo("secret");
        assertThat(rotated.encrypt("new".getBytes(StandardCharsets.UTF_8), "SESSION", "1")).extracting(EncryptedCredential::keyVersion).isEqualTo("v2");
    }
}
