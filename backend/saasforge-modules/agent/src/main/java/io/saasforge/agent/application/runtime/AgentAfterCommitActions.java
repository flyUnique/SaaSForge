package io.saasforge.agent.application.runtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Objects;

/**
 * Leaves the completed transaction before invoking control services that own their transactions.
 */
public final class AgentAfterCommitActions {
    private static final Logger LOG = LoggerFactory.getLogger(AgentAfterCommitActions.class);
    private final TransactionOperations outsideTransaction;

    public AgentAfterCommitActions(TransactionOperations outsideTransaction) {
        this.outsideTransaction = Objects.requireNonNull(outsideTransaction);
    }

    public void run(Runnable action) {
        Runnable invoke =
                () -> {
                    try {
                        outsideTransaction.executeWithoutResult(status -> action.run());
                    } catch (RuntimeException failure) {
                        // The committed Run/approval is authoritative. The persisted reconciliation
                        // query retries the signal.
                        LOG.warn(
                                "agentControlSignalFailed exceptionType={}",
                                failure.getClass().getName());
                    }
                };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            invoke.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        invoke.run();
                    }
                });
    }
}
