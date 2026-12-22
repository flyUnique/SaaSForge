package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.port.graph.WorkflowNodeDataContractProvider;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class WorkflowNodeDataContractResolver {

    private final List<WorkflowNodeDataContractProvider> providers;

    public WorkflowNodeDataContractResolver(Collection<? extends WorkflowNodeDataContractProvider> providers) {
        Objects.requireNonNull(providers, "providers must not be null");
        List<WorkflowNodeDataContractProvider> snapshot = new ArrayList<>(providers.size());
        for (WorkflowNodeDataContractProvider provider : providers) {
            snapshot.add(Objects.requireNonNull(provider, "providers must not contain null"));
        }
        this.providers = List.copyOf(snapshot);
    }

    public WorkflowNodeDataContract require(WorkflowNodeDataContractRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        WorkflowNodeDataContract resolved = null;
        boolean invalid = false;
        for (WorkflowNodeDataContractProvider provider : providers) {
            try {
                Optional<WorkflowNodeDataContract> candidate = provider.resolve(request);
                if (candidate == null) {
                    invalid = true;
                } else if (candidate.isPresent()) {
                    if (resolved == null) {
                        resolved = candidate.get();
                    } else {
                        invalid = true;
                    }
                }
            } catch (RuntimeException ignored) {
                invalid = true;
            }
        }
        if (invalid || resolved == null) {
            throw new WorkflowDataSchemaUnavailableException();
        }
        return resolved;
    }
}
