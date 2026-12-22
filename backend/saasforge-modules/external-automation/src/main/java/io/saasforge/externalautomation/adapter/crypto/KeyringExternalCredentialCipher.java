package io.saasforge.externalautomation.adapter.crypto;

import io.saasforge.externalautomation.port.ExternalCredentialCipher;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Version-aware credential cipher: new values use the active key while persisted versions remain readable. */
public final class KeyringExternalCredentialCipher implements ExternalCredentialCipher {

    private final String activeKeyVersion;
    private final Map<String, AesGcmExternalCredentialCipher> ciphers;

    public KeyringExternalCredentialCipher(String activeKeyVersion, String activeKey, Map<String, String> decryptionKeys) {
        if (activeKeyVersion == null || activeKeyVersion.isBlank()) {
            throw new IllegalArgumentException("activeKeyVersion must not be blank");
        }
        this.activeKeyVersion = activeKeyVersion;
        Map<String, AesGcmExternalCredentialCipher> values = new LinkedHashMap<>();
        values.put(activeKeyVersion, new AesGcmExternalCredentialCipher(activeKey));
        Objects.requireNonNull(decryptionKeys, "decryptionKeys must not be null").forEach((version, key) -> {
            if (version == null || version.isBlank()) {
                throw new IllegalArgumentException("credential decryption key version must not be blank");
            }
            if (values.containsKey(version)) {
                throw new IllegalArgumentException("credential decryption key must not redefine the active version");
            }
            values.put(version, new AesGcmExternalCredentialCipher(key));
        });
        this.ciphers = Map.copyOf(values);
    }

    @Override
    public String encrypt(String plaintext) {
        return ciphers.get(activeKeyVersion).encrypt(plaintext);
    }

    @Override
    public String activeKeyVersion() {
        return activeKeyVersion;
    }

    @Override
    public String decrypt(String ciphertext, String keyVersion) {
        AesGcmExternalCredentialCipher cipher = ciphers.get(Objects.requireNonNull(keyVersion, "keyVersion must not be null"));
        if (cipher == null) {
            throw new IllegalArgumentException("external credential key version is unavailable: " + keyVersion);
        }
        return cipher.decrypt(ciphertext);
    }
}
