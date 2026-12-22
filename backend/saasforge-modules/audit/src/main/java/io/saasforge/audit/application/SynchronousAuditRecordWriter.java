package io.saasforge.audit.application;

import io.saasforge.audit.adapter.event.AuditRecordEventMapper;
import io.saasforge.audit.event.AuditRecordEvent;
import io.saasforge.audit.port.AuditLogRepository;
import io.saasforge.audit.port.AuditRecordWriter;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.event.model.EventEnvelope;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Objects;

/** Central audit policy and persistence, atomically joined to the caller's write transaction. */
public final class SynchronousAuditRecordWriter implements AuditRecordWriter {
    private final AuditLogRepository repository;
    private final AuditRecordEventMapper mapper;
    private final TransactionTemplate transaction;

    public SynchronousAuditRecordWriter(AuditLogRepository repository, AuditRecordEventMapper mapper,
            PlatformTransactionManager transactionManager) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.transaction = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
    }

    @Override
    public void append(AuditRecordEvent event) {
        Objects.requireNonNull(event, "event");
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("synchronous audit cannot append in a read-only transaction");
        }
        var envelope = new EventEnvelope(MybatisPlusIdGenerator.nextId().toString(), event.eventType(), event.schemaVersion(),
                event.aggregateType(), event.aggregateId(), event.occurredAt(), event.payload(), event.eventContext().values());
        transaction.executeWithoutResult(status -> repository.append(mapper.toRecord(envelope)));
    }
}
