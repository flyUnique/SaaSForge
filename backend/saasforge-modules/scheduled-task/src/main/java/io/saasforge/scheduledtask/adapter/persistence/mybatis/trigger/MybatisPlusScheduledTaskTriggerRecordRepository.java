package io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecordPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecordPageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusScheduledTaskTriggerRecordRepository implements ScheduledTaskTriggerRecordRepository {

    private final ScheduledTaskTriggerRecordMapper mapper;
    private final ScheduledTaskTriggerRecordEntityConverter converter;

    public MybatisPlusScheduledTaskTriggerRecordRepository(
            ScheduledTaskTriggerRecordMapper mapper,
            ScheduledTaskTriggerRecordEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(ScheduledTaskTriggerRecord record) {
        mapper.insert(converter.toEntity(record));
    }

    @Override
    public Optional<ScheduledTaskTriggerRecord> insertIfAbsent(ScheduledTaskTriggerRecord record) {
        Objects.requireNonNull(record, "record must not be null");
        try {
            insert(record);
            return Optional.of(record);
        } catch (DuplicateKeyException ex) {
            return findByFireIdentity(
                    record.tenantId(),
                    record.scheduleId(),
                    record.scheduledFireAt(),
                    record.fireInstanceKey()
            );
        }
    }

    @Override
    public boolean updateIfVersionMatches(ScheduledTaskTriggerRecord record, long expectedVersionNo) {
        Objects.requireNonNull(record, "record must not be null");
        return mapper.update(
                converter.toEntity(record),
                Wrappers.lambdaUpdate(ScheduledTaskTriggerRecordEntity.class)
                        .eq(ScheduledTaskTriggerRecordEntity::getTenantId, record.tenantId())
                        .eq(ScheduledTaskTriggerRecordEntity::getId, record.id())
                        .eq(ScheduledTaskTriggerRecordEntity::getVersionNo, expectedVersionNo)
        ) == 1;
    }

    @Override
    public Optional<ScheduledTaskTriggerRecord> findById(Long tenantId, Long triggerRecordId) {
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(ScheduledTaskTriggerRecordEntity.class)
                        .eq(ScheduledTaskTriggerRecordEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                        .eq(ScheduledTaskTriggerRecordEntity::getId, Objects.requireNonNull(triggerRecordId, "triggerRecordId must not be null"))))
                .map(converter::toDomain);
    }

    private Optional<ScheduledTaskTriggerRecord> findByFireIdentity(
            Long tenantId,
            Long scheduleId,
            Instant scheduledFireAt,
            String fireInstanceKey
    ) {
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(ScheduledTaskTriggerRecordEntity.class)
                        .eq(ScheduledTaskTriggerRecordEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                        .eq(ScheduledTaskTriggerRecordEntity::getScheduleId, Objects.requireNonNull(scheduleId, "scheduleId must not be null"))
                        .eq(ScheduledTaskTriggerRecordEntity::getScheduledFireAt, Objects.requireNonNull(scheduledFireAt, "scheduledFireAt must not be null"))
                        .eq(ScheduledTaskTriggerRecordEntity::getFireInstanceKey, Objects.requireNonNull(fireInstanceKey, "fireInstanceKey must not be null"))))
                .map(converter::toDomain);
    }

    @Override
    public java.util.List<ScheduledTaskTriggerRecord> findRunningByScheduleId(Long tenantId, Long scheduleId) {
        return mapper.selectList(Wrappers.lambdaQuery(ScheduledTaskTriggerRecordEntity.class)
                        .eq(ScheduledTaskTriggerRecordEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                        .eq(ScheduledTaskTriggerRecordEntity::getScheduleId, Objects.requireNonNull(scheduleId, "scheduleId must not be null"))
                        .eq(ScheduledTaskTriggerRecordEntity::getStatus, ScheduledTaskTriggerStatus.RUNNING.name())
                        .orderByAsc(ScheduledTaskTriggerRecordEntity::getId))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public java.util.List<ScheduledTaskTriggerRecord> findRunningByAsyncJobId(Long tenantId, Long sourceAppId, Long asyncJobId) {
        return mapper.selectList(Wrappers.lambdaQuery(ScheduledTaskTriggerRecordEntity.class)
                        .eq(ScheduledTaskTriggerRecordEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                        .eq(ScheduledTaskTriggerRecordEntity::getSourceAppId, Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"))
                        .eq(ScheduledTaskTriggerRecordEntity::getExecutionScope, "APP")
                        .eq(ScheduledTaskTriggerRecordEntity::getAsyncJobId, Objects.requireNonNull(asyncJobId, "asyncJobId must not be null"))
                        .eq(ScheduledTaskTriggerRecordEntity::getStatus, ScheduledTaskTriggerStatus.RUNNING.name())
                        .orderByAsc(ScheduledTaskTriggerRecordEntity::getId))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public java.util.List<ScheduledTaskTriggerRecord> findRunningPlatformByAsyncJobId(Long tenantId, Long asyncJobId) {
        io.saasforge.security.ExecutionScope.PLATFORM.validate(tenantId, null);
        return mapper.selectList(Wrappers.lambdaQuery(ScheduledTaskTriggerRecordEntity.class)
                        .eq(ScheduledTaskTriggerRecordEntity::getTenantId, tenantId)
                        .eq(ScheduledTaskTriggerRecordEntity::getExecutionScope, "PLATFORM")
                        .isNull(ScheduledTaskTriggerRecordEntity::getSourceAppId)
                        .eq(ScheduledTaskTriggerRecordEntity::getAsyncJobId, Objects.requireNonNull(asyncJobId, "asyncJobId must not be null"))
                        .eq(ScheduledTaskTriggerRecordEntity::getStatus, ScheduledTaskTriggerStatus.RUNNING.name())
                        .orderByAsc(ScheduledTaskTriggerRecordEntity::getId))
                .stream().map(converter::toDomain).toList();
    }

    @Override
    public ScheduledTaskTriggerRecordPage page(ScheduledTaskTriggerRecordPageQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        LambdaQueryWrapper<ScheduledTaskTriggerRecordEntity> wrapper = Wrappers.lambdaQuery(ScheduledTaskTriggerRecordEntity.class)
                .eq(ScheduledTaskTriggerRecordEntity::getTenantId, Objects.requireNonNull(query.tenantId(), "tenantId must not be null"));
        if (query.sourceAppId() != null) {
            wrapper.and(visible -> visible
                    .nested(app -> app.eq(ScheduledTaskTriggerRecordEntity::getExecutionScope, "APP")
                            .eq(ScheduledTaskTriggerRecordEntity::getSourceAppId, query.sourceAppId()))
                    .or(platform -> platform.eq(ScheduledTaskTriggerRecordEntity::getExecutionScope, "PLATFORM")
                            .apply("""
                                    definition_id in (select id from scheduled_task_definition
                                    where status <> 'ARCHIVED'
                                    and ((metadata_scope = 'GLOBAL' and app_id is null)
                                        or (metadata_scope = 'APP' and app_id = {0})))
                                    """, query.sourceAppId())));
        }
        if (query.scheduleId() != null) {
            wrapper.eq(ScheduledTaskTriggerRecordEntity::getScheduleId, query.scheduleId());
        }
        if (query.status() != null) {
            wrapper.eq(ScheduledTaskTriggerRecordEntity::getStatus, query.status().name());
        }
        wrapper.orderByDesc(ScheduledTaskTriggerRecordEntity::getCreatedAt)
                .orderByDesc(ScheduledTaskTriggerRecordEntity::getId);
        Page<ScheduledTaskTriggerRecordEntity> page = mapper.selectPage(new Page<>(query.pageNo(), query.pageSize()), wrapper);
        return new ScheduledTaskTriggerRecordPage(
                page.getRecords().stream().map(converter::toDomain).toList(),
                page.getTotal(),
                query.pageNo(),
                query.pageSize()
        );
    }
}
