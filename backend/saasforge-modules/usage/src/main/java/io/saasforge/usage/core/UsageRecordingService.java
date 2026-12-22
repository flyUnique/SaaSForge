package io.saasforge.usage.core;

import io.saasforge.usage.UsageCompletion;
import io.saasforge.usage.UsageRecord;
import io.saasforge.usage.port.UsageRecorder;
import io.saasforge.usage.port.UsageRetentionPort;
import io.saasforge.usage.port.UsageStore;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class UsageRecordingService implements UsageRecorder, UsageRetentionPort {
    private final UsageStore store;
    private final TransactionTemplate transaction;
    public UsageRecordingService(UsageStore store, PlatformTransactionManager manager) {
        this.store = Objects.requireNonNull(store, "store");
        this.transaction = new TransactionTemplate(Objects.requireNonNull(manager, "manager"));
    }
    @Override public void append(UsageRecord record) {
        requireWriteTransaction();
        transaction.executeWithoutResult(status -> store.append(record));
    }
    @Override public boolean complete(Long sourceAppId, Long tenantId, Long recordId, UsageCompletion completion) {
        requireWriteTransaction();
        return Boolean.TRUE.equals(transaction.execute(status -> store.complete(sourceAppId, tenantId, recordId, completion)));
    }
    @Override public boolean hasLegalHold(Long app, Long tenant, String source, String resource, List<String> ids) {
        return store.hasLegalHold(app, tenant, source, resource, ids);
    }
    @Override public List<String> findRetainedResourceIds(Long app, Long tenant, String source, String resource,
            List<String> ids, Instant cutoff) {
        requireWriteTransaction();
        return Objects.requireNonNull(transaction.execute(status -> store.findRetainedResourceIds(app, tenant, source, resource, ids, cutoff)));
    }
    @Override public long deleteByResources(Long app, Long tenant, String source, String resource, List<String> ids, Instant cutoff) {
        requireWriteTransaction();
        return Objects.requireNonNull(transaction.execute(status -> store.deleteByResources(app, tenant, source, resource, ids, cutoff)));
    }
    private static void requireWriteTransaction() {
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("usage cannot mutate a read-only transaction");
        }
    }
}
