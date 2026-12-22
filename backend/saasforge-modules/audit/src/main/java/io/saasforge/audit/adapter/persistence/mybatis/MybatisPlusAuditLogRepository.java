package io.saasforge.audit.adapter.persistence.mybatis;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.audit.domain.AuditLogRecord;
import io.saasforge.audit.domain.AuditLogSearchCriteria;
import io.saasforge.audit.event.AuditOutcome;
import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import io.saasforge.audit.event.AuditRetentionClass;
import io.saasforge.audit.port.AuditLogRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public class MybatisPlusAuditLogRepository implements AuditLogRepository {

    private final AuditLogMapper mapper;
    private final ObjectMapper objectMapper;

    public MybatisPlusAuditLogRepository(AuditLogMapper mapper, ObjectMapper objectMapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public void append(AuditLogRecord record) {
        AuditLogRecord requiredRecord = Objects.requireNonNull(record, "record must not be null");
        AuditLogEntity entity = toEntity(requiredRecord);
        mapper.insertIgnoreDuplicateEvent(entity);
    }

    @Override
    public List<AuditLogRecord> findPage(AuditLogSearchCriteria criteria, int offset, int limit) {
        validatePage(offset, limit);
        return mapper.selectList(pageQuery(Objects.requireNonNull(criteria, "criteria must not be null"))
                        .last("LIMIT " + limit + " OFFSET " + offset))
                .stream()
                .map(this::toRecord)
                .toList();
    }

    @Override
    public long count(AuditLogSearchCriteria criteria) {
        return mapper.selectCount(query(Objects.requireNonNull(criteria, "criteria must not be null")));
    }

    private AuditLogEntity toEntity(AuditLogRecord record) {
        AuditLogEntity entity = new AuditLogEntity();
        entity.setId(MybatisPlusIdGenerator.nextId());
        entity.setExecutionScope(record.executionScope().name());
        entity.setSourceAppId(record.sourceAppId());
        entity.setTenantId(record.tenantId());
        entity.setEventId(record.eventId());
        entity.setEventType(record.eventType());
        entity.setSchemaVersion(record.schemaVersion());
        entity.setActorType(record.actorType());
        entity.setActorId(record.actorId());
        entity.setActorName(record.actorName());
        entity.setExecutionReference(record.executionReference());
        entity.setAction(record.action());
        entity.setResourceType(record.resourceType());
        entity.setResourceId(record.resourceId());
        entity.setResourceCode(record.resourceCode());
        entity.setOutcome(record.outcome().name());
        entity.setFailureReason(record.failureReason());
        entity.setOccurredAt(record.occurredAt());
        entity.setTraceId(record.traceId());
        entity.setClientIp(record.clientIp());
        entity.setUserAgent(record.userAgent());
        entity.setPayloadSensitivity(record.payloadSensitivity().name());
        entity.setPayloadPersistencePolicy(record.payloadPersistencePolicy().name());
        entity.setRetentionClass(record.retentionClass().name());
        entity.setRetentionUntil(record.retentionUntil());
        entity.setPayloadRedactedAt(record.payloadRedactedAt());
        entity.setPayload(serializePayload(record));
        entity.setCreatedAt(record.createdAt());
        return entity;
    }

    private String serializePayload(AuditLogRecord record) {
        try {
            return objectMapper.writeValueAsString(record.payload());
        } catch (JacksonException exception) {
            throw new IllegalStateException("failed to serialize audit log payload", exception);
        }
    }

    private com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AuditLogEntity> query(
            AuditLogSearchCriteria criteria
    ) {
        return Wrappers.lambdaQuery(AuditLogEntity.class)
                .eq(AuditLogEntity::getExecutionScope, criteria.executionScope().name())
                .eq(criteria.sourceAppId() != null, AuditLogEntity::getSourceAppId, criteria.sourceAppId())
                .isNull(criteria.sourceAppId() == null, AuditLogEntity::getSourceAppId)
                .eq(AuditLogEntity::getTenantId, criteria.tenantId())
                .eq(criteria.action() != null, AuditLogEntity::getAction, criteria.action())
                .eq(criteria.resourceType() != null, AuditLogEntity::getResourceType, criteria.resourceType())
                .eq(criteria.resourceId() != null, AuditLogEntity::getResourceId, criteria.resourceId())
                .eq(criteria.traceId() != null, AuditLogEntity::getTraceId, criteria.traceId())
                .ge(criteria.occurredFrom() != null, AuditLogEntity::getOccurredAt, criteria.occurredFrom())
                .le(criteria.occurredTo() != null, AuditLogEntity::getOccurredAt, criteria.occurredTo());
    }

    private com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AuditLogEntity> pageQuery(
            AuditLogSearchCriteria criteria
    ) {
        return query(criteria)
                .orderByDesc(AuditLogEntity::getOccurredAt, AuditLogEntity::getId);
    }

    private AuditLogRecord toRecord(AuditLogEntity entity) {
        return new AuditLogRecord(
                io.saasforge.security.ExecutionScope.valueOf(entity.getExecutionScope()),
                entity.getSourceAppId(),
                entity.getTenantId(),
                entity.getEventId(),
                entity.getEventType(),
                entity.getSchemaVersion(),
                entity.getActorType(),
                entity.getActorId(),
                entity.getActorName(),
                entity.getExecutionReference(),
                entity.getAction(),
                entity.getResourceType(),
                entity.getResourceId(),
                entity.getResourceCode(),
                AuditOutcome.valueOf(entity.getOutcome()),
                entity.getFailureReason(),
                entity.getOccurredAt(),
                entity.getTraceId(),
                entity.getClientIp(),
                entity.getUserAgent(),
                AuditPayloadSensitivity.valueOf(entity.getPayloadSensitivity()),
                AuditPayloadPersistencePolicy.valueOf(entity.getPayloadPersistencePolicy()),
                AuditRetentionClass.valueOf(entity.getRetentionClass()),
                entity.getRetentionUntil(),
                entity.getPayloadRedactedAt(),
                deserializePayload(entity.getPayload()),
                entity.getCreatedAt()
        );
    }

    private Map<String, Object> deserializePayload(String payload) {
        try {
            return objectMapper.readValue(payload, new TypeReference<>() {
            });
        } catch (JacksonException exception) {
            throw new IllegalStateException("failed to deserialize audit log payload", exception);
        }
    }

    private static void validatePage(int offset, int limit) {
        if (offset < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
    }

}
