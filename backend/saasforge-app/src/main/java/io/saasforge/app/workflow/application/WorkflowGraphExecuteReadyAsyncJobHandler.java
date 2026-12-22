package io.saasforge.app.workflow.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.security.ExecutionScope;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.workflow.core.runtime.ExecuteReadyGraphNodesCommand;
import io.saasforge.workflow.core.runtime.ExpireDueWorkflowApprovalsCommand;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import io.saasforge.workflow.core.runtime.RescheduleDueGraphRetriesCommand;
import io.saasforge.workflow.core.runtime.WorkflowRuntimeException;

import java.util.Map;
import java.util.Objects;

public class WorkflowGraphExecuteReadyAsyncJobHandler implements AsyncJobHandler {

    private static final int MAX_EXECUTIONS_CAP = 100;
    private static final String INVALID_PAYLOAD = "WORKFLOW_GRAPH_JOB_PAYLOAD_INVALID";

    private final GraphWorkflowEngine graphWorkflowEngine;

    public WorkflowGraphExecuteReadyAsyncJobHandler(GraphWorkflowEngine graphWorkflowEngine) {
        this.graphWorkflowEngine = Objects.requireNonNull(graphWorkflowEngine, "graphWorkflowEngine must not be null");
    }

    @Override
    public String jobType() {
        return AsyncTaskWorkflowGraphExecutionScheduler.JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        try {
            Long workflowInstanceId = parseWorkflowInstanceId(job);
            int maxExecutions = parseMaxExecutions(job.payload());
            if (job.sourceAppId() == null || !job.sourceAppId().equals(
                    graphWorkflowEngine.templateForRun(job.tenantId(), workflowInstanceId).appId())) {
                return AsyncJobResult.permanentFailure(INVALID_PAYLOAD);
            }
            var existingFailure = graphWorkflowEngine.terminalFailureCode(job.sourceAppId(), job.tenantId(), workflowInstanceId);
            if (existingFailure.isPresent()) { return AsyncJobResult.permanentFailure(existingFailure.orElseThrow()); }
            graphWorkflowEngine.recoverExpiredAttempts(job.tenantId(), workflowInstanceId, maxExecutions);
            graphWorkflowEngine.expireDueWaits(job.tenantId(), workflowInstanceId, maxExecutions);
            int rescheduledRetries = graphWorkflowEngine.rescheduleDueRetries(
                    new RescheduleDueGraphRetriesCommand(job.tenantId(), workflowInstanceId, maxExecutions)
            );
            int expiredApprovals = graphWorkflowEngine.expireDueApprovals(
                    new ExpireDueWorkflowApprovalsCommand(job.tenantId(), workflowInstanceId, maxExecutions)
            );
            int executedNodes = graphWorkflowEngine.executeReadyNodes(
                    new ExecuteReadyGraphNodesCommand(job.tenantId(), workflowInstanceId, maxExecutions)
            );
            Map<String, Object> result = Map.of(
                    "workflowInstanceId", String.valueOf(workflowInstanceId),
                    "rescheduledRetryCount", rescheduledRetries,
                    "expiredApprovalCount", expiredApprovals,
                    "executedNodeCount", executedNodes
            );
            var failure = graphWorkflowEngine.terminalFailureCode(job.sourceAppId(), job.tenantId(), workflowInstanceId);
            if (failure.isPresent()) { return AsyncJobResult.permanentFailure(failure.orElseThrow()); }
            return graphWorkflowEngine.nextExecutionAt(job.sourceAppId(), job.tenantId(), workflowInstanceId)
                    .map(nextRunAt -> AsyncJobResult.rescheduleAt(nextRunAt, result))
                    .orElseGet(() -> AsyncJobResult.success(result));
        } catch (WorkflowRuntimeException ex) {
            if ("WORKFLOW_EXECUTOR_UNAVAILABLE".equals(ex.errorCode())) {
                return AsyncJobResult.permanentFailure(ex.errorCode());
            }
            throw ex;
        } catch (IllegalArgumentException ex) {
            return AsyncJobResult.permanentFailure(INVALID_PAYLOAD);
        }
    }

    private Long parseWorkflowInstanceId(AsyncJob job) {
        Long parsed = LongValueContract.positiveString(job.payload().get("workflowInstanceId"), "workflowInstanceId");
        if (job.executionScope() != ExecutionScope.APP
                || !AsyncTaskWorkflowGraphExecutionScheduler.BIZ_TYPE.equals(job.bizType())
                || !parsed.toString().equals(job.bizId())) {
            throw new IllegalArgumentException("workflowInstanceId requires its exact business reference and App scope");
        }
        return parsed;
    }

    private int parseMaxExecutions(Map<String, Object> payload) {
        if (!(payload.get("maxExecutions") instanceof Integer maximum)
                || maximum < 1 || maximum > MAX_EXECUTIONS_CAP) {
            throw new IllegalArgumentException("maxExecutions must explicitly be an integer in range");
        }
        return maximum;
    }
}
