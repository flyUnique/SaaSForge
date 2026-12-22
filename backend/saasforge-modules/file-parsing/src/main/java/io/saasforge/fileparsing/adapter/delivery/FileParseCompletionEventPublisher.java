package io.saasforge.fileparsing.adapter.delivery;

import io.saasforge.event.model.StandardEventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionEvent;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.port.FileParseCompletionPublisher;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Objects;

/** Required Outbox enqueue participates in the same transaction as the completion state transition. */
public final class FileParseCompletionEventPublisher implements FileParseCompletionPublisher {
    private final EventPublisher publisher;
    private final AppContextResolver apps;
    public FileParseCompletionEventPublisher(EventPublisher publisher, AppContextResolver apps) {
        this.publisher = Objects.requireNonNull(publisher); this.apps = Objects.requireNonNull(apps);
    }
    @Override public void publish(FileParseCompletionFact fact) {
        Objects.requireNonNull(fact, "fact is required");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("file parse completion publication requires a transaction");
        }
        AppContext app = apps.requireAppContext(fact.scope().sourceAppId());
        if (!fact.scope().sourceAppId().equals(app.appId())) {
            throw new IllegalArgumentException("completion App context mismatch");
        }
        publisher.publishRequired(new FileParseCompletionEvent(fact),
                new StandardEventContext(fact.scope().tenantId(), app, fact.traceId()).toEventContext());
    }
}
