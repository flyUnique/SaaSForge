package io.saasforge.retention.adapter.metrics;

import io.saasforge.retention.core.RetentionAction;

import java.time.Duration;

public interface DataRetentionMetrics {

    void recordRows(String target, RetentionAction action, String outcome, long count);

    void recordBatchDuration(String target, RetentionAction action, Duration duration);

    void recordRun(String outcome, boolean dryRun);

    void recordHeld(String target, long count);

    void recordBlocked(String target, String reason, long count);

    static DataRetentionMetrics noop() {
        return NoopDataRetentionMetrics.INSTANCE;
    }

    enum NoopDataRetentionMetrics implements DataRetentionMetrics {
        INSTANCE;

        @Override
        public void recordRows(String target, RetentionAction action, String outcome, long count) {
        }

        @Override
        public void recordBatchDuration(String target, RetentionAction action, Duration duration) {
        }

        @Override
        public void recordRun(String outcome, boolean dryRun) {
        }

        @Override
        public void recordHeld(String target, long count) {
        }

        @Override
        public void recordBlocked(String target, String reason, long count) {
        }
    }
}
