package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import java.util.Map;

/** Read-only actual metadata resolution for every static non-pure node, including all conditional/backup branches. */
@FunctionalInterface
public interface FileParseFlowTargetBindingPort {
    Map<String, FileParseFlowToolTargetBinding> qualify(FileParseFlowCompileRequest request, FileParseFlowPlan structuralPlan);
    default boolean matchesPinned(FileParseFlowCompileRequest request, FileParseFlowPlan plan) {
        return qualify(request, plan).equals(plan.targetBindings());
    }

    static FileParseFlowTargetBindingPort unavailable() { return (request, plan) -> Map.of(); }
}
