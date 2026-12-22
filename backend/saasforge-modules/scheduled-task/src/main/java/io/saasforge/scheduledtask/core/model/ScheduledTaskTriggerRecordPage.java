package io.saasforge.scheduledtask.core.model;

import java.util.List;

public record ScheduledTaskTriggerRecordPage(
        List<ScheduledTaskTriggerRecord> items,
        long total,
        int pageNo,
        int pageSize
) {
}
