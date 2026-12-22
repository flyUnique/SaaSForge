package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import java.util.Objects;

/** Constructed by an authorized native Stage/UNIT/Debug entry, never a client transport DTO. */
public record FileParseFlowAdmission(FileParseFlowOwner owner,FileParseFlowPlan plan,FileParseFlowInputSnapshot input,FileParseFlowExecutionWindow window) {
    public FileParseFlowAdmission {
        Objects.requireNonNull(owner);Objects.requireNonNull(plan);Objects.requireNonNull(input);Objects.requireNonNull(window);
        if(owner.toolStage()!=plan.stageCode() || owner.kind()!=FileParseFlowOwner.Kind.DEBUG_CASE && input.definition().kind()!=FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE)
            throw new IllegalArgumentException("flow admission has an invalid native owner");
    }
}
