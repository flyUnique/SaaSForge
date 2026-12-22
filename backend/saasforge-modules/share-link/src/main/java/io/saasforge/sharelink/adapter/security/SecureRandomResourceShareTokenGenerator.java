package io.saasforge.sharelink.adapter.security;

import io.saasforge.sharelink.application.ResourceShareTokenGenerator;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

public final class SecureRandomResourceShareTokenGenerator implements ResourceShareTokenGenerator {

    private static final int TOKEN_BYTES = 32;

    private final SecureRandom secureRandom;

    public SecureRandomResourceShareTokenGenerator() {
        this(new SecureRandom());
    }

    public SecureRandomResourceShareTokenGenerator(SecureRandom secureRandom) {
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom");
    }

    @Override
    public String generate() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
