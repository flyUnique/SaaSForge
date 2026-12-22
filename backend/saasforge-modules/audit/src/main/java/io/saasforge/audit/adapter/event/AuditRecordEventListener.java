package io.saasforge.audit.adapter.event;

import io.saasforge.audit.event.AuditRecordEvent;
import io.saasforge.audit.port.AuditLogRepository;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;

public final class AuditRecordEventListener implements DomainEventListener {

    private final AuditLogRepository repository;
    private final AuditRecordEventMapper mapper;
    private final TransactionTemplate appendTransaction;

    public AuditRecordEventListener(AuditLogRepository repository, AuditRecordEventMapper mapper,
            PlatformTransactionManager transactionManager) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.appendTransaction = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
        this.appendTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public String listenerName() {
        return "audit-record-log-writer";
    }

    @Override
    public String eventType() {
        return AuditRecordEvent.EVENT_TYPE;
    }

    @Override
    public EventDispatchMode dispatchMode() {
        return EventDispatchMode.SYNC_AFTER_COMMIT;
    }

    @Override
    public void onEvent(EventEnvelope envelope) {
        var record = mapper.toRecord(envelope);
        appendTransaction.executeWithoutResult(status -> repository.append(record));
    }
}
