package io.saasforge.fileparsing.adapter.concurrency;

import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

final class FileParseScopedLimiter {

    private final Semaphore global;
    private final int perTenantLimit;
    private final ConcurrentHashMap<Long, TenantGate> tenantGates = new ConcurrentHashMap<>();

    FileParseScopedLimiter(int globalLimit, int perTenantLimit) {
        this.global = new Semaphore(globalLimit, true);
        this.perTenantLimit = perTenantLimit;
    }

    Permit tryAcquire(Long tenantId) {
        TenantGate gate = retain(tenantId);
        if (!gate.semaphore.tryAcquire()) {
            releaseReference(tenantId, gate);
            return null;
        }
        if (!global.tryAcquire()) {
            gate.semaphore.release();
            releaseReference(tenantId, gate);
            return null;
        }
        return new Permit(() -> release(tenantId, gate));
    }

    Permit acquire(Long tenantId, String interruptionErrorCode) {
        TenantGate gate = retain(tenantId);
        boolean tenantAcquired = false;
        try {
            gate.semaphore.acquire();
            tenantAcquired = true;
            global.acquire();
            return new Permit(() -> release(tenantId, gate));
        } catch (InterruptedException exception) {
            if (tenantAcquired) {
                gate.semaphore.release();
            }
            releaseReference(tenantId, gate);
            Thread.currentThread().interrupt();
            throw new FileParseStageExecutionException(interruptionErrorCode, true, exception);
        }
    }

    private TenantGate retain(Long tenantId) {
        return tenantGates.compute(tenantId, (ignored, existing) -> {
            TenantGate gate = existing == null ? new TenantGate(perTenantLimit) : existing;
            gate.references.incrementAndGet();
            return gate;
        });
    }

    private void release(Long tenantId, TenantGate gate) {
        global.release();
        gate.semaphore.release();
        releaseReference(tenantId, gate);
    }

    private void releaseReference(Long tenantId, TenantGate gate) {
        tenantGates.computeIfPresent(tenantId, (ignored, current) -> {
            if (current != gate) {
                return current;
            }
            return current.references.decrementAndGet() == 0 ? null : current;
        });
    }

    private static final class TenantGate {

        private final Semaphore semaphore;
        private final AtomicInteger references = new AtomicInteger();

        private TenantGate(int permits) {
            this.semaphore = new Semaphore(permits, true);
        }
    }

    static final class Permit implements AutoCloseable {

        private final Runnable release;
        private final AtomicBoolean released = new AtomicBoolean();

        private Permit(Runnable release) {
            this.release = release;
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                release.run();
            }
        }
    }
}
