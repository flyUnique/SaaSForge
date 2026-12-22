package io.saasforge.iam.port;

/** Checks module-owned retained references inside the tenant deletion transaction. */
@FunctionalInterface
public interface IamTenantDeletionGuard {
    void requireDeletable(Long tenantId);

    /** Removes explicitly disposable data after every deletion guard has passed. */
    default void removeDisposableData(Long tenantId) { }
}
