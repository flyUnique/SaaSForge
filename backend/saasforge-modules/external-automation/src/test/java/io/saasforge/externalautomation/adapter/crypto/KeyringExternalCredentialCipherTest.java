package io.saasforge.externalautomation.adapter.crypto;

import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KeyringExternalCredentialCipherTest {

    @Test
    void decryptsOldCredentialWithPersistedVersionAfterRotation() {
        String v1 = key((byte) 1);
        String v2 = key((byte) 2);
        KeyringExternalCredentialCipher beforeRotation = new KeyringExternalCredentialCipher("v1", v1, Map.of());
        String oldCiphertext = beforeRotation.encrypt("old-password");
        KeyringExternalCredentialCipher afterRotation = new KeyringExternalCredentialCipher("v2", v2, Map.of("v1", v1));

        assertThat(afterRotation.decrypt(oldCiphertext, "v1")).isEqualTo("old-password");
        assertThat(afterRotation.decrypt(afterRotation.encrypt("new-password"), "v2")).isEqualTo("new-password");
        assertThatThrownBy(() -> afterRotation.decrypt(oldCiphertext, "v0"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unavailable");
    }

    private static String key(byte firstByte) {
        byte[] key = new byte[32];
        key[0] = firstByte;
        return Base64.getEncoder().encodeToString(key);
    }
}
