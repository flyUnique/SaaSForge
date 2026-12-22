package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;

/** Prepare authorizes declared sources and admits resources before claim, without external execution. */
@FunctionalInterface
public interface FileParseFlowToolInvocationPort {
    /** Only server-registered actual factories grant this exact owner/Tool coordinate. */
    default boolean supports(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind owner,
            io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef tool) {return false;}
    /** Pure metadata policy reduction, evaluated once before owner/Flow/provider admission or logical claim. */
    default java.time.Instant deadline(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool tool,FileParseToolInput input,AsyncJob actualJob,java.time.Instant startedAt,java.time.Instant latest) {return latest;}
    Prepared prepare(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool tool,FileParseToolInput input,AsyncJob actualJob,java.time.Instant toolDeadline);
    interface Prepared extends AutoCloseable {
        FileParseToolInput input();
        FileParseToolResult execute(FileParseFlowNodeLease lease);
        /** False while admitted work may still be running after the caller timed out or was interrupted. */
        default boolean completedForAdmission() {return true;}
        @Override void close();
    }
    /** Resource admission may wrap this local PURE executor; it supplies no ports or implicit sources. */
    static FileParseFlowToolInvocationPort pure() {
        return (run,node,tool,input,job,deadline) -> {
            if(tool.descriptor().effectClass()!=FileParseToolDescriptor.EffectClass.PURE || !input.artifacts().isEmpty())throw new IllegalArgumentException("FLOW_PURE_INVOCATION_REQUIRED");
            return new Prepared() {
                public FileParseToolInput input() { return input; }
                public FileParseToolResult execute(FileParseFlowNodeLease lease) { return tool.execute(input,new FileParseToolExecutionContext.Pure()); }
                public void close() { }
            };
        };
    }
}
