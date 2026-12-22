package io.saasforge.dataexchange.domain.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

public final class ExchangeContentDigest {

    private static final byte NULL_VALUE = 0;
    private static final byte NON_NULL_VALUE = 1;

    private ExchangeContentDigest() {
    }

    public static String sha256(Object... values) {
        Objects.requireNonNull(values, "values");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Object value : values) {
                if (value == null) {
                    digest.update(NULL_VALUE);
                    updateLength(digest, 0);
                    continue;
                }
                byte[] encoded = value.toString().getBytes(StandardCharsets.UTF_8);
                digest.update(NON_NULL_VALUE);
                updateLength(digest, encoded.length);
                digest.update(encoded);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public static void requireMatches(String contentDigest, Object... values) {
        requireLowercaseSha256(contentDigest, "contentDigest");
        if (!contentDigest.equals(sha256(values))) {
            throw new IllegalArgumentException("contentDigest does not match immutable content");
        }
    }

    public static void requireLowercaseSha256(String value, String name) {
        Objects.requireNonNull(value, name);
        if (!value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(name + " must be a lowercase SHA-256 value");
        }
    }

    private static void updateLength(MessageDigest digest, int length) {
        digest.update((byte) (length >>> 24));
        digest.update((byte) (length >>> 16));
        digest.update((byte) (length >>> 8));
        digest.update((byte) length);
    }
}
