package io.saasforge.asynctask.port;

import io.saasforge.security.ExecutionScope;

import java.util.List;

/** Owned reference cleanup, invoked for locked eligible jobs in the deletion transaction. */
public interface AsyncJobDeletionListener {

    void beforeDelete(ExecutionScope executionScope, Long tenantId, Long sourceAppId, List<Long> jobIds);
}
