package io.saasforge.dataexchange.adapter.crypto;

import io.saasforge.dataexchange.application.port.EncryptedSecret;
import io.saasforge.dataexchange.application.port.ExchangeSecretCipherException;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.application.port.SecretPlaintext;
import io.saasforge.metadata.MetadataScope;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AesGcmExchangeSecretCipherTest {

    private static final String KEY_VERSION = "key-2026-07";

    @Test
    void unconfiguredKeyringAllowsFoundationAssemblyAndRejectsSecretOperations() {
        try (var cipher = new AesGcmExchangeSecretCipher(Map.of(), null, new SecureRandom());
             var plaintext = secret()) {
            var exception = assertThrows(ExchangeSecretCipherException.class,
                    () -> cipher.encrypt(plaintext, tenantContext(101L, 201L, 301L)));
            assertEquals("exchange secret keyring is not configured", exception.getMessage());
        }
    }

    @Test
    void aadUsesCurrentVersionAndCompleteOwnerCoordinates() {
        var context = new SecretContext(11L, 12L, io.saasforge.metadata.MetadataOwner.app(101L));
        assertEquals("{\"aadVersion\":2,\"appId\":\"101\",\"dataSourceId\":\"11\",\"metadataScope\":\"APP\",\"tenantId\":null,\"versionId\":\"12\"}",
                new String(context.aad(), StandardCharsets.UTF_8));
    }

    @Test
    void authenticatesAppAndPreservesLargeIdsAsStrings() {
        var owner = io.saasforge.metadata.MetadataOwner.tenant(9007199254740993L, 9007199254740995L);
        assertTrue(new String(new SecretContext(11L, 12L, owner).aad(), StandardCharsets.UTF_8)
                .contains("\"appId\":\"9007199254740993\""));
        assertTrue(new String(new SecretContext(11L, 12L, owner).aad(), StandardCharsets.UTF_8)
                .contains("\"tenantId\":\"9007199254740995\""));
        try (var cipher = cipher(key((byte) 11)); var plaintext = secret()) {
            var encrypted = cipher.encrypt(plaintext, tenantContext(101L, 201L, 301L));
            assertThrows(ExchangeSecretCipherException.class, () -> cipher.decrypt(encrypted,
                    new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.tenant(102L, 301L))));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new SecretContext(11L, 12L, io.saasforge.metadata.MetadataOwner.global()));
    }

    @Test
    void rejectsAuthenticLegacyAadEnvelopeWithoutFallback() throws Exception {
        byte[] username = "test-user".getBytes(StandardCharsets.UTF_8);
        byte[] password = "test-password".getBytes(StandardCharsets.UTF_8);
        byte[] serialized = java.nio.ByteBuffer.allocate(12 + username.length + password.length)
                .putInt(username.length).put(username).putInt(password.length).put(password).putInt(0).array();
        byte[] iv = new byte[12];
        var legacy = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        legacy.init(javax.crypto.Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(key((byte) 11), "AES"),
                new javax.crypto.spec.GCMParameterSpec(128, iv));
        legacy.updateAAD("101|201|TENANT|301".getBytes(StandardCharsets.UTF_8));
        var envelope = new EncryptedSecret(Base64.getEncoder().encodeToString(legacy.doFinal(serialized)),
                Base64.getEncoder().encodeToString(iv), KEY_VERSION);
        try (var cipher = cipher(key((byte) 11))) {
            var rejected = assertThrows(ExchangeSecretCipherException.class,
                    () -> cipher.decrypt(envelope, tenantContext(101L, 201L, 301L)));
            assertTrue(rejected.getCause() instanceof javax.crypto.AEADBadTagException);
        } finally {
            Arrays.fill(serialized, (byte) 0);
            Arrays.fill(password, (byte) 0);
        }
    }

    @Test
    void encryptsAndDecryptsWithRandomTwelveByteIvAndExactContext() {
        SecretContext context = tenantContext(101L, 201L, 301L);
        char[] password = "test-password".toCharArray();
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("clientCertificateAlias", "test-alias");

        try (AesGcmExchangeSecretCipher cipher = cipher(key((byte) 7));
             SecretPlaintext plaintext = new SecretPlaintext("test-user", password, properties)) {
            EncryptedSecret first = cipher.encrypt(plaintext, context);
            EncryptedSecret second = cipher.encrypt(plaintext, context);

            assertEquals(12, Base64.getDecoder().decode(first.iv()).length);
            assertFalse(first.ciphertext().equals(second.ciphertext()));
            assertFalse(first.iv().equals(second.iv()));
            assertFalse(first.toString().contains(first.ciphertext()));
            assertFalse(first.toString().contains(first.iv()));

            try (SecretPlaintext decrypted = cipher.decrypt(first, context)) {
                char[] decryptedPassword = decrypted.passwordCopy();
                try {
                    assertEquals("test-user", decrypted.username());
                    assertTrue(Arrays.equals(password, decryptedPassword));
                    assertEquals(properties, decrypted.sensitiveProperties());
                    assertFalse(decrypted.toString().contains("test-user"));
                    assertFalse(decrypted.toString().contains("test-password"));
                    assertFalse(decrypted.toString().contains("test-alias"));
                } finally {
                    Arrays.fill(decryptedPassword, '\0');
                }
            }
        }
    }

    @Test
    void rejectsTamperingAndEveryContextRelocation() {
        SecretContext original = tenantContext(101L, 201L, 301L);
        try (AesGcmExchangeSecretCipher cipher = cipher(key((byte) 11));
             SecretPlaintext plaintext = secret()) {
            EncryptedSecret encrypted = cipher.encrypt(plaintext, original);
            byte[] ciphertext = Base64.getDecoder().decode(encrypted.ciphertext());
            ciphertext[0] ^= 1;
            EncryptedSecret tampered = new EncryptedSecret(
                    Base64.getEncoder().encodeToString(ciphertext),
                    encrypted.iv(),
                    encrypted.keyVersion()
            );

            assertThrows(ExchangeSecretCipherException.class, () -> cipher.decrypt(tampered, original));
            assertThrows(ExchangeSecretCipherException.class, () -> cipher.decrypt(
                    encrypted,
                    tenantContext(102L, 201L, 301L)
            ));
            assertThrows(ExchangeSecretCipherException.class, () -> cipher.decrypt(
                    encrypted,
                    tenantContext(101L, 202L, 301L)
            ));
            assertThrows(ExchangeSecretCipherException.class, () -> cipher.decrypt(
                    encrypted,
                    tenantContext(101L, 201L, 302L)
            ));
            assertThrows(ExchangeSecretCipherException.class, () -> cipher.decrypt(
                    encrypted,
                    new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.app(101L))
            ));
        }
    }

    @Test
    void rejectsMalformedEnvelopeUnknownKeyAndInvalidKeyring() {
        byte[] validKey = key((byte) 13);
        try (AesGcmExchangeSecretCipher cipher = cipher(validKey);
             SecretPlaintext plaintext = secret()) {
            EncryptedSecret encrypted = cipher.encrypt(plaintext, tenantContext(101L, 201L, 301L));

            assertThrows(ExchangeSecretCipherException.class, () -> cipher.decrypt(
                    new EncryptedSecret("not-base64!", encrypted.iv(), KEY_VERSION),
                    tenantContext(101L, 201L, 301L)
            ));
            assertThrows(ExchangeSecretCipherException.class, () -> cipher.decrypt(
                    new EncryptedSecret(encrypted.ciphertext(), "AA==", KEY_VERSION),
                    tenantContext(101L, 201L, 301L)
            ));
            assertThrows(ExchangeSecretCipherException.class, () -> cipher.decrypt(
                    new EncryptedSecret(encrypted.ciphertext(), encrypted.iv(), "unknown-key"),
                    tenantContext(101L, 201L, 301L)
            ));
        }

        assertThrows(IllegalArgumentException.class, () -> new AesGcmExchangeSecretCipher(
                Map.of(),
                KEY_VERSION,
                new SecureRandom()
        ));
        assertThrows(IllegalArgumentException.class, () -> new AesGcmExchangeSecretCipher(
                Map.of(KEY_VERSION, new byte[16]),
                KEY_VERSION,
                new SecureRandom()
        ));
        assertThrows(IllegalArgumentException.class, () -> new AesGcmExchangeSecretCipher(
                Map.of(KEY_VERSION, key((byte) 3)),
                "missing-key",
                new SecureRandom()
        ));
    }

    @Test
    void rejectsOversizedOrMalformedBase64EnvelopeBeforeDecoding() {
        SecretContext context = tenantContext(101L, 201L, 301L);
        try (AesGcmExchangeSecretCipher cipher = cipher(key((byte) 15));
             SecretPlaintext plaintext = secret()) {
            EncryptedSecret encrypted = cipher.encrypt(plaintext, context);

            assertInvalidEnvelope(cipher, context, new EncryptedSecret(
                    "A".repeat(1_398_108),
                    encrypted.iv(),
                    KEY_VERSION
            ));
            assertInvalidEnvelope(cipher, context, new EncryptedSecret(
                    encrypted.ciphertext(),
                    "A".repeat(20),
                    KEY_VERSION
            ));
            assertInvalidEnvelope(cipher, context, new EncryptedSecret(
                    "A".repeat(20) + "=AAA",
                    encrypted.iv(),
                    KEY_VERSION
            ));
        }
    }

    @Test
    void wipesEarlierOwnedKeyCopiesWhenALaterKeyIsInvalid() {
        AtomicReference<byte[]> earlierOwnedCopy = new AtomicReference<>();
        Map<String, byte[]> invalidKeyring = new LinkedHashMap<>() {
            @Override
            public void forEach(BiConsumer<? super String, ? super byte[]> action) {
                action.accept(KEY_VERSION, key((byte) 19));
                captureOwnedKeyCopy(action, earlierOwnedCopy);
                action.accept("invalid-later-key", new byte[16]);
            }
        };

        assertThrows(IllegalArgumentException.class, () -> new AesGcmExchangeSecretCipher(
                invalidKeyring,
                KEY_VERSION,
                new SecureRandom()
        ));
        assertTrue(allZero(earlierOwnedCopy.get()));
    }

    @Test
    void ownsDefensiveCopiesAndWipesOwnedPasswordAndKeyMaterial() throws Exception {
        byte[] sourceKey = key((byte) 17);
        char[] sourcePassword = "test-password".toCharArray();
        Map<String, String> sourceProperties = new LinkedHashMap<>();
        sourceProperties.put("clientCertificateAlias", "test-alias");
        AesGcmExchangeSecretCipher cipher = cipher(sourceKey);
        SecretPlaintext plaintext = new SecretPlaintext("test-user", sourcePassword, sourceProperties);

        Arrays.fill(sourceKey, (byte) 0);
        Arrays.fill(sourcePassword, '\0');
        sourceProperties.clear();
        char[] firstCopy = plaintext.passwordCopy();
        firstCopy[0] = 'X';
        char[] secondCopy = plaintext.passwordCopy();
        assertFalse(firstCopy[0] == secondCopy[0]);
        assertEquals(1, plaintext.sensitiveProperties().size());

        plaintext.close();
        assertThrows(IllegalStateException.class, plaintext::passwordCopy);
        assertTrue(allZero(passwordField(plaintext)));

        cipher.close();
        assertThrows(IllegalStateException.class, () -> cipher.encrypt(secret(), tenantContext(1L, 2L, 3L)));
        assertTrue(allZero(firstKey(cipher)));

        Arrays.fill(firstCopy, '\0');
        Arrays.fill(secondCopy, '\0');
    }

    private AesGcmExchangeSecretCipher cipher(byte[] key) {
        return new AesGcmExchangeSecretCipher(
                Map.of(KEY_VERSION, key),
                KEY_VERSION,
                new SecureRandom()
        );
    }

    private void assertInvalidEnvelope(
            AesGcmExchangeSecretCipher cipher,
            SecretContext context,
            EncryptedSecret encryptedSecret
    ) {
        ExchangeSecretCipherException exception = assertThrows(
                ExchangeSecretCipherException.class,
                () -> cipher.decrypt(encryptedSecret, context)
        );
        assertEquals("exchange secret envelope is invalid", exception.getMessage());
    }

    private void captureOwnedKeyCopy(
            BiConsumer<? super String, ? super byte[]> action,
            AtomicReference<byte[]> destination
    ) {
        try {
            for (Field field : action.getClass().getDeclaredFields()) {
                field.setAccessible(true);
                Object captured = field.get(action);
                if (captured instanceof Map<?, ?> capturedMap
                        && capturedMap.get(KEY_VERSION) instanceof byte[] copiedKey) {
                    destination.set(copiedKey);
                    break;
                }
            }
        } catch (IllegalAccessException exception) {
            throw new AssertionError(exception);
        }
        if (destination.get() == null) {
            throw new AssertionError("owned key copy was not captured");
        }
    }

    private byte[] key(byte value) {
        byte[] key = new byte[32];
        Arrays.fill(key, value);
        return key;
    }

    private SecretPlaintext secret() {
        return new SecretPlaintext("test-user", "test-password".toCharArray(), Map.of());
    }

    private SecretContext tenantContext(Long dataSourceId, Long versionId, Long tenantId) {
        return new SecretContext(dataSourceId, versionId, io.saasforge.metadata.MetadataOwner.tenant(101L, tenantId));
    }

    private char[] passwordField(SecretPlaintext plaintext) throws Exception {
        Field field = SecretPlaintext.class.getDeclaredField("password");
        field.setAccessible(true);
        return (char[]) field.get(plaintext);
    }

    @SuppressWarnings("unchecked")
    private byte[] firstKey(AesGcmExchangeSecretCipher cipher) throws Exception {
        Field field = AesGcmExchangeSecretCipher.class.getDeclaredField("keys");
        field.setAccessible(true);
        Map<String, byte[]> keys = (Map<String, byte[]>) field.get(cipher);
        return keys.values().iterator().next();
    }

    private boolean allZero(char[] value) {
        for (char element : value) {
            if (element != '\0') {
                return false;
            }
        }
        return true;
    }

    private boolean allZero(byte[] value) {
        for (byte element : value) {
            if (element != 0) {
                return false;
            }
        }
        return true;
    }
}
