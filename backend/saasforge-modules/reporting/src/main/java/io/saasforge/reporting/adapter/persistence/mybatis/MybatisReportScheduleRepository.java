package io.saasforge.reporting.adapter.persistence.mybatis;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportScheduleEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportScheduleMapper;
import io.saasforge.reporting.application.port.ReportScheduleRepository;
import io.saasforge.reporting.domain.schedule.ReportSchedule;
import io.saasforge.reporting.domain.schedule.ReportScheduleStatus;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisReportScheduleRepository implements ReportScheduleRepository {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private final ReportScheduleMapper mapper;

    public MybatisReportScheduleRepository(ReportScheduleMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public void insert(ReportSchedule schedule) {
        if (mapper.insert(entity(Objects.requireNonNull(schedule, "schedule"))) != 1) {
            throw new IllegalStateException("report schedule insert failed");
        }
    }

    @Override
    public boolean update(ReportSchedule schedule) {
        ReportSchedule value = Objects.requireNonNull(schedule, "schedule");
        return mapper.update(entity(value), expectedVersionNo(value.versionNo())) == 1;
    }

    @Override
    public Optional<ReportSchedule> findById(Long tenantId, Long sourceAppId, Long id) {
        return mapper.findById(tenantId, sourceAppId, id).map(MybatisReportScheduleRepository::domain);
    }

    @Override
    public List<ReportSchedule> page(
            Long tenantId,
            Long sourceAppId,
            Long reportDefinitionId,
            int limit,
            long offset
    ) {
        return mapper.page(tenantId, sourceAppId, reportDefinitionId, limit, offset).stream()
                .map(MybatisReportScheduleRepository::domain)
                .toList();
    }

    @Override
    public long count(Long tenantId, Long sourceAppId, Long reportDefinitionId) {
        return mapper.count(tenantId, sourceAppId, reportDefinitionId);
    }

    private static ReportScheduleEntity entity(ReportSchedule source) {
        ReportScheduleEntity entity = new ReportScheduleEntity();
        entity.setId(source.id());
        entity.setTenantId(source.tenantId());
        entity.setSourceAppId(source.sourceAppId());
        entity.setReportDefinitionId(source.reportDefinitionId());
        entity.setReportCode(source.reportCode());
        entity.setReportVersionId(source.reportVersionId());
        entity.setSelectionMode(source.selectionMode().name());
        entity.setRouteBindingId(source.routeBindingId());
        entity.setScheduledTaskScheduleId(source.scheduledTaskScheduleId());
        entity.setScheduleName(source.scheduleName());
        entity.setTimezone(source.timezone());
        entity.setCronExpression(source.cronExpression());
        entity.setParametersJson(json(source.parameters()));
        entity.setExecutionPrincipalId(source.executionPrincipalId());
        entity.setNotificationPolicyJson(json(source.notificationPolicy()));
        entity.setSharePolicyJson(json(source.sharePolicy()));
        entity.setStatus(source.status().name());
        entity.setLastExecutionId(source.lastExecutionId());
        entity.setLastSnapshotId(source.lastSnapshotId());
        entity.setLastTriggerAt(source.lastTriggerAt());
        entity.setNextTriggerAt(source.nextTriggerAt());
        entity.setCreatedBy(source.createdBy());
        entity.setUpdatedBy(source.updatedBy());
        entity.setCreatedAt(source.createdAt());
        entity.setUpdatedAt(source.updatedAt());
        entity.setVersionNo(source.versionNo());
        return entity;
    }

    private static ReportSchedule domain(ReportScheduleEntity source) {
        return new ReportSchedule(source.getId(), source.getTenantId(), source.getSourceAppId(),
                source.getReportDefinitionId(), source.getReportCode(), source.getReportVersionId(),
                source.getSelectionMode() == null ? ReportSchedule.SelectionMode.FIXED
                        : ReportSchedule.SelectionMode.valueOf(source.getSelectionMode()),
                source.getRouteBindingId(),
                source.getScheduledTaskScheduleId(), source.getScheduleName(), source.getTimezone(),
                source.getCronExpression(), json(source.getParametersJson()), source.getExecutionPrincipalId(),
                json(source.getNotificationPolicyJson()), json(source.getSharePolicyJson()),
                ReportScheduleStatus.valueOf(source.getStatus()), source.getLastExecutionId(), source.getLastSnapshotId(),
                source.getLastTriggerAt(), source.getNextTriggerAt(), source.getCreatedBy(), source.getUpdatedBy(),
                source.getCreatedAt(), source.getUpdatedAt(), source.getVersionNo());
    }

    private static String json(JsonNode value) {
        return Objects.requireNonNull(value, "json value").toString();
    }

    private static JsonNode json(String value) {
        try {
            return OBJECT_MAPPER.readTree(Objects.requireNonNull(value, "json value"));
        } catch (JacksonException exception) {
            throw new IllegalStateException("invalid persisted report schedule JSON", exception);
        }
    }

    private static long expectedVersionNo(Long updatedVersionNo) {
        long versionNo = Objects.requireNonNull(updatedVersionNo, "versionNo");
        return versionNo <= 0 ? versionNo : versionNo - 1;
    }
}
