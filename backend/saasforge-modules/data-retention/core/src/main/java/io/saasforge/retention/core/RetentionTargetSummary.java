package io.saasforge.retention.core;

public record RetentionTargetSummary(
        long candidateCount,
        long deletedCount,
        long heldCount,
        long blockedCount,
        boolean failed,
        String errorCode
) {
    public RetentionTargetSummary {
        if (candidateCount < 0 || deletedCount < 0
                || heldCount < 0 || blockedCount < 0) {
            throw new IllegalArgumentException("summary counts must not be negative");
        }
        if (!failed && errorCode != null) {
            throw new IllegalArgumentException("errorCode requires failed=true");
        }
    }
}
