package io.saasforge.retention.core;

public record RetentionMutationResult(long deletedCount) {
    public RetentionMutationResult {
        if (deletedCount < 0) {
            throw new IllegalArgumentException("mutation counts must not be negative");
        }
    }

    public long mutatedCount() {
        return deletedCount;
    }

    public static RetentionMutationResult deleted(long count) {
        return new RetentionMutationResult(count);
    }
}
