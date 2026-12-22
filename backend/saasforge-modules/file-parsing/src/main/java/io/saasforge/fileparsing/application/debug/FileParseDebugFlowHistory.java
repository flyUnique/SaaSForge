package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import java.util.ArrayList;
import java.util.List;

/** Shared bounded history traversal and canonical technical-stage slot semantics. No execution authority is granted. */
final class FileParseDebugFlowHistory {
    private FileParseDebugFlowHistory() { }
    static List<FileParseFlowRuntimeRecords.FlowRunSnapshot> read(FileParseFlowRunRepository flows,FileParseFlowScope scope,Long runId,Long caseId) {
        var history=new ArrayList<FileParseFlowRuntimeRecords.FlowRunSnapshot>();long after=0;
        for(;;) {
            var page=flows.debugCase(scope,runId,caseId,after,100);
            if(page.size()>100 || history.size()+page.size()>FileParseDebugRepository.MAXIMUM_FLOW_SLOTS)throw invalid();
            for(var graph:page) {
                if(graph.id()<=after || !(graph.owner() instanceof FileParseFlowOwner.DebugOwner owner) || !owner.scope().equals(scope)
                        || !owner.runId().equals(runId) || !owner.runCaseId().equals(caseId))throw invalid();
                after=graph.id();history.add(graph);
            }
            if(page.size()<100)return List.copyOf(history);
        }
    }
    static FileParseFlowOwner.Purpose purpose(FileParseDebugRecords.Mode mode,FileParseStageCode stage) {
        if(stage==FileParseStageCode.EXTRACT)return FileParseFlowOwner.Purpose.INITIAL_EXTRACT;
        if(mode==FileParseDebugRecords.Mode.RULE_REPLAY && List.of(FileParseStageCode.CLEAN,FileParseStageCode.MAP,FileParseStageCode.AGGREGATE).contains(stage))
            return FileParseFlowOwner.Purpose.RULE_REPLAY;
        return FileParseFlowOwner.Purpose.STAGE;
    }
    private static IllegalStateException invalid(){return new IllegalStateException("DEBUG_FLOW_HISTORY_INVALID");}
}
