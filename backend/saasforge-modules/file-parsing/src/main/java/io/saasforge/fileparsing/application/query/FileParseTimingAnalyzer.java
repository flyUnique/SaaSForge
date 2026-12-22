package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class FileParseTimingAnalyzer {

    private FileParseTimingAnalyzer() {
    }

    static FileParseTimingAnalysisView analyze(
            FileParseRequestSnapshot request,
            List<FileParseStageReceiptSnapshot> receipts,
            Instant calculatedAt
    ) {
        Objects.requireNonNull(request, "request must not be null");
        List<FileParseStageReceiptSnapshot> safeReceipts = List.copyOf(
                Objects.requireNonNull(receipts, "receipts must not be null")
        );
        Instant safeCalculatedAt = Objects.requireNonNull(calculatedAt, "calculatedAt must not be null");
        Instant parseEnd = firstNonNull(request.candidateReadyAt(), request.terminalAt(), safeCalculatedAt);
        Instant lifecycleEnd = firstNonNull(request.terminalAt(), safeCalculatedAt);
        long parseElapsedMs = elapsedMs(request.createdAt(), parseEnd);
        long lifecycleElapsedMs = elapsedMs(request.createdAt(), lifecycleEnd);

        Map<String, StageAccumulator> stages = new LinkedHashMap<>();
        long stageElapsedMs = 0;
        for (FileParseStageReceiptSnapshot receipt : safeReceipts) {
            long durationMs = durationMs(receipt, safeCalculatedAt, request.terminalAt());
            stageElapsedMs += durationMs;
            stages.computeIfAbsent(receipt.stageCode().name(), ignored -> new StageAccumulator())
                    .add(receipt, durationMs);
        }
        List<FileParseStageTimingView> stageViews = stages.entrySet().stream()
                .map(entry -> entry.getValue().toView(entry.getKey()))
                .toList();
        FileParseStageTimingView slowest = stageViews.stream()
                .max((left, right) -> Long.compare(left.elapsedMs(), right.elapsedMs()))
                .orElse(null);
        return new FileParseTimingAnalysisView(
                safeCalculatedAt,
                parseElapsedMs,
                lifecycleElapsedMs,
                stageElapsedMs,
                Math.max(0, parseElapsedMs - stageElapsedMs),
                slowest == null ? null : slowest.stageCode(),
                slowest == null ? 0 : slowest.elapsedMs(),
                stageViews
        );
    }

    static long durationMs(
            FileParseStageReceiptSnapshot receipt,
            Instant calculatedAt,
            Instant requestTerminalAt
    ) {
        Objects.requireNonNull(receipt, "receipt must not be null");
        Instant end = firstNonNull(receipt.completedAt(), requestTerminalAt, calculatedAt);
        return elapsedMs(receipt.createdAt(), end);
    }

    private static Instant firstNonNull(Instant... values) {
        for (Instant value : values) {
            if (value != null) {
                return value;
            }
        }
        throw new IllegalArgumentException("at least one instant must be present");
    }

    private static long elapsedMs(Instant start, Instant end) {
        if (start == null || end == null || end.isBefore(start)) {
            return 0;
        }
        return Duration.between(start, end).toMillis();
    }

    private static final class StageAccumulator {

        private int attemptCount;
        private long elapsedMs;
        private FileParseStageReceiptSnapshot latest;

        private void add(FileParseStageReceiptSnapshot receipt, long durationMs) {
            attemptCount++;
            elapsedMs += durationMs;
            if (latest == null || isLater(receipt, latest)) {
                latest = receipt;
            }
        }

        private FileParseStageTimingView toView(String stageCode) {
            return new FileParseStageTimingView(stageCode, attemptCount, elapsedMs, latest.status().name());
        }

        private static boolean isLater(
                FileParseStageReceiptSnapshot candidate,
                FileParseStageReceiptSnapshot current
        ) {
            int stageAttempt = Integer.compare(candidate.stageAttempt(), current.stageAttempt());
            if (stageAttempt != 0) {
                return stageAttempt > 0;
            }
            int jobAttempt = Integer.compare(candidate.jobAttempt(), current.jobAttempt());
            if (jobAttempt != 0) {
                return jobAttempt > 0;
            }
            return candidate.createdAt().isAfter(current.createdAt());
        }
    }
}
