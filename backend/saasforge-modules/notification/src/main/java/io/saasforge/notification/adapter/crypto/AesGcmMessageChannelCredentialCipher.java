package io.saasforge.notification.adapter.crypto;

import io.saasforge.notification.port.EncryptedMessageChannelCredential;
import io.saasforge.notification.port.MessageChannelCredentialCipher;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class AesGcmMessageChannelCredentialCipher implements MessageChannelCredentialCipher {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_LENGTH_BITS = 128;

    private final String activeKeyVersion;
    private final Map<String, SecretKeySpec> keys;
    private final SecureRandom secureRandom = new SecureRandom();

    public AesGcmMessageChannelCredentialCipher(
            String activeKeyVersion,
            String activeBase64Key,
            Map<String, String> decryptionBase64Keys
    ) {
        if (activeKeyVersion == null || activeKeyVersion.isBlank()) {
            throw new IllegalArgumentException("message channel credential activeKeyVersion must not be blank");
        }
        this.activeKeyVersion = activeKeyVersion.trim();
        Map<String, SecretKeySpec> values = new LinkedHashMap<>();
        values.put(this.activeKeyVersion, key(activeBase64Key));
        Objects.requireNonNull(decryptionBase64Keys, "decryptionBase64Keys must not be null").forEach((version, key) -> {
            if (version == null || version.isBlank()) {
                throw new IllegalArgumentException("message channel credential decryption key version must not be blank");
            }
            String normalizedVersion = version.trim();
            if (values.containsKey(normalizedVersion)) {
                throw new IllegalArgumentException("message channel credential decryption key must not redefine active version");
            }
            values.put(normalizedVersion, key(key));
        });
        this.keys = Map.copyOf(values);
    }

    @Override
    public EncryptedMessageChannelCredential encrypt(String plaintext) {
        Objects.requireNonNull(plaintext, "plaintext must not be null");
        byte[] iv = new byte[IV_LENGTH];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keys.get(activeKeyVersion), new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return new EncryptedMessageChannelCredential(
                    Base64.getUrlEncoder().withoutPadding().encodeToString(iv)
                            + "."
                            + Base64.getUrlEncoder().withoutPadding().encodeToString(encrypted),
                    activeKeyVersion
            );
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("failed to encrypt message channel credential", exception);
        }
    }

    @Override
    public String decrypt(EncryptedMessageChannelCredential credential) {
        Objects.requireNonNull(credential, "credential must not be null");
        SecretKeySpec key = keys.get(credential.keyVersion());
        if (key == null) {
            throw new IllegalArgumentException("message channel credential key version is unavailable");
        }
        String[] parts = credential.ciphertext().split("\\.", -1);
        if (parts.length != 2) {
            throw new IllegalArgumentException("message channel credential ciphertext is malformed");
        }
        try {
            byte[] iv = Base64.getUrlDecoder().decode(parts[0]);
            byte[] encrypted = Base64.getUrlDecoder().decode(parts[1]);
            if (iv.length != IV_LENGTH) {
                throw new IllegalArgumentException("message channel credential ciphertext has invalid IV");
            }
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException exception) {
            throw new IllegalArgumentException("message channel credential ciphertext cannot be decrypted", exception);
        }
    }

    private static SecretKeySpec key(String base64Key) {
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(Objects.requireNonNull(base64Key, "base64Key must not be null"));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("message channel credential encryption key must be Base64", exception);
        }
        if (keyBytes.length != 32) {
            throw new IllegalArgumentException("message channel credential encryption key must decode to 32 bytes");
        }
        return new SecretKeySpec(keyBytes, "AES");
    }
}
