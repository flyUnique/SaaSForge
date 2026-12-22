package io.saasforge.fileparsing.application.query;

public record FileParseStageTimingView(
        String stageCode,
        int attemptCount,
        long elapsedMs,
        String latestStatus
) {

    public FileParseStageTimingView {
        stageCode = requireText(stageCode, "stageCode");
        latestStatus = requireText(latestStatus, "latestStatus");
        if (attemptCount < 1) {
            throw new IllegalArgumentException("attemptCount must be positive");
        }
        if (elapsedMs < 0) {
            throw new IllegalArgumentException("elapsedMs must not be negative");
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
