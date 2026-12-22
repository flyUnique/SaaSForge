package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Exact server-side executor directory. A software Tool descriptor alone never grants an owning native invocation. */
public final class FileParseFlowInvocationRouter implements FileParseFlowToolInvocationPort {
    private record Key(FileParseFlowOwner.Kind owner,ToolRef tool) { }
    private final Map<Key,FileParseFlowToolInvocationPort> executors;
    public FileParseFlowInvocationRouter(Collection<io.saasforge.fileparsing.port.toolflow.FileParseFlowInvocationFactory.Registration> registrations) {
        var values=new HashMap<Key,FileParseFlowToolInvocationPort>();var codes=new java.util.HashSet<String>();
        for(var registration:registrations) {
            if(!codes.add(registration.code()))throw new IllegalArgumentException("FLOW_INVOCATION_REGISTRATION_DUPLICATE");
            for(var owner:registration.owners())for(var tool:registration.tools())
                if(values.putIfAbsent(new Key(owner,tool),registration.executor())!=null)throw new IllegalArgumentException("FLOW_TOOL_INVOCATION_AMBIGUOUS");
        }
        executors=Map.copyOf(values);
    }
    public boolean supports(FileParseFlowOwner.Kind owner,ToolRef tool) {return executors.containsKey(new Key(owner,tool));}
    private FileParseFlowToolInvocationPort require(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseTool tool) {
        var descriptor=tool.descriptor();var executor=executors.get(new Key(run.owner().kind(),new ToolRef(descriptor.code(),descriptor.version())));
        if(executor==null)throw new IllegalStateException("FLOW_TOOL_INVOCATION_UNAVAILABLE");return executor;
    }
    @Override public Instant deadline(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool tool,FileParseToolInput input,AsyncJob job,Instant start,Instant latest) {
        return require(run,tool).deadline(run,node,tool,input,job,start,latest);
    }
    @Override public Prepared prepare(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool tool,FileParseToolInput input,AsyncJob job,Instant deadline) {
        return require(run,tool).prepare(run,node,tool,input,job,deadline);
    }
}
