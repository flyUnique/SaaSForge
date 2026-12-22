package io.saasforge.dataexchange.adapter.crypto;

import io.saasforge.dataexchange.application.port.EncryptedSecret;
import io.saasforge.dataexchange.application.port.ExchangeSecretCipher;
import io.saasforge.dataexchange.application.port.ExchangeSecretCipherException;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.application.port.SecretPlaintext;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class AesGcmExchangeSecretCipher implements ExchangeSecretCipher {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int KEY_LENGTH_BYTES = 32;
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private static final int MAX_FIELD_BYTES = 262_144;
    private static final int MAX_ENVELOPE_BYTES = 1_048_576;
    private static final int MAX_PROPERTIES = 64;
    private static final int ENCODED_IV_LENGTH = encodedLength(IV_LENGTH_BYTES);
    private static final int MIN_ENCODED_CIPHERTEXT_LENGTH = encodedLength(TAG_LENGTH_BITS / Byte.SIZE);
    private static final int MAX_ENCODED_CIPHERTEXT_LENGTH = encodedLength(MAX_ENVELOPE_BYTES);

    private final Map<String, byte[]> keys;
    private final String activeKeyVersion;
    private final SecureRandom secureRandom;
    private boolean closed;

    public AesGcmExchangeSecretCipher(
            Map<String, byte[]> keys,
            String activeKeyVersion,
            SecureRandom secureRandom
    ) {
        Objects.requireNonNull(keys, "keys must not be null");
        boolean unconfigured = keys.isEmpty() && (activeKeyVersion == null || activeKeyVersion.isBlank());
        if (!unconfigured && (activeKeyVersion == null || activeKeyVersion.isBlank())) {
            throw new IllegalArgumentException("activeKeyVersion must not be blank");
        }
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom must not be null");
        Map<String, byte[]> ownedKeys = new LinkedHashMap<>();
        try {
            keys.forEach((version, key) -> {
                if (version == null || version.isBlank()) {
                    throw new IllegalArgumentException("key version must not be blank");
                }
                if (key == null || key.length != KEY_LENGTH_BYTES) {
                    throw new IllegalArgumentException("AES-GCM key must be 256 bits");
                }
                ownedKeys.put(version, Arrays.copyOf(key, key.length));
            });
            if (!unconfigured && !ownedKeys.containsKey(activeKeyVersion)) {
                throw new IllegalArgumentException("active key version is not configured");
            }
        } catch (RuntimeException exception) {
            ownedKeys.values().forEach(value -> Arrays.fill(value, (byte) 0));
            throw exception;
        }
        this.keys = Collections.unmodifiableMap(ownedKeys);
        this.activeKeyVersion = unconfigured ? null : activeKeyVersion;
    }

    @Override
    public synchronized EncryptedSecret encrypt(SecretPlaintext plaintext, SecretContext context) {
        ensureOpen();
        if (keys.isEmpty()) {
            throw new ExchangeSecretCipherException("exchange secret keyring is not configured");
        }
        Objects.requireNonNull(plaintext, "plaintext must not be null");
        Objects.requireNonNull(context, "context must not be null");
        byte[] serialized = null;
        byte[] aad = null;
        byte[] iv = new byte[IV_LENGTH_BYTES];
        byte[] ciphertext = null;
        try {
            serialized = serialize(plaintext);
            aad = context.aad();
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(
                    Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(keys.get(activeKeyVersion), "AES"),
                    new GCMParameterSpec(TAG_LENGTH_BITS, iv)
            );
            cipher.updateAAD(aad);
            ciphertext = cipher.doFinal(serialized);
            return new EncryptedSecret(
                    Base64.getEncoder().encodeToString(ciphertext),
                    Base64.getEncoder().encodeToString(iv),
                    activeKeyVersion
            );
        } catch (GeneralSecurityException | RuntimeException exception) {
            if (exception instanceof ExchangeSecretCipherException cipherException) {
                throw cipherException;
            }
            throw new ExchangeSecretCipherException("exchange secret encryption failed", exception);
        } finally {
            wipe(serialized);
            wipe(aad);
            wipe(iv);
            wipe(ciphertext);
        }
    }

    @Override
    public synchronized SecretPlaintext decrypt(EncryptedSecret encryptedSecret, SecretContext context) {
        ensureOpen();
        Objects.requireNonNull(encryptedSecret, "encryptedSecret must not be null");
        Objects.requireNonNull(context, "context must not be null");
        byte[] key = keys.get(encryptedSecret.keyVersion());
        if (key == null) {
            throw new ExchangeSecretCipherException("exchange secret key version is unavailable");
        }
        if (!isCanonicalBase64(
                encryptedSecret.ciphertext(),
                MIN_ENCODED_CIPHERTEXT_LENGTH,
                MAX_ENCODED_CIPHERTEXT_LENGTH
        ) || !isCanonicalBase64(encryptedSecret.iv(), ENCODED_IV_LENGTH, ENCODED_IV_LENGTH)) {
            throw invalidEnvelope();
        }
        byte[] ciphertext = null;
        byte[] iv = null;
        byte[] aad = null;
        byte[] plaintext = null;
        try {
            ciphertext = Base64.getDecoder().decode(encryptedSecret.ciphertext());
            iv = Base64.getDecoder().decode(encryptedSecret.iv());
            if (iv.length != IV_LENGTH_BYTES || ciphertext.length < TAG_LENGTH_BITS / Byte.SIZE
                    || ciphertext.length > MAX_ENVELOPE_BYTES) {
                throw invalidEnvelope();
            }
            aad = context.aad();
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(
                    Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_LENGTH_BITS, iv)
            );
            cipher.updateAAD(aad);
            plaintext = cipher.doFinal(ciphertext);
            return deserialize(plaintext);
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            throw new ExchangeSecretCipherException("exchange secret decryption failed", exception);
        } finally {
            wipe(ciphertext);
            wipe(iv);
            wipe(aad);
            wipe(plaintext);
        }
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            keys.values().forEach(value -> Arrays.fill(value, (byte) 0));
            closed = true;
        }
    }

    private byte[] serialize(SecretPlaintext plaintext) {
        char[] password = plaintext.passwordCopy();
        List<byte[]> values = new ArrayList<>();
        try {
            values.add(utf8(plaintext.username()));
            values.add(utf8(password));
            Map<String, String> properties = plaintext.sensitiveProperties();
            if (properties.size() > MAX_PROPERTIES) {
                throw new ExchangeSecretCipherException("exchange secret has too many properties");
            }
            properties.forEach((key, value) -> {
                values.add(utf8(key));
                values.add(utf8(value));
            });
            int size = Integer.BYTES * (3 + properties.size() * 2);
            for (byte[] value : values) {
                if (value.length > MAX_FIELD_BYTES) {
                    throw new ExchangeSecretCipherException("exchange secret field is too large");
                }
                size = Math.addExact(size, value.length);
            }
            if (size > MAX_ENVELOPE_BYTES) {
                throw new ExchangeSecretCipherException("exchange secret is too large");
            }
            ByteBuffer buffer = ByteBuffer.allocate(size);
            put(buffer, values.get(0));
            put(buffer, values.get(1));
            buffer.putInt(properties.size());
            for (int index = 2; index < values.size(); index += 2) {
                put(buffer, values.get(index));
                put(buffer, values.get(index + 1));
            }
            return buffer.array();
        } catch (ArithmeticException exception) {
            throw new ExchangeSecretCipherException("exchange secret is too large", exception);
        } finally {
            Arrays.fill(password, '\0');
            values.forEach(AesGcmExchangeSecretCipher::wipe);
        }
    }

    private SecretPlaintext deserialize(byte[] plaintext) {
        ByteBuffer buffer = ByteBuffer.wrap(plaintext);
        byte[] usernameBytes = null;
        byte[] passwordBytes = null;
        char[] password = null;
        List<byte[]> propertyBytes = new ArrayList<>();
        try {
            usernameBytes = read(buffer);
            passwordBytes = read(buffer);
            String username = decodeString(usernameBytes);
            password = decodeChars(passwordBytes);
            if (buffer.remaining() < Integer.BYTES) {
                throw invalidPlaintext();
            }
            int propertyCount = buffer.getInt();
            if (propertyCount < 0 || propertyCount > MAX_PROPERTIES) {
                throw invalidPlaintext();
            }
            Map<String, String> properties = new LinkedHashMap<>();
            for (int index = 0; index < propertyCount; index++) {
                byte[] key = read(buffer);
                byte[] value = read(buffer);
                propertyBytes.add(key);
                propertyBytes.add(value);
                properties.put(decodeString(key), decodeString(value));
            }
            if (buffer.hasRemaining()) {
                throw invalidPlaintext();
            }
            return new SecretPlaintext(username, password, properties);
        } catch (CharacterCodingException | RuntimeException exception) {
            if (exception instanceof ExchangeSecretCipherException cipherException) {
                throw cipherException;
            }
            throw new ExchangeSecretCipherException("exchange secret plaintext is invalid", exception);
        } finally {
            wipe(usernameBytes);
            wipe(passwordBytes);
            if (password != null) {
                Arrays.fill(password, '\0');
            }
            propertyBytes.forEach(AesGcmExchangeSecretCipher::wipe);
        }
    }

    private static void put(ByteBuffer buffer, byte[] value) {
        buffer.putInt(value.length);
        buffer.put(value);
    }

    private static byte[] read(ByteBuffer buffer) {
        if (buffer.remaining() < Integer.BYTES) {
            throw invalidPlaintext();
        }
        int length = buffer.getInt();
        if (length < 0 || length > MAX_FIELD_BYTES || length > buffer.remaining()) {
            throw invalidPlaintext();
        }
        byte[] value = new byte[length];
        buffer.get(value);
        return value;
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] utf8(char[] value) {
        ByteBuffer encoded = null;
        try {
            encoded = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(value));
            byte[] result = new byte[encoded.remaining()];
            encoded.get(result);
            return result;
        } catch (CharacterCodingException exception) {
            throw new ExchangeSecretCipherException("exchange secret password encoding failed", exception);
        } finally {
            wipeBuffer(encoded);
        }
    }

    private static String decodeString(byte[] value) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(value))
                .toString();
    }

    private static char[] decodeChars(byte[] value) throws CharacterCodingException {
        CharBuffer decoded = null;
        try {
            decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(value));
            char[] result = new char[decoded.remaining()];
            decoded.get(result);
            return result;
        } finally {
            wipeBuffer(decoded);
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("exchange secret cipher is closed");
        }
    }

    private static ExchangeSecretCipherException invalidPlaintext() {
        return new ExchangeSecretCipherException("exchange secret plaintext is invalid");
    }

    private static ExchangeSecretCipherException invalidEnvelope() {
        return new ExchangeSecretCipherException("exchange secret envelope is invalid");
    }

    private static int encodedLength(int decodedLength) {
        return Math.multiplyExact(Math.floorDiv(decodedLength + 2, 3), 4);
    }

    private static boolean isCanonicalBase64(String value, int minimumLength, int maximumLength) {
        int length = value.length();
        if (length < minimumLength || length > maximumLength || length % 4 != 0) {
            return false;
        }
        int padding = 0;
        if (value.charAt(length - 1) == '=') {
            padding++;
        }
        if (value.charAt(length - 2) == '=') {
            padding++;
        }
        int contentLength = length - padding;
        for (int index = 0; index < contentLength; index++) {
            char character = value.charAt(index);
            if (!isBase64Character(character)) {
                return false;
            }
        }
        for (int index = contentLength; index < length; index++) {
            if (value.charAt(index) != '=') {
                return false;
            }
        }
        return true;
    }

    private static boolean isBase64Character(char character) {
        return character >= 'A' && character <= 'Z'
                || character >= 'a' && character <= 'z'
                || character >= '0' && character <= '9'
                || character == '+'
                || character == '/';
    }

    private static void wipe(byte[] value) {
        if (value != null) {
            Arrays.fill(value, (byte) 0);
        }
    }

    private static void wipeBuffer(ByteBuffer buffer) {
        if (buffer != null && buffer.hasArray()) {
            Arrays.fill(buffer.array(), (byte) 0);
        }
    }

    private static void wipeBuffer(CharBuffer buffer) {
        if (buffer != null && buffer.hasArray()) {
            Arrays.fill(buffer.array(), '\0');
        }
    }
}
