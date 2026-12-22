package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutor;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

public final class WorkflowApprovalNodeExecutorResolver implements WorkflowNodeExecutorResolver {
    private final Clock clock;

    public WorkflowApprovalNodeExecutorResolver(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public Optional<WorkflowNodeExecutor> resolve(WorkflowNodeTemplate node) {
        Objects.requireNonNull(node, "node must not be null");
        if (node.nodeType() != WorkflowNodeType.APPROVAL) { return Optional.empty(); }
        return Optional.of(context -> {
            WorkflowApprovalConfig config = WorkflowApprovalConfig.parse(context.nodeConfig());
            return new WorkflowNodeExecutionResult.WaitingApproval(config.policy(), config.assigneePolicy(),
                    config.decisionSchema(), config.deadlineAt(context.activatedAt()));
        });
    }
}
