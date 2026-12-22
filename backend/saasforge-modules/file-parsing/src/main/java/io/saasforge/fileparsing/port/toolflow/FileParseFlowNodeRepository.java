package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;

/** All mutations revalidate the real owner under its lock. */
public interface FileParseFlowNodeRepository {
    FileParseFlowRuntimeRecords.NodeSnapshot activate(FileParseFlowRunRef run,String path,String instanceKey,Long parentNodeId,
            String itemKey,Integer order,io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind kind,Long jobId,String executionRef);
    java.util.Optional<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease> claim(
            io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef node,io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority authority,java.time.Clock time);
    java.util.Optional<FileParseFlowRuntimeRecords.NodeSnapshot> find(io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef node);
    java.util.List<FileParseFlowRuntimeRecords.NodeSnapshot> children(FileParseFlowRunRef run,Long parentNodeId,int offset,int limit);
}
