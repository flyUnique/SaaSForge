package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;

import java.util.Objects;

public final class WorkflowGraphCompiler {

    private final WorkflowGraphStructure structure;

    public WorkflowGraphCompiler() {
        this(WorkflowLoopReducerRegistry.empty());
    }

    public WorkflowGraphCompiler(WorkflowLoopReducerRegistry loopReducerRegistry) {
        this.structure = new WorkflowGraphStructure(Objects.requireNonNull(
                loopReducerRegistry,
                "loopReducerRegistry must not be null"
        ));
    }

    public CompiledWorkflowGraph compile(WorkflowTemplate template) {
        return structure.compile(template);
    }
}
