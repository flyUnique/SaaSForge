package io.saasforge.sandbox.autoconfigure;

import io.saasforge.sandbox.application.reconcile.SandboxExpiryReconciler;
import io.saasforge.sandbox.application.reconcile.SandboxOperationReconciler;
import io.saasforge.sandbox.application.reconcile.SandboxPhysicalSessionReconciler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Duration;
import java.time.Clock;
import java.util.Objects;

/** Local wake-up only: persisted scope, row locks and CAS remain the source of authority. */
public final class SandboxMaintenance implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(SandboxMaintenance.class);
    private final SandboxExpiryReconciler expiry;
    private final SandboxOperationReconciler operations;
    private final SandboxPhysicalSessionReconciler physicalSessions;
    private final Duration interval;
    private final int batchSize;
    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();

    public SandboxMaintenance(
            SandboxExpiryReconciler expiry,
            SandboxOperationReconciler operations,
            SandboxPhysicalSessionReconciler physicalSessions,
            Duration interval,
            int batchSize,
            Clock clock
    ) {
        this.expiry = Objects.requireNonNull(expiry);
        this.operations = Objects.requireNonNull(operations);
        this.physicalSessions = Objects.requireNonNull(physicalSessions);
        if (interval == null || interval.compareTo(Duration.ofSeconds(1)) < 0 || batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException("maintenance interval must be >= 1s and batch-size between 1 and 1000");
        }
        this.interval = interval;
        this.batchSize = batchSize;
        scheduler.setClock(Objects.requireNonNull(clock));
    }

    public void start() {
        scheduler.setThreadNamePrefix("sandbox-maintenance-");
        scheduler.setPoolSize(1);
        scheduler.initialize();
        scheduler.scheduleWithFixedDelay(this::runOnce, scheduler.getClock().instant().plus(interval), interval);
    }

    public void runOnce() {
        runSafely("expiry", () -> expiry.runOnce(batchSize));
        runSafely("physical-session", () -> physicalSessions.runOnce(batchSize));
        runSafely("reconciliation", () -> operations.runOnce(batchSize));
    }

    private static void runSafely(String phase, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException exception) {
            LOG.warn("Sandbox maintenance phase={} failed errorType={}", phase, exception.getClass().getSimpleName());
        }
    }

    @Override
    public void close() {
        scheduler.shutdown();
    }
}
