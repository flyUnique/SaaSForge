package io.saasforge.workflow.port.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

@FunctionalInterface
public interface WorkflowNodeExecutorResolver {

    Optional<WorkflowNodeExecutor> resolve(WorkflowNodeTemplate node);

    static WorkflowNodeExecutorResolver empty() {
        return node -> Optional.empty();
    }

    static WorkflowNodeExecutorResolver composite(List<WorkflowNodeExecutorResolver> resolvers) {
        List<WorkflowNodeExecutorResolver> copied = List.copyOf(
                Objects.requireNonNull(resolvers, "resolvers must not be null")
        );
        return node -> {
            Objects.requireNonNull(node, "node must not be null");
            for (WorkflowNodeExecutorResolver resolver : copied) {
                Optional<WorkflowNodeExecutor> executor = Objects.requireNonNull(
                        resolver.resolve(node),
                        "executor resolver result must not be null"
                );
                if (executor.isPresent()) {
                    return executor;
                }
            }
            return Optional.empty();
        };
    }
}
