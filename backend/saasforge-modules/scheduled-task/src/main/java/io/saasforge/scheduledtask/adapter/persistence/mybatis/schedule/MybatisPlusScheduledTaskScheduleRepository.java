package io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordEntity;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordMapper;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusScheduledTaskScheduleRepository implements ScheduledTaskScheduleRepository {

    private final ScheduledTaskScheduleMapper mapper;
    private final ScheduledTaskTriggerRecordMapper triggerMapper;
    private final ScheduledTaskScheduleEntityConverter converter;

    public MybatisPlusScheduledTaskScheduleRepository(
            ScheduledTaskScheduleMapper mapper,
            ScheduledTaskTriggerRecordMapper triggerMapper,
            ScheduledTaskScheduleEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.triggerMapper = Objects.requireNonNull(triggerMapper, "triggerMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(ScheduledTaskSchedule schedule) {
        mapper.insert(converter.toEntity(schedule));
    }

    @Override
    public boolean updateIfVersionMatches(ScheduledTaskSchedule schedule, long expectedVersionNo) {
        Objects.requireNonNull(schedule, "schedule must not be null");
        return mapper.update(
                converter.toEntity(schedule),
                Wrappers.lambdaUpdate(ScheduledTaskScheduleEntity.class)
                        .eq(ScheduledTaskScheduleEntity::getTenantId, schedule.tenantId())
                        .eq(ScheduledTaskScheduleEntity::getId, schedule.id())
                        .eq(ScheduledTaskScheduleEntity::getVersionNo, expectedVersionNo)
        ) == 1;
    }

    @Override
    public Optional<ScheduledTaskSchedule> findById(Long tenantId, Long scheduleId) {
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(ScheduledTaskScheduleEntity.class)
                        .eq(ScheduledTaskScheduleEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                        .eq(ScheduledTaskScheduleEntity::getId, Objects.requireNonNull(scheduleId, "scheduleId must not be null"))))
                .map(converter::toDomain);
    }

    @Override
    public Optional<ScheduledTaskSchedule> findById(Long scheduleId) {
        return Optional.ofNullable(mapper.selectById(Objects.requireNonNull(scheduleId, "scheduleId must not be null")))
                .map(converter::toDomain);
    }

    @Override
    public Optional<ScheduledTaskSchedule> findByCode(Long tenantId, String scheduleCode) {
        if (scheduleCode == null || scheduleCode.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(ScheduledTaskScheduleEntity.class)
                        .eq(ScheduledTaskScheduleEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                        .eq(ScheduledTaskScheduleEntity::getScheduleCode, scheduleCode)))
                .map(converter::toDomain);
    }

    @Override
    public List<ScheduledTaskSchedule> findEnabled() {
        return mapper.selectList(Wrappers.lambdaQuery(ScheduledTaskScheduleEntity.class)
                        .eq(ScheduledTaskScheduleEntity::getStatus, ScheduledTaskScheduleStatus.ENABLED.name())
                        .orderByAsc(ScheduledTaskScheduleEntity::getTenantId)
                        .orderByAsc(ScheduledTaskScheduleEntity::getScheduleCode))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public boolean hasRunningTrigger(Long tenantId, Long scheduleId) {
        return triggerMapper.selectCount(Wrappers.lambdaQuery(ScheduledTaskTriggerRecordEntity.class)
                .eq(ScheduledTaskTriggerRecordEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                .eq(ScheduledTaskTriggerRecordEntity::getScheduleId, Objects.requireNonNull(scheduleId, "scheduleId must not be null"))
                .eq(ScheduledTaskTriggerRecordEntity::getStatus, ScheduledTaskTriggerStatus.RUNNING.name())) > 0;
    }

    @Override
    public ScheduledTaskSchedulePage page(ScheduledTaskSchedulePageQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        LambdaQueryWrapper<ScheduledTaskScheduleEntity> wrapper = Wrappers.lambdaQuery(ScheduledTaskScheduleEntity.class)
                .eq(ScheduledTaskScheduleEntity::getTenantId, Objects.requireNonNull(query.tenantId(), "tenantId must not be null"));
        if (query.sourceAppId() != null) {
            wrapper.and(visible -> visible
                    .nested(app -> app.eq(ScheduledTaskScheduleEntity::getExecutionScope, "APP")
                            .eq(ScheduledTaskScheduleEntity::getSourceAppId, query.sourceAppId()))
                    .or(platform -> platform.eq(ScheduledTaskScheduleEntity::getExecutionScope, "PLATFORM")
                            .apply("""
                                    definition_id in (select id from scheduled_task_definition
                                    where status <> 'ARCHIVED'
                                    and ((metadata_scope = 'GLOBAL' and app_id is null)
                                        or (metadata_scope = 'APP' and app_id = {0})))
                                    """, query.sourceAppId())));
        }
        if (query.enabled() != null) {
            wrapper.eq(ScheduledTaskScheduleEntity::getStatus,
                    query.enabled() ? ScheduledTaskScheduleStatus.ENABLED.name() : ScheduledTaskScheduleStatus.DISABLED.name());
        }
        if (query.schedulerType() != null) {
            wrapper.eq(ScheduledTaskScheduleEntity::getSchedulerType, query.schedulerType().name());
        }
        if (hasText(query.definitionCode())) {
            wrapper.apply("""
                    definition_id in (select id from scheduled_task_definition
                    where task_code = {0} and status <> 'ARCHIVED'
                    and ((metadata_scope = 'GLOBAL' and app_id is null)
                        or (metadata_scope = 'APP' and (scheduled_task_schedule.execution_scope = 'PLATFORM'
                            or app_id = scheduled_task_schedule.source_app_id))))
                    """, query.definitionCode());
        }
        if (hasText(query.keyword())) {
            wrapper.and(nested -> nested
                    .like(ScheduledTaskScheduleEntity::getScheduleCode, query.keyword())
                    .or()
                    .like(ScheduledTaskScheduleEntity::getScheduleName, query.keyword()));
        }
        wrapper.orderByDesc(ScheduledTaskScheduleEntity::getUpdatedAt)
                .orderByDesc(ScheduledTaskScheduleEntity::getId);
        Page<ScheduledTaskScheduleEntity> page = mapper.selectPage(new Page<>(query.pageNo(), query.pageSize()), wrapper);
        return new ScheduledTaskSchedulePage(
                page.getRecords().stream().map(converter::toDomain).toList(),
                page.getTotal(),
                query.pageNo(),
                query.pageSize()
        );
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
