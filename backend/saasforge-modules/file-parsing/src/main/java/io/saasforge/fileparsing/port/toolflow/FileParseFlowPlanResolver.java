package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;

/** Resolves the exact native frozen definition and StageContract; no latest-version lookup. */
public interface FileParseFlowPlanResolver {
    Resolved resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run);
    record Resolved(FileParseFlowPlan plan,boolean emptyCollectionAllowed,boolean collectOutcomesAllowed) {
        public Resolved { java.util.Objects.requireNonNull(plan); }
    }
}
