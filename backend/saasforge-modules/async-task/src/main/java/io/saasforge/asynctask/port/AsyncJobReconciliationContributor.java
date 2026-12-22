package io.saasforge.asynctask.port;

/** Reconciles at most limit durable associations before due-job scanning. Implementations perform database work only. */
@FunctionalInterface
public interface AsyncJobReconciliationContributor {
    void reconcile(int limit);
}
