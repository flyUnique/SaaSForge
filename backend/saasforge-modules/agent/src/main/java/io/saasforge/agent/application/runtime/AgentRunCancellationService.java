package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public final class AgentRunCancellationService {

    private static final String AGENT_RUN_CANCEL_REQUESTED = "AGENT_RUN_CANCEL_REQUESTED";

    private final AgentRunHostService coordinator;
    private final AsyncJobControlService jobControl;
    private final org.springframework.transaction.support.TransactionOperations transactions;
    private final AgentAfterCommitActions afterCommit;

    public AgentRunCancellationService(
            AgentRunHostService coordinator,
            AsyncJobControlService jobControl,
            org.springframework.transaction.support.TransactionOperations transactions,
            AgentAfterCommitActions afterCommit) {
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator must not be null");
        this.jobControl = Objects.requireNonNull(jobControl, "jobControl must not be null");
        this.transactions = Objects.requireNonNull(transactions);
        this.afterCommit = Objects.requireNonNull(afterCommit);
    }

    public AgentRunCancellationResult request(
            SecurityContext context, Long runId, String idempotencyKey) {
        SecurityContext requiredContext =
                Objects.requireNonNull(context, "context must not be null");
        return requestScoped(
                new AgentRuntimeScope(requiredContext.tenantId(), requiredContext.appId()),
                runId,
                idempotencyKey,
                requiredContext);
    }

    /**
     * Internal protective cancellation; caller must first authorize its exact persisted Run
     * association.
     */
    public AgentRunCancellationResult requestScoped(
            AgentRuntimeScope scope, Long runId, String idempotencyKey) {
        return requestScoped(scope, runId, idempotencyKey, null);
    }

    private AgentRunCancellationResult requestScoped(
            AgentRuntimeScope scope, Long runId, String idempotencyKey, SecurityContext actor) {
        Objects.requireNonNull(scope, "scope must not be null");
        Long requiredRunId = AgentContracts.requirePositiveId(runId, "runId");
        String requiredIdempotencyKey =
                AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        return transactions.execute(
                status -> {
                    AgentRunCancellationResult result =
                            actor == null
                                    ? coordinator.requestCancellation(scope, requiredRunId)
                                    : coordinator.requestCancellation(scope, requiredRunId, actor);
                    if (result.run().status()
                            == io.saasforge.agent.core.run.AgentRunStatus.CANCEL_REQUESTED) {
                        afterCommit.run(
                                () -> {
                                    coordinator.cancel(scope, requiredRunId, "AGENT_RUN_CANCELLED");
                                    jobControl.cancel(scope.tenantId(), scope.sourceAppId(), result.run().asyncJobId());
                                });
                    }
                    return result;
                });
    }
}
