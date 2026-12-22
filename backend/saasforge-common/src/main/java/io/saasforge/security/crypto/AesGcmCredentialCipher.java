package io.saasforge.security.crypto;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** AES-GCM for keys, passwords, tokens and authentication credentials only. */
public final class AesGcmCredentialCipher {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String KEY_ALGORITHM = "AES";
    private static final int AES_256_KEY_BYTES = 32;
    private static final int GCM_NONCE_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    private final Map<String, byte[]> keysByVersion;
    private final String activeKeyVersion;
    private final SecureRandom secureRandom;

    public AesGcmCredentialCipher(
            Map<String, byte[]> keysByVersion,
            String activeKeyVersion,
            SecureRandom secureRandom
    ) {
        this.keysByVersion = copyKeys(keysByVersion);
        this.activeKeyVersion = requireText(activeKeyVersion, "activeKeyVersion");
        if (!this.keysByVersion.containsKey(this.activeKeyVersion)) {
            throw new IllegalArgumentException("active sensitive payload key version is unavailable");
        }
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom must not be null");
    }

    public EncryptedCredential encrypt(byte[] authenticatedData, byte[] plaintext) {
        Objects.requireNonNull(authenticatedData, "authenticatedData must not be null");
        Objects.requireNonNull(plaintext, "plaintext must not be null");
        byte[] authenticatedDataCopy = copyBytes(authenticatedData, "authenticatedData");
        byte[] plaintextCopy = copyBytes(plaintext, "plaintext");
        byte[] nonce = new byte[GCM_NONCE_BYTES];
        byte[] ciphertext = null;
        byte[] keyMaterial = null;
        try {
            secureRandom.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            keyMaterial = keyMaterial(activeKeyVersion);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyMaterial, KEY_ALGORITHM), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(authenticatedDataCopy);
            ciphertext = cipher.doFinal(plaintextCopy);
            return new EncryptedCredential(
                    Base64.getEncoder().encodeToString(ciphertext),
                    Base64.getEncoder().encodeToString(nonce),
                    activeKeyVersion
            );
        } catch (GeneralSecurityException ex) {
            throw new IllegalArgumentException("sensitive payload cannot be encrypted", ex);
        } finally {
            wipe(authenticatedDataCopy);
            wipe(plaintextCopy);
            wipe(nonce);
            wipe(ciphertext);
            wipe(keyMaterial);
        }
    }

    public byte[] decrypt(byte[] authenticatedData, EncryptedCredential encrypted) {
        Objects.requireNonNull(authenticatedData, "authenticatedData must not be null");
        Objects.requireNonNull(encrypted, "encrypted must not be null");
        byte[] authenticatedDataCopy = copyBytes(authenticatedData, "authenticatedData");
        if (!keysByVersion.containsKey(encrypted.keyVersion())) {
            wipe(authenticatedDataCopy);
            throw new IllegalArgumentException("sensitive payload key version is unavailable");
        }
        byte[] nonce = null;
        byte[] ciphertext = null;
        byte[] plaintext = null;
        byte[] keyMaterial = null;
        boolean success = false;
        try {
            nonce = Base64.getDecoder().decode(encrypted.nonce());
            if (nonce.length != GCM_NONCE_BYTES) {
                throw cannotDecrypt();
            }
            ciphertext = Base64.getDecoder().decode(encrypted.ciphertext());
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            keyMaterial = keyMaterial(encrypted.keyVersion());
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyMaterial, KEY_ALGORITHM), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(authenticatedDataCopy);
            plaintext = cipher.doFinal(ciphertext);
            success = true;
            return plaintext;
        } catch (AEADBadTagException ex) {
            throw cannotDecrypt();
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw cannotDecrypt();
        } finally {
            wipe(authenticatedDataCopy);
            wipe(nonce);
            wipe(ciphertext);
            wipe(keyMaterial);
            if (!success) {
                wipe(plaintext);
            }
        }
    }

    private byte[] keyMaterial(String keyVersion) {
        byte[] key = keysByVersion.get(keyVersion);
        if (key == null) {
            throw new IllegalArgumentException("sensitive payload key version is unavailable");
        }
        return Arrays.copyOf(key, key.length);
    }

    private static Map<String, byte[]> copyKeys(Map<String, byte[]> source) {
        if (source == null || source.isEmpty()) {
            throw new IllegalArgumentException("sensitive payload keys must not be empty");
        }
        Map<String, byte[]> copied = new LinkedHashMap<>();
        source.forEach((keyVersion, keyValue) -> copied.put(requireText(keyVersion, "keyVersion"), copyKey(keyValue)));
        return Map.copyOf(copied);
    }

    private static byte[] copyKey(byte[] keyValue) {
        Objects.requireNonNull(keyValue, "keyValue must not be null");
        if (keyValue.length != AES_256_KEY_BYTES) {
            throw new IllegalArgumentException("sensitive payload key must be 32 bytes");
        }
        return Arrays.copyOf(keyValue, keyValue.length);
    }

    private static byte[] copyBytes(byte[] source, String fieldName) {
        Objects.requireNonNull(source, fieldName + " must not be null");
        return Arrays.copyOf(source, source.length);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static IllegalArgumentException cannotDecrypt() {
        return new IllegalArgumentException("sensitive payload cannot be decrypted");
    }

    private static void wipe(byte[] value) {
        if (value != null) {
            Arrays.fill(value, (byte) 0);
        }
    }
}
