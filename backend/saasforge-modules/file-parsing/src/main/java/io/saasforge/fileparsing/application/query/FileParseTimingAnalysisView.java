package io.saasforge.fileparsing.application.query;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record FileParseTimingAnalysisView(
        Instant calculatedAt,
        long parseElapsedMs,
        long lifecycleElapsedMs,
        long stageElapsedMs,
        long interStageWaitMs,
        String slowestStageCode,
        long slowestStageElapsedMs,
        List<FileParseStageTimingView> stages
) {

    public FileParseTimingAnalysisView {
        calculatedAt = Objects.requireNonNull(calculatedAt, "calculatedAt must not be null");
        requireNonNegative(parseElapsedMs, "parseElapsedMs");
        requireNonNegative(lifecycleElapsedMs, "lifecycleElapsedMs");
        requireNonNegative(stageElapsedMs, "stageElapsedMs");
        requireNonNegative(interStageWaitMs, "interStageWaitMs");
        requireNonNegative(slowestStageElapsedMs, "slowestStageElapsedMs");
        if (slowestStageCode == null && slowestStageElapsedMs != 0) {
            throw new IllegalArgumentException("slowestStageElapsedMs must be zero without a slowest stage");
        }
        stages = stages == null ? List.of() : List.copyOf(stages);
    }

    private static void requireNonNegative(long value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
    }
}
