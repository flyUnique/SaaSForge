package io.saasforge.audit.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.audit.domain.AuditLogRecord;
import io.saasforge.audit.domain.AuditLogSearchCriteria;
import io.saasforge.audit.port.AuditLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;

public class AuditLogQueryService {

    private static final Logger log = LoggerFactory.getLogger(AuditLogQueryService.class);

    private final AuditLogRepository repository;
    private final ObjectMapper objectMapper;

    public AuditLogQueryService(AuditLogRepository repository, ObjectMapper objectMapper) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public AuditLogPage list(AuditLogQuery query) {
        AuditLogQuery requiredQuery = Objects.requireNonNull(query, "query must not be null");
        AuditLogSearchCriteria criteria = new AuditLogSearchCriteria(
                io.saasforge.security.ExecutionScope.APP,
                requiredQuery.context().appId(),
                requiredQuery.context().tenantId(),
                requiredQuery.action(),
                requiredQuery.resourceType(),
                requiredQuery.resourceId(),
                requiredQuery.traceId(),
                requiredQuery.occurredFrom(),
                requiredQuery.occurredTo()
        );
        List<AuditLogView> items = repository.findPage(criteria, requiredQuery.offset(), requiredQuery.pageSize())
                .stream()
                .map(this::toView)
                .toList();
        long total = repository.count(criteria);
        log.info("auditLogsListed appId={} tenantId={} action={} resourceType={} traceIdPresent={} pageNo={} pageSize={} returnedCount={} total={}",
                requiredQuery.context().appId(), requiredQuery.context().tenantId(), requiredQuery.action(),
                requiredQuery.resourceType(), requiredQuery.traceId() != null && !requiredQuery.traceId().isBlank(),
                requiredQuery.pageNo(), requiredQuery.pageSize(), items.size(), total);
        return new AuditLogPage(
                items,
                total,
                requiredQuery.pageNo(),
                requiredQuery.pageSize()
        );
    }

    private AuditLogView toView(AuditLogRecord record) {
        return new AuditLogView(
                record.eventId(),
                record.eventType(),
                record.schemaVersion(),
                record.actorType(),
                record.actorId(),
                record.actorName(),
                record.action(),
                record.resourceType(),
                record.resourceId(),
                record.resourceCode(),
                record.outcome(),
                record.failureReason(),
                record.occurredAt(),
                record.traceId(),
                record.payloadSensitivity(),
                record.payloadPersistencePolicy(),
                serializePayload(record),
                record.createdAt()
        );
    }

    private String serializePayload(AuditLogRecord record) {
        try {
            return objectMapper.writeValueAsString(record.payload());
        } catch (JacksonException exception) {
            throw new IllegalStateException("failed to serialize audit log payload", exception);
        }
    }
}
