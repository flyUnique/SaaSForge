package io.saasforge.cache.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class CachePolicyChangeNotifier {
    private static final Logger LOG = LoggerFactory.getLogger(CachePolicyChangeNotifier.class);
    private final Runnable refresh;
    private final Runnable publish;
    public CachePolicyChangeNotifier(Runnable refresh, Runnable publish) { this.refresh = refresh; this.publish = publish; }
    public void afterCommit() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Policy notification requires a transaction");
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try { refresh.run(); } catch (RuntimeException failure) { LOG.warn("Policy saved; local refresh pending ({})", failure.getClass().getSimpleName()); }
                try { publish.run(); } catch (RuntimeException failure) { LOG.warn("Policy saved; peer notification pending ({})", failure.getClass().getSimpleName()); }
            }
        });
    }
}
