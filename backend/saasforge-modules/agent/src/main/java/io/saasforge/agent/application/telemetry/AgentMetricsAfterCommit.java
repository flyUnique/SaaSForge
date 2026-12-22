package io.saasforge.agent.application.telemetry;

import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Process-local metrics describe committed facts and cannot change their outcome. */
public final class AgentMetricsAfterCommit {
    private AgentMetricsAfterCommit() {}

    public static void record(Runnable measurement) {
        Runnable safe =
                () -> {
                    try {
                        measurement.run();
                    } catch (RuntimeException unavailable) {
                        LoggerFactory.getLogger(AgentMetricsAfterCommit.class)
                                .warn(
                                        "Agent metric unavailable: {}",
                                        unavailable.getClass().getSimpleName());
                    }
                };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            safe.run();
                        }
                    });
        } else {
            safe.run();
        }
    }
}
