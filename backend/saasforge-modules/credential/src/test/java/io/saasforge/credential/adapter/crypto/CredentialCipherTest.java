package io.saasforge.credential.adapter.crypto;

import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialCipherTest {
    private final CredentialScope scope = new CredentialScope(10L, 20L);
    private final KeyringCredentialCipher cipher = new KeyringCredentialCipher(Map.of("v1", new byte[32]), "v1");

    @Test
    void encryptsWithRandomNoncesAndAuthenticatedIdentity() {
        byte[] plain = "synthetic-private-material".getBytes(StandardCharsets.UTF_8);
        var first = cipher.encrypt(scope, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, plain);
        var second = cipher.encrypt(scope, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, plain);
        assertThat(first.nonce()).isNotEqualTo(second.nonce());
        assertThat(first.ciphertext()).doesNotContain("synthetic-private-material");
        assertThat(cipher.decrypt(scope, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, first)).isEqualTo(plain);
    }

    @Test
    void refusesCiphertextMovedAcrossScopeVersionTypeOrPurpose() {
        var value = cipher.encrypt(scope, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, new byte[]{1, 2, 3});
        assertThatThrownBy(() -> cipher.decrypt(new CredentialScope(11L, 20L), 301L, 1L,
                "API_KEY", CredentialPurpose.LONG_TERM, value)).hasMessageContaining("CREDENTIAL_DECRYPTION_FAILED");
        assertThatThrownBy(() -> cipher.decrypt(new CredentialScope(10L, 21L), 301L, 1L,
                "API_KEY", CredentialPurpose.LONG_TERM, value)).hasMessageContaining("CREDENTIAL_DECRYPTION_FAILED");
        assertThatThrownBy(() -> cipher.decrypt(scope, 302L, 1L,
                "API_KEY", CredentialPurpose.LONG_TERM, value)).hasMessageContaining("CREDENTIAL_DECRYPTION_FAILED");
        assertThatThrownBy(() -> cipher.decrypt(scope, 301L, 2L,
                "API_KEY", CredentialPurpose.LONG_TERM, value)).hasMessageContaining("CREDENTIAL_DECRYPTION_FAILED");
        assertThatThrownBy(() -> cipher.decrypt(scope, 301L, 1L,
                "BEARER_TOKEN", CredentialPurpose.LONG_TERM, value)).hasMessageContaining("CREDENTIAL_DECRYPTION_FAILED");
        assertThatThrownBy(() -> cipher.decrypt(scope, 301L, 1L,
                "API_KEY", CredentialPurpose.OAUTH_ACCESS_TOKEN, value)).hasMessageContaining("CREDENTIAL_DECRYPTION_FAILED");
    }

    @Test
    void readsAnEnvelopeWrittenWithTheOriginalTenantAad() {
        var keyring = new AesGcmCredentialCipher(Map.of("v1", new byte[32]), "v1", new SecureRandom());
        byte[] originalAad = "credential:v1|10|20|301|1|API_KEY|LONG_TERM".getBytes(StandardCharsets.UTF_8);
        var historical = keyring.encrypt(originalAad, new byte[]{1, 2, 3});
        assertThat(cipher.decrypt(scope, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, historical))
                .containsExactly(1, 2, 3);
    }

    @Test
    void authenticatesSharedOwnerSeparatelyFromTenantOwners() {
        var app = CredentialScope.app(10L);
        var global = CredentialScope.global();
        var appEnvelope = cipher.encrypt(app, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, new byte[]{1});
        var globalEnvelope = cipher.encrypt(global, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, new byte[]{2});
        assertThat(cipher.decrypt(app, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, appEnvelope)).containsExactly(1);
        assertThat(cipher.decrypt(global, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, globalEnvelope)).containsExactly(2);
        for (var other : java.util.List.of(scope, CredentialScope.app(11L), global)) {
            assertThatThrownBy(() -> cipher.decrypt(other, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, appEnvelope))
                    .hasMessageContaining("CREDENTIAL_DECRYPTION_FAILED");
        }
        assertThatThrownBy(() -> cipher.decrypt(app, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, globalEnvelope))
                .hasMessageContaining("CREDENTIAL_DECRYPTION_FAILED");
    }

    @Test
    void missingKeyringAndRetiredKeyFailClosed() {
        var value = cipher.encrypt(scope, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, new byte[]{1});
        assertThatThrownBy(() -> new KeyringCredentialCipher(Map.of("v2", new byte[32]), "v2")
                .decrypt(scope, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, value))
                .hasMessageContaining("CREDENTIAL_DECRYPTION_FAILED");
        assertThatThrownBy(() -> KeyringCredentialCipher.unavailable()
                .encrypt(scope, 301L, 1L, "API_KEY", CredentialPurpose.LONG_TERM, new byte[]{1}))
                .hasMessageContaining("CREDENTIAL_KEYRING_UNAVAILABLE");
        assertThatThrownBy(() -> new KeyringCredentialCipher(Map.of("v1", new byte[16]), "v1"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
