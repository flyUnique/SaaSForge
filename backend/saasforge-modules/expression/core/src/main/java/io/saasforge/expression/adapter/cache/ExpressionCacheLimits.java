package io.saasforge.expression.adapter.cache;

import java.time.Duration;

public record ExpressionCacheLimits(
        int maximumScopes,
        int maximumEntries,
        int maximumPlansPerScope,
        long maximumWeightPerScopeBytes,
        int maximumPlanWeightBytes,
        Duration expireAfterAccess
) {
    public static final ExpressionCacheLimits DEFAULTS =
            new ExpressionCacheLimits(256, 10_000, 500, 8 * 1024 * 1024L,
                    256 * 1024, Duration.ofMinutes(30));
    public static final int HARD_MAX_SCOPES = 256;
    public static final int HARD_MAX_ENTRIES = 10_000;
    public static final int HARD_MAX_PLANS_PER_SCOPE = 500;
    public static final long HARD_MAX_WEIGHT_PER_SCOPE_BYTES = 16 * 1024 * 1024L;
    public static final int HARD_MAX_PLAN_WEIGHT_BYTES = 256 * 1024;

    public ExpressionCacheLimits {
        positiveAtMost(maximumScopes, HARD_MAX_SCOPES, "maximumScopes");
        positiveAtMost(maximumEntries, HARD_MAX_ENTRIES, "maximumEntries");
        positiveAtMost(maximumPlansPerScope, HARD_MAX_PLANS_PER_SCOPE,
                "maximumPlansPerScope");
        positiveAtMost(maximumWeightPerScopeBytes, HARD_MAX_WEIGHT_PER_SCOPE_BYTES,
                "maximumWeightPerScopeBytes");
        positiveAtMost(maximumPlanWeightBytes, HARD_MAX_PLAN_WEIGHT_BYTES,
                "maximumPlanWeightBytes");
        if (expireAfterAccess == null || expireAfterAccess.isZero()
                || expireAfterAccess.isNegative()
                || expireAfterAccess.compareTo(Duration.ofMinutes(30)) > 0) {
            throw new IllegalArgumentException(
                    "expireAfterAccess must be positive and at most PT30M");
        }
    }

    private static void positiveAtMost(int value, int maximum, String name) {
        if (value <= 0 || value > maximum) {
            throw new IllegalArgumentException(name + " must be between 1 and " + maximum);
        }
    }

    private static void positiveAtMost(long value, long maximum, String name) {
        if (value <= 0L || value > maximum) {
            throw new IllegalArgumentException(name + " must be between 1 and " + maximum);
        }
    }
}
