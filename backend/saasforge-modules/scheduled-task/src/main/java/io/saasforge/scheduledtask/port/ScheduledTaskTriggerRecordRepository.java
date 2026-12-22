package io.saasforge.scheduledtask.port;

import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecordPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecordPageQuery;

import java.util.List;
import java.util.Optional;

public interface ScheduledTaskTriggerRecordRepository {

    void insert(ScheduledTaskTriggerRecord record);

    Optional<ScheduledTaskTriggerRecord> insertIfAbsent(ScheduledTaskTriggerRecord record);

    boolean updateIfVersionMatches(ScheduledTaskTriggerRecord record, long expectedVersionNo);

    Optional<ScheduledTaskTriggerRecord> findById(Long tenantId, Long triggerRecordId);

    List<ScheduledTaskTriggerRecord> findRunningByScheduleId(Long tenantId, Long scheduleId);

    List<ScheduledTaskTriggerRecord> findRunningByAsyncJobId(Long tenantId, Long sourceAppId, Long asyncJobId);

    List<ScheduledTaskTriggerRecord> findRunningPlatformByAsyncJobId(Long tenantId, Long asyncJobId);

    ScheduledTaskTriggerRecordPage page(ScheduledTaskTriggerRecordPageQuery query);
}
