package io.saasforge.scheduledtask.port;

import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePageQuery;

import java.util.List;
import java.util.Optional;

public interface ScheduledTaskScheduleRepository {

    void insert(ScheduledTaskSchedule schedule);

    boolean updateIfVersionMatches(ScheduledTaskSchedule schedule, long expectedVersionNo);

    Optional<ScheduledTaskSchedule> findById(Long tenantId, Long scheduleId);

    Optional<ScheduledTaskSchedule> findById(Long scheduleId);

    Optional<ScheduledTaskSchedule> findByCode(Long tenantId, String scheduleCode);

    List<ScheduledTaskSchedule> findEnabled();

    boolean hasRunningTrigger(Long tenantId, Long scheduleId);

    ScheduledTaskSchedulePage page(ScheduledTaskSchedulePageQuery query);
}
