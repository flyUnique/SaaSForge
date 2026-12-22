package io.saasforge.reporting.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportScheduleEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportScheduleMapper;
import io.saasforge.reporting.domain.schedule.ReportSchedule;
import io.saasforge.reporting.domain.schedule.ReportScheduleStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MybatisReportScheduleRepositoryTest {

    private final Instant now = Instant.parse("2026-08-23T03:00:00Z");

    @Test
    void scheduleRepositoryFindsScheduleByTenantSourceAppAndId() {
        ReportScheduleMapper mapper = mock(ReportScheduleMapper.class);
        when(mapper.insert(any(ReportScheduleEntity.class))).thenReturn(1);
        when(mapper.findById(1L, 1L, 901L))
                .thenReturn(Optional.of(enabledEntity(901L, 1L, 7788L)));
        MybatisReportScheduleRepository repository = new MybatisReportScheduleRepository(mapper);

        repository.insert(enabledSchedule(901L, 1L, 7788L));

        Optional<ReportSchedule> found = repository.findById(1L, 1L, 901L);

        assertThat(found).isPresent();
        assertThat(found.orElseThrow().status()).isEqualTo(ReportScheduleStatus.ENABLED);
    }

    private ReportSchedule enabledSchedule(Long id, Long tenantId, Long scheduledTaskScheduleId) {
        ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
        return new ReportSchedule(id, tenantId, 1L, 201L, "monthly-report", 301L, ReportSchedule.SelectionMode.FIXED, 900L, scheduledTaskScheduleId,
                "Monthly report", "Asia/Hong_Kong", "0 0 9 * * *", mapper.createObjectNode(), 1001L,
                mapper.createObjectNode(), mapper.createObjectNode(), ReportScheduleStatus.ENABLED, null, null,
                null, now.plusSeconds(3600), 1001L, 1001L, now, now, 0L);
    }

    private ReportScheduleEntity enabledEntity(Long id, Long tenantId, Long scheduledTaskScheduleId) {
        ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
        ReportScheduleEntity entity = new ReportScheduleEntity();
        entity.setId(id);
        entity.setTenantId(tenantId);
        entity.setSourceAppId(1L);
        entity.setReportDefinitionId(201L);
        entity.setReportCode("monthly-report");
        entity.setReportVersionId(301L);
        entity.setSelectionMode(ReportSchedule.SelectionMode.FIXED.name());
        entity.setRouteBindingId(900L);
        entity.setScheduledTaskScheduleId(scheduledTaskScheduleId);
        entity.setScheduleName("Monthly report");
        entity.setTimezone("Asia/Hong_Kong");
        entity.setCronExpression("0 0 9 * * *");
        entity.setParametersJson(mapper.createObjectNode().toString());
        entity.setExecutionPrincipalId(1001L);
        entity.setNotificationPolicyJson(mapper.createObjectNode().toString());
        entity.setSharePolicyJson(mapper.createObjectNode().toString());
        entity.setStatus(ReportScheduleStatus.ENABLED.name());
        entity.setNextTriggerAt(now.plusSeconds(3600));
        entity.setCreatedBy(1001L);
        entity.setUpdatedBy(1001L);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        entity.setVersionNo(0L);
        return entity;
    }
}
