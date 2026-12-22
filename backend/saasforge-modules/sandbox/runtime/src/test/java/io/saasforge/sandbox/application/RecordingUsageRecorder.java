package io.saasforge.sandbox.application;

import io.saasforge.usage.UsageRecord;
import io.saasforge.usage.UsageCompletion;
import io.saasforge.usage.port.UsageRecorder;
import java.util.List;

final class RecordingUsageRecorder implements UsageRecorder {
    private final List<UsageRecord> records;
    RecordingUsageRecorder(List<UsageRecord> records) { this.records = records; }
    @Override public void append(UsageRecord record) { records.add(record); }
    @Override public boolean complete(Long app, Long tenant, Long id, UsageCompletion completion) {
        throw new UnsupportedOperationException("Sandbox appends observed terminal facts");
    }
}
