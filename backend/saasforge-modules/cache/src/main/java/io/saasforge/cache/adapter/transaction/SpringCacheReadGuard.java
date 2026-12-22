package io.saasforge.cache.adapter.transaction;

import io.saasforge.cache.port.CacheReadGuard;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Transactional callers retain their own connection, thread and snapshot. */
public final class SpringCacheReadGuard implements CacheReadGuard {
    @Override public boolean allowSharedCache() { return !TransactionSynchronizationManager.isActualTransactionActive(); }
    @Override public boolean isReadOnlyTransaction() {
        return TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isCurrentTransactionReadOnly();
    }
}
