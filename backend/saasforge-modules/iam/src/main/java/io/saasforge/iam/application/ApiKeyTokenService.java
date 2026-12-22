package io.saasforge.iam.application;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.Supplier;

public class ApiKeyTokenService {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyTokenService.class);
    private static final String KEY_PREFIX = "lex_key_";
    private static final int RANDOM_BYTES = 32;

    private final String pepper;
    private final Supplier<String> rawKeySupplier;

    public ApiKeyTokenService(String pepper) {
        this(pepper, new SecureRandomRawKeySupplier());
    }

    public ApiKeyTokenService(String pepper, Supplier<String> rawKeySupplier) {
        if (pepper == null || pepper.isBlank()) {
            throw new IllegalArgumentException("pepper must not be blank");
        }
        this.pepper = pepper;
        this.rawKeySupplier = Objects.requireNonNull(rawKeySupplier, "rawKeySupplier must not be null");
    }

    public String generateRawApiKey() {
        String rawApiKey = rawKeySupplier.get();
        log.info("apiKeyGenerated");
        return rawApiKey;
    }

    public String keyPrefix(String rawApiKey) {
        requireRawKey(rawApiKey);
        int length = Math.min(rawApiKey.length(), KEY_PREFIX.length() + 16);
        return rawApiKey.substring(0, length);
    }

    public String keyLast4(String rawApiKey) {
        requireRawKey(rawApiKey);
        return rawApiKey.substring(Math.max(0, rawApiKey.length() - 4));
    }

    public String hash(String rawApiKey) {
        requireRawKey(rawApiKey);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(pepper.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(rawApiKey.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("failed to hash api key", ex);
        }
    }

    public boolean matches(String rawApiKey, String expectedHash) {
        if (rawApiKey == null || expectedHash == null) {
            log.warn("apiKeyMatchSkipped reason=missing_input");
            return false;
        }
        boolean matched = MessageDigest.isEqual(
                hash(rawApiKey).getBytes(StandardCharsets.UTF_8),
                expectedHash.getBytes(StandardCharsets.UTF_8)
        );
        if (matched) {
            log.debug("apiKeyMatched");
        } else {
            log.warn("apiKeyMatchFailed");
        }
        return matched;
    }

    private static void requireRawKey(String rawApiKey) {
        if (rawApiKey == null || rawApiKey.isBlank()) {
            throw new IllegalArgumentException("rawApiKey must not be blank");
        }
    }

    private static final class SecureRandomRawKeySupplier implements Supplier<String> {

        private final SecureRandom secureRandom = new SecureRandom();

        @Override
        public String get() {
            byte[] bytes = new byte[RANDOM_BYTES];
            secureRandom.nextBytes(bytes);
            return KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        }
    }
}
