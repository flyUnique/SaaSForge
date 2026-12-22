package io.saasforge.common.crypto;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

public final class Sha256Digests {
    private Sha256Digests() { }
    public static String bytes(byte[] value) {
        return HexFormat.of().formatHex(rawBytes(value));
    }
    public static byte[] rawBytes(byte[] value) {
        return digest().digest(Objects.requireNonNull(value, "value must not be null"));
    }
    public static String framed(String... values) {
        Objects.requireNonNull(values, "values must not be null");
        MessageDigest digest = digest();
        for (String value : values) {
            byte[] bytes = Objects.requireNonNull(value, "value must not be null").getBytes(StandardCharsets.UTF_8);
            digest.update((byte) (bytes.length >>> 24)); digest.update((byte) (bytes.length >>> 16));
            digest.update((byte) (bytes.length >>> 8)); digest.update((byte) bytes.length); digest.update(bytes);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException("SHA-256 is unavailable", exception); }
    }
}
