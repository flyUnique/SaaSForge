package io.saasforge.fileparsing.application.toolflow.runtime.control;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import java.util.Collection;

public final class ParallelControl {
    public boolean hasStartedUnfinished(Collection<FileParseFlowRuntimeRecords.NodeFact> descendants) {
        return descendants.stream().anyMatch(f -> switch(f.node().state()) {
            case RUNNING,WAITING_CALLBACK -> true;
            default -> false;
        });
    }
    public boolean hasUnknown(Collection<FileParseFlowRuntimeRecords.NodeFact> descendants) {
        return descendants.stream().anyMatch(f -> f.node().state()==FileParseFlowNodeState.BLOCKED_UNKNOWN);
    }
}
