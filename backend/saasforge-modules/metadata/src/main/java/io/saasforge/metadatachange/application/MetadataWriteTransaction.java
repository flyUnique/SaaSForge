package io.saasforge.metadatachange.application;

import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class MetadataWriteTransaction {
    private MetadataWriteTransaction() { }
    public static void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Metadata append requires an existing write transaction");
        }
    }
}
