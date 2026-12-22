package io.saasforge.fileparsing.application.toolflow.runtime.control;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import java.util.List;

public final class SequenceControl {
    public int frontier(List<FileParseFlowRuntimeRecords.NodeFact> children) {
        for(int i=0;i<children.size();i++) if(children.get(i)==null || children.get(i).node().state()!=FileParseFlowNodeState.SUCCEEDED)return i;
        return children.size();
    }
}
