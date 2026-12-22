package io.saasforge.retention.port;

import io.saasforge.retention.core.RetentionCleanupContext;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Serialize irreversible cleanup with Hold creation for the same scoped resource target.
 * Implementations retain the resource lock while executing the action outside database transactions.
 * The action must independently verify an already committed cleanup intent before physical IO.
 */
public interface RetentionPhysicalCleanupGuard {
    /** Opaque evidence supplied only to the active coordinator batch. */
    interface BatchLock { }

    /** Opaque evidence of the exact Job and both physical Hold scopes during the synchronous callback. */
    interface Proof { }

    default boolean executeWithProof(RetentionCleanupContext context, String resourceTargetCode, Long resourceId,
            Long originalAppId, BatchLock batchLock, Predicate<Proof> action) {
        return false;
    }

    /** Additional original scope when a coordinator already owns another scope: never wait in reverse order. */
    default boolean tryExecuteIfNotHeld(RetentionCleanupContext context, String resourceTargetCode,
            Long resourceId, BooleanSupplier action) { return false; }

    boolean executeIfNotHeld(RetentionCleanupContext context, String resourceTargetCode,
            Long resourceId, BooleanSupplier action);
}
