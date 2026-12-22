package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;

/** All mutations revalidate the real owner under its lock. */
public interface FileParseFlowItemRepository {
    void freeze(io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef foreachNode,java.util.List<FileParseFlowRuntimeRecords.ManifestItem> manifest);
    java.util.List<FileParseFlowRuntimeRecords.ManifestItem> page(io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef foreachNode,int offset,int limit);
}
