package io.saasforge.externalautomation.adapter.crypto;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

public final class AesGcmExternalCredentialCipher {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_LENGTH_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom secureRandom = new SecureRandom();

    public AesGcmExternalCredentialCipher(String base64Key) {
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(Objects.requireNonNull(base64Key, "base64Key must not be null"));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("external automation encryption key must be Base64", ex);
        }
        if (keyBytes.length != 32) {
            throw new IllegalArgumentException("external automation encryption key must decode to 32 bytes");
        }
        key = new SecretKeySpec(keyBytes, "AES");
    }

    public String encrypt(String plaintext) {
        return encrypt(plaintext, null);
    }

    public String encrypt(String plaintext, byte[] authenticatedData) {
        Objects.requireNonNull(plaintext, "plaintext must not be null");
        byte[] iv = new byte[IV_LENGTH];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            if (authenticatedData != null) cipher.updateAAD(authenticatedData);
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(iv)
                    + "."
                    + Base64.getUrlEncoder().withoutPadding().encodeToString(encrypted);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("failed to encrypt external credential", ex);
        }
    }

    public String decrypt(String ciphertext) {
        Objects.requireNonNull(ciphertext, "ciphertext must not be null");
        String[] parts = ciphertext.split("\\.", -1);
        if (parts.length != 2) {
            throw new IllegalArgumentException("external credential ciphertext is malformed");
        }
        try {
            byte[] iv = Base64.getUrlDecoder().decode(parts[0]);
            byte[] encrypted = Base64.getUrlDecoder().decode(parts[1]);
            if (iv.length != IV_LENGTH) {
                throw new IllegalArgumentException("external credential ciphertext has invalid IV");
            }
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            if (ex instanceof IllegalArgumentException illegalArgumentException) {
                throw illegalArgumentException;
            }
            throw new IllegalArgumentException("external credential ciphertext cannot be decrypted", ex);
        }
    }
}
