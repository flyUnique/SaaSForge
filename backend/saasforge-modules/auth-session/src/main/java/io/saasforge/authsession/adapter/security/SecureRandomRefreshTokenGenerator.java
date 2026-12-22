package io.saasforge.authsession.adapter.security;

import io.saasforge.authsession.port.RefreshTokenGenerator;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

public class SecureRandomRefreshTokenGenerator implements RefreshTokenGenerator {

    private static final int TOKEN_BYTES = 32;
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    private final SecureRandom secureRandom;

    public SecureRandomRefreshTokenGenerator() {
        this(new SecureRandom());
    }

    SecureRandomRefreshTokenGenerator(SecureRandom secureRandom) {
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom must not be null");
    }

    @Override
    public String generate() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        return BASE64_URL.encodeToString(bytes);
    }
}
