package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutor;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class WorkflowWaitNodeExecutorResolver implements WorkflowNodeExecutorResolver {
    private final Clock clock;
    public WorkflowWaitNodeExecutorResolver(Clock clock) { this.clock = Objects.requireNonNull(clock, "clock"); }

    @Override
    public Optional<WorkflowNodeExecutor> resolve(WorkflowNodeTemplate node) {
        if (node.nodeType() != WorkflowNodeType.WAIT) { return Optional.empty(); }
        WorkflowWaitConfig config = WorkflowWaitConfig.parse(node.config());
        return Optional.of(context -> {
            Instant activation = Objects.requireNonNull(context.activatedAt(), "WAIT requires persisted activation time");
            Instant resume = config.resumeAt(activation);
            if (config.mode() == WorkflowWaitConfig.Mode.SIGNAL) {
                String correlation = "workflow:" + context.workflowInstanceId() + ":node:" + context.nodeRunId();
                return new WorkflowNodeExecutionResult.WaitingSignal(config.signalType(), correlation, config.inputSchema(), resume);
            }
            if (!resume.isAfter(clock.instant())) {
                return new WorkflowNodeExecutionResult.Succeeded(context.inputRefs(), List.of("success"), Map.of());
            }
            return new WorkflowNodeExecutionResult.WaitingTimer(config.mode(), resume);
        });
    }
}
