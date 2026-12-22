package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.schedule.ReportSchedule;

import java.util.List;
import java.util.Optional;

public interface ReportScheduleRepository {
    void insert(ReportSchedule schedule);
    boolean update(ReportSchedule schedule);
    Optional<ReportSchedule> findById(Long tenantId, Long sourceAppId, Long id);
    List<ReportSchedule> page(Long tenantId, Long sourceAppId, Long reportDefinitionId, int limit, long offset);
    long count(Long tenantId, Long sourceAppId, Long reportDefinitionId);
}
