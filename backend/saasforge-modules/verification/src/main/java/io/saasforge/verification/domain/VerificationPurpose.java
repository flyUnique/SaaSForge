package io.saasforge.verification.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.regex.Pattern;

public record VerificationPurpose(String value) {

    private static final int MAX_LENGTH = 64;
    private static final Pattern PURPOSE_PATTERN = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public VerificationPurpose {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("purpose is invalid");
        }
        value = value.trim();
        if (value.length() > MAX_LENGTH || !PURPOSE_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("purpose is invalid");
        }
    }

    public static VerificationPurpose of(String value) {
        return new VerificationPurpose(value);
    }

    @Override
    @JsonValue
    public String value() {
        return value;
    }

    @Override
    public String toString() {
        return value;
    }
}
