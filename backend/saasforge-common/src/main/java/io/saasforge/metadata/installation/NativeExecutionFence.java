package io.saasforge.metadata.installation;

import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit live admission carried to the actual probe and owning database write boundary. */
@FunctionalInterface
public interface NativeExecutionFence {
    /** A locked check joins the caller's short database transaction. */
    void requireCurrent(boolean lock);

    default String executionReference() {
        return null;
    }

    static NativeExecutionFence identified(String reference, NativeExecutionFence authority) {
        Objects.requireNonNull(reference);
        Objects.requireNonNull(authority);
        return new NativeExecutionFence() {
            @Override public void requireCurrent(boolean lock) { authority.requireCurrent(lock); }
            @Override public String executionReference() { return reference; }
        };
    }

    default <T> T probe(Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("NATIVE_EXECUTION_PROBE_IN_TRANSACTION");
        requireCurrent(false);
        try {
            return action.get();
        } finally {
            requireCurrent(false);
        }
    }

    default void probe(Runnable action) {
        probe(() -> { action.run(); return null; });
    }
}
