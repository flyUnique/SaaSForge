package io.saasforge.fileparsing.application.flow;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending;
import io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import java.util.List;

/** Stage boundaries retain genuine owned Flow anchors while native ROOT/REPAIR work remains. */
public final class FileParseUnitBatches {
    private FileParseUnitBatches() { }
    public static List<FileParseUnitSnapshot> requireComplete(FileParseUnitBatchResult result) {
        if (result instanceof FileParseUnitBatchResult.Complete complete) return complete.units();
        if(result instanceof FileParseUnitBatchResult.Frontier frontier)
            throw new FileParseFlowPending(frontier.nextRunAt(),"UNIT_FLOW_FRONTIER",frontier.flows());
        var pending = (FileParseUnitBatchResult.Pending) result;
        throw new FileParseFlowPending(pending.nextRunAt(), "UNIT_FLOW_NODES",
                pending.waiting().stream().map(unit -> unit.flowSupervision().flow()).distinct().toList());
    }
}
