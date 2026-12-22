package io.saasforge.scheduledtask.core.service;

import java.util.Optional;

public record ScheduledTaskTriggerResult(Long triggerRecordId, Optional<Long> asyncJobId) {

    public ScheduledTaskTriggerResult(Long triggerRecordId, Optional<Long> asyncJobId) {
        this.triggerRecordId = triggerRecordId;
        this.asyncJobId = asyncJobId == null ? Optional.empty() : asyncJobId;
    }

    public static ScheduledTaskTriggerResult direct(Long triggerRecordId) {
        return new ScheduledTaskTriggerResult(triggerRecordId, Optional.empty());
    }

    public static ScheduledTaskTriggerResult async(Long triggerRecordId, Long asyncJobId) {
        return new ScheduledTaskTriggerResult(triggerRecordId, Optional.of(asyncJobId));
    }
}
