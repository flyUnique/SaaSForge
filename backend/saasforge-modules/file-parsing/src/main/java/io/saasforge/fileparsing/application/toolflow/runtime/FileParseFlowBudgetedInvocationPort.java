package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.time.Instant;
import java.util.Objects;

/** Owner, Flow and provider/CPU admission compose before the logical attempt claim, without waiting on a nested pool. */
public final class FileParseFlowBudgetedInvocationPort implements FileParseFlowToolInvocationPort {
    private final FileParseResourceAdmission admission;
    private final FileParseFlowToolInvocationPort delegate;
    private final int concurrency;
    private final long policyGeneration;
    public FileParseFlowBudgetedInvocationPort(FileParseResourceAdmission admission,FileParseFlowToolInvocationPort delegate,int concurrency,long policyGeneration) {
        this.admission=Objects.requireNonNull(admission);this.delegate=Objects.requireNonNull(delegate);
        if (concurrency<1 || concurrency>32 || policyGeneration<1)throw new IllegalArgumentException("invalid owner budget policy");
        this.concurrency=concurrency;this.policyGeneration=policyGeneration;
    }
    @Override public boolean supports(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind owner,
            io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef tool) {return delegate.supports(owner,tool);}
    @Override public Instant deadline(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool tool,FileParseToolInput input,AsyncJob actualJob,Instant startedAt,Instant latest) {
        return delegate.deadline(run,node,tool,input,actualJob,startedAt,latest);
    }
    @Override public Prepared prepare(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool tool,FileParseToolInput input,AsyncJob actualJob,Instant deadline) {
        if (deadline.isAfter(run.deadline())) throw new IllegalArgumentException("Tool admission exceeds its original window");
        int flowLimit=run.planSnapshot().json().path("limits").path("maximumConcurrency").asInt(0);
        if (flowLimit<1 || flowLimit>32)throw new IllegalArgumentException("frozen Flow concurrency is unavailable");
        var context=FileParseResourceContext.forFlow(run,node,actualJob,"node:"+node.id()+":attempt:"+(node.currentAttempt()+1));
        var owner=Objects.requireNonNull(admission.tryAcquireOwner(context,concurrency,policyGeneration,deadline));
        FileParseResourcePermit flow;
        try {flow=Objects.requireNonNull(admission.tryAcquireFlow(context,flowLimit,policyGeneration,deadline));}
        catch (RuntimeException unavailable) {admission.release(owner,true);throw unavailable;}
        Prepared prepared;
        try {prepared=Objects.requireNonNull(delegate.prepare(run,node,tool,input,actualJob,deadline));}
        catch (RuntimeException unavailable) {admission.release(flow,true);admission.release(owner,true);throw unavailable;}
        return new Prepared() {
            private boolean executed,closed,known=true;
            public FileParseToolInput input() {return prepared.input();}
            public FileParseToolResult execute(FileParseFlowNodeLease lease) {
                if (executed || closed)throw new IllegalStateException("FLOW_INVOCATION_ALREADY_USED");executed=true;
                known=tool.descriptor().effectClass()==FileParseToolDescriptor.EffectClass.PURE || tool.descriptor().effectClass()==FileParseToolDescriptor.EffectClass.READ_ONLY_BUSINESS;
                var result=prepared.execute(lease);known=result.failure()==null || result.failure().kind()!=FileParseToolResult.FailureKind.UNKNOWN;return result;
            }
            public boolean completedForAdmission() {return known && prepared.completedForAdmission();}
            public void close() {
                if (closed)return;closed=true;
                try {prepared.close();}finally {
                    try {admission.release(flow,completedForAdmission());}finally {admission.release(owner,completedForAdmission());}
                }
            }
        };
    }
}
