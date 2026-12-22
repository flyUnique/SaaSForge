package io.saasforge.security.crypto;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AesGcmCredentialCipherTest {

    @Test
    void encryptsWithRandomNonceAndDecryptsOnlyWithMatchingAuthenticatedData() {
        AesGcmCredentialCipher cipher = cipher("v1", new IncrementingSecureRandom());
        byte[] authenticatedData = bytes("agent-run|tenant=7|sourceApp=1");
        byte[] plaintext = bytes("{\"passportNo\":\"P123456\",\"name\":\"Ada Chan\"}");

        EncryptedCredential first = cipher.encrypt(authenticatedData, plaintext);
        EncryptedCredential second = cipher.encrypt(authenticatedData, plaintext);

        assertThat(first.keyVersion()).isEqualTo("v1");
        assertThat(Base64.getDecoder().decode(first.nonce())).hasSize(12);
        assertThat(first.nonce()).isNotEqualTo(second.nonce());
        assertThat(first.ciphertext()).isNotEqualTo(second.ciphertext());
        assertThat(cipher.decrypt(authenticatedData, first)).isEqualTo(plaintext);
        assertThatThrownBy(() -> cipher.decrypt(bytes("agent-run|tenant=8|sourceApp=1"), first))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("sensitive payload cannot be decrypted")
                .hasMessageNotContaining("P123456")
                .hasMessageNotContaining(first.ciphertext());
    }

    @Test
    void rejectsWrongKeyUnknownVersionMalformedBase64AndMalformedNonce() {
        AesGcmCredentialCipher cipher = cipher("v1", new IncrementingSecureRandom());
        byte[] authenticatedData = bytes("scope");
        EncryptedCredential encrypted = cipher.encrypt(authenticatedData, bytes("secret"));

        AesGcmCredentialCipher wrongKey = new AesGcmCredentialCipher(
                Map.of("v1", key(9)),
                "v1",
                new IncrementingSecureRandom()
        );

        assertThatThrownBy(() -> wrongKey.decrypt(authenticatedData, encrypted))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("sensitive payload cannot be decrypted");
        assertThatThrownBy(() -> cipher.decrypt(
                authenticatedData,
                new EncryptedCredential(encrypted.ciphertext(), encrypted.nonce(), "missing")
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("sensitive payload key version is unavailable");
        assertThatThrownBy(() -> cipher.decrypt(
                authenticatedData,
                new EncryptedCredential("not-base64", encrypted.nonce(), encrypted.keyVersion())
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("sensitive payload cannot be decrypted");
        assertThatThrownBy(() -> cipher.decrypt(
                authenticatedData,
                new EncryptedCredential(encrypted.ciphertext(), Base64.getEncoder().encodeToString(new byte[11]), encrypted.keyVersion())
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("sensitive payload cannot be decrypted");
    }

    @Test
    void copiesKeysDefensivelyAndValidatesKeyMaterial() {
        byte[] originalKey = key(1);
        Map<String, byte[]> keys = new LinkedHashMap<>();
        keys.put("v1", originalKey);
        AesGcmCredentialCipher cipher = new AesGcmCredentialCipher(
                keys,
                "v1",
                new IncrementingSecureRandom()
        );
        Arrays.fill(originalKey, (byte) 9);
        keys.put("v1", key(9));

        EncryptedCredential encrypted = cipher.encrypt(bytes("aad"), bytes("secret"));

        assertThat(cipher.decrypt(bytes("aad"), encrypted)).isEqualTo(bytes("secret"));
        assertThatThrownBy(() -> new AesGcmCredentialCipher(
                Map.of("v1", new byte[31]),
                "v1",
                new IncrementingSecureRandom()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("sensitive payload key must be 32 bytes");
        assertThatThrownBy(() -> new AesGcmCredentialCipher(
                Map.of("v1", key(1)),
                "v2",
                new IncrementingSecureRandom()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("active sensitive payload key version is unavailable");
    }

    @Test
    void decryptsOldKeyVersionAndEncryptsWithActiveKeyVersion() {
        Map<String, byte[]> keys = keys();
        AesGcmCredentialCipher previousKeyCipher = new AesGcmCredentialCipher(
                keys,
                "v1",
                new IncrementingSecureRandom()
        );
        AesGcmCredentialCipher currentCipher = new AesGcmCredentialCipher(
                keys,
                "v2",
                new IncrementingSecureRandom()
        );

        EncryptedCredential previous = previousKeyCipher.encrypt(bytes("aad"), bytes("previous key secret"));
        EncryptedCredential current = currentCipher.encrypt(bytes("aad"), bytes("current secret"));

        assertThat(previous.keyVersion()).isEqualTo("v1");
        assertThat(current.keyVersion()).isEqualTo("v2");
        assertThat(currentCipher.decrypt(bytes("aad"), previous)).isEqualTo(bytes("previous key secret"));
    }

    private static AesGcmCredentialCipher cipher(String activeKeyVersion, SecureRandom secureRandom) {
        return new AesGcmCredentialCipher(keys(), activeKeyVersion, secureRandom);
    }

    private static Map<String, byte[]> keys() {
        Map<String, byte[]> keys = new LinkedHashMap<>();
        keys.put("v1", key(1));
        keys.put("v2", key(2));
        return keys;
    }

    private static byte[] key(int seed) {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) seed);
        return key;
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static final class IncrementingSecureRandom extends SecureRandom {

        private byte next = 1;

        @Override
        public void nextBytes(byte[] bytes) {
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = next++;
            }
        }
    }
}
