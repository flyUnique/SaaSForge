package io.saasforge.messaging.asynctask.adapter.retention;

import io.saasforge.asynctask.port.AsyncJobDeletionListener;
import io.saasforge.messaging.asynctask.adapter.persistence.mybatis.AsyncJobMessageTargetMapper;
import io.saasforge.security.ExecutionScope;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.List;
import java.util.Objects;

/** Parent jobs are already locked and terminal; release only their exact scoped technical bindings in that transaction. */
public final class AsyncJobMessageTargetDeletionListener implements AsyncJobDeletionListener {
    private final AsyncJobMessageTargetMapper mapper;
    public AsyncJobMessageTargetDeletionListener(AsyncJobMessageTargetMapper mapper) { this.mapper=Objects.requireNonNull(mapper); }
    @Override public void beforeDelete(ExecutionScope scope,Long tenantId,Long appId,List<Long> jobIds) {
        Objects.requireNonNull(scope).validate(tenantId,appId);var ids=List.copyOf(jobIds);if (ids.isEmpty()) return;
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("MQ target cleanup requires an active deletion transaction");
        if (!mapper.unsettledJobs(scope.name(),tenantId,appId,ids).isEmpty()) throw new IllegalStateException("MQ_JOB_TRIGGERS_IN_FLIGHT");
        mapper.deleteForJobs(scope.name(),tenantId,appId,ids);
    }
}
