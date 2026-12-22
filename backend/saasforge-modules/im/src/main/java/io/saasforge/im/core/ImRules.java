package io.saasforge.im.core;

import java.time.Instant;

public final class ImRules {
    private ImRules() { }
    public static Long id(Long value) {
        if (value == null || value <= 0) { throw new ImException("IM_INVALID_ID"); }
        return value;
    }
    public static String text(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) { throw new ImException("IM_INVALID_TEXT"); }
        return value;
    }
    public static void require(boolean condition, String code) {
        if (!condition) { throw new ImException(code); }
    }
    public static int limit(int limit) {
        require(limit >= 1 && limit <= 100, "IM_INVALID_LIMIT");
        return limit;
    }
    public static void action(Long subject, Long actor, Instant expiresAt, boolean claimed, Instant now) {
        require(subject.equals(actor), "IM_ACTION_SUBJECT_MISMATCH");
        require(!claimed && expiresAt.isAfter(now), "IM_ACTION_EXPIRED_OR_USED");
    }
}
