package io.saasforge.dataexchange.application.importing;

import io.saasforge.asynctask.core.AsyncJobProgressService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public final class ImportProgressTracker {

    private static final Duration MIN_WRITE_INTERVAL = Duration.ofSeconds(1);

    private final AsyncJobProgressService progress;
    private final Clock clock;
    private final Long tenantId;
    private final Long sourceAppId;
    private final Long jobId;
    private int lastPercent;
    private Instant lastWriteAt;

    public ImportProgressTracker(
            AsyncJobProgressService progress,
            Clock clock,
            Long tenantId,
            Long sourceAppId,
            Long jobId
    ) {
        this(progress, clock, tenantId, sourceAppId, jobId, 0);
    }

    public ImportProgressTracker(
            AsyncJobProgressService progress,
            Clock clock,
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            int initialPercent
    ) {
        this.progress = Objects.requireNonNull(progress, "progress must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        this.sourceAppId = Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        this.jobId = Objects.requireNonNull(jobId, "jobId must not be null");
        this.lastPercent = Math.max(0, initialPercent);
    }

    public void onRowsProcessed(Phase phase, long processedRows, long totalRows) {
        Objects.requireNonNull(phase, "phase must not be null");
        int nextPercent = Math.max(lastPercent, phase.percent(processedRows, totalRows));
        Instant now = clock.instant();
        if (nextPercent <= lastPercent && lastWriteAt != null
                && now.isBefore(lastWriteAt.plus(MIN_WRITE_INTERVAL))) {
            return;
        }
        progress.updateProgress(
                tenantId,
                sourceAppId,
                jobId,
                nextPercent,
                phase.description(processedRows, totalRows)
        );
        lastPercent = nextPercent;
        lastWriteAt = now;
    }

    public void waitingConfirmation() {
        updateAtLeast(40, "waiting for import confirmation");
    }

    public void errorReport(String description) {
        updateAtLeast(96, description == null || description.isBlank() ? "building import error report" : description);
    }

    private void updateAtLeast(int percent, String description) {
        int nextPercent = Math.max(lastPercent, percent);
        progress.updateProgress(tenantId, sourceAppId, jobId, nextPercent, description);
        lastPercent = nextPercent;
        lastWriteAt = clock.instant();
    }

    public enum Phase {
        VALIDATION(1, 40, "validating import rows"),
        APPLY(41, 95, "applying import rows"),
        ERROR_REPORT(96, 99, "building import error report");

        private final int start;
        private final int end;
        private final String description;

        Phase(int start, int end, String description) {
            this.start = start;
            this.end = end;
            this.description = description;
        }

        private int percent(long processedRows, long totalRows) {
            if (totalRows <= 0) {
                return start;
            }
            long boundedProcessed = Math.max(0L, Math.min(processedRows, totalRows));
            int span = end - start;
            return start + (int) Math.floor((double) boundedProcessed * span / totalRows);
        }

        private String description(long processedRows, long totalRows) {
            if (totalRows <= 0) {
                return description + ": scanned " + Math.max(0L, processedRows) + " rows";
            }
            return description + ": " + Math.max(0L, processedRows) + "/" + totalRows;
        }
    }
}
