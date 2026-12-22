package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.fileparsing.application.debug.FileParseDebugExecution;

/** Trusted dispatch identity. Source request IDs and independent debug owners cannot be interchanged. */
public record FileParseResourceContext(Long tenantId, Long sourceAppId, Long requestId, Long asyncJobId,
        String callIdentity, OwnerType ownerType, Long ownerId, FileParseDebugExecution debugExecution,
        io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowResourceOrigin flowOrigin) {
    public enum OwnerType { REQUEST, DEBUG_RUN, TOOL_DEBUG_RUN }
    public FileParseResourceContext(Long tenantId, Long sourceAppId, Long requestId, Long asyncJobId, String callIdentity) {
        this(tenantId, sourceAppId, requestId, asyncJobId, callIdentity, OwnerType.REQUEST, requestId, null);
    }
    public FileParseResourceContext(Long tenantId,Long sourceAppId,Long requestId,Long asyncJobId,String callIdentity,
            OwnerType ownerType,Long ownerId,FileParseDebugExecution debugExecution) {
        this(tenantId,sourceAppId,requestId,asyncJobId,callIdentity,ownerType,ownerId,debugExecution,null);
    }
    public FileParseResourceContext {
        if (tenantId == null || tenantId < 1 || sourceAppId == null || sourceAppId < 1
                || ownerType == null || ownerId == null || ownerId < 1 || asyncJobId == null || asyncJobId < 1
                || callIdentity == null || !callIdentity.matches("[A-Za-z0-9:._-]{1,200}"))
            throw new IllegalArgumentException("resource call requires trusted scope and stable identity");
        if (flowOrigin!=null) {
            if (ownerType==OwnerType.TOOL_DEBUG_RUN || debugExecution!=null || !tenantId.equals(flowOrigin.run().scope().tenantId()) || !sourceAppId.equals(flowOrigin.run().scope().sourceAppId())
                    || !asyncJobId.equals(flowOrigin.childJobId()) || !ownerId.equals(flowOrigin.resourceOwnerId()) || !java.util.Objects.equals(requestId,flowOrigin.requestId())
                    || (ownerType==OwnerType.DEBUG_RUN)!=(flowOrigin.owner() instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner))
                throw new IllegalArgumentException("Flow resource origin mismatch");
        } else if (ownerType == OwnerType.REQUEST && (!ownerId.equals(requestId) || debugExecution != null)
                || ownerType == OwnerType.DEBUG_RUN && (requestId != null || debugExecution == null
                || !ownerId.equals(debugExecution.runId()) || !asyncJobId.equals(debugExecution.asyncJobId())
                || !tenantId.equals(debugExecution.scope().tenantId()) || !sourceAppId.equals(debugExecution.scope().sourceAppId()))
                || ownerType == OwnerType.TOOL_DEBUG_RUN && (requestId != null || debugExecution != null))
            throw new IllegalArgumentException("resource owner identity mismatch");
    }
    public FileParseResourceContext withCallIdentity(String identity) {
        return new FileParseResourceContext(tenantId,sourceAppId,requestId,asyncJobId,identity,ownerType,ownerId,debugExecution,flowOrigin);
    }
    public static FileParseResourceContext forFlow(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot run,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NodeSnapshot node,io.saasforge.asynctask.core.AsyncJob job,String identity) {
        var scope=run.owner().scope();scope.requireSame(node.scope());
        if (!run.id().equals(node.flowRunId()) || !job.jobId().equals(node.currentJobId()) || !scope.tenantId().equals(job.tenantId()) || !scope.sourceAppId().equals(job.sourceAppId())
                || job.executionScope()!=io.saasforge.security.ExecutionScope.APP || job.status()!=io.saasforge.asynctask.core.AsyncJobStatus.RUNNING || job.attempts()<1)
            throw new IllegalArgumentException("Flow resource context requires its actual scoped child Job");
        var origin=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowResourceOrigin(run.owner(),
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(scope,run.id()),node.id(),job.jobId(),job.attempts());
        return new FileParseResourceContext(scope.tenantId(),scope.sourceAppId(),origin.requestId(),job.jobId(),identity,
                origin.requestId()==null?OwnerType.DEBUG_RUN:OwnerType.REQUEST,origin.resourceOwnerId(),null,origin);
    }
    public String executionReference() {
        if(ownerType==OwnerType.TOOL_DEBUG_RUN)return "async-job:"+asyncJobId+"/tool-debug-run:"+ownerId+"/call:"+callIdentity;
        return flowOrigin==null ? "async-job:"+asyncJobId+":file-parse-call:"+callIdentity
                : "async-job:"+asyncJobId+"/attempt:"+flowOrigin.childJobAttempt()+"/flow:"+flowOrigin.run().runId()+"/node:"+flowOrigin.nodeId()+"/call:"+callIdentity;
    }
    public static FileParseResourceContext forToolDebug(io.saasforge.fileparsing.port.tooldebug.ToolDebugContext execution,String identity) {
        execution.requireCurrent();var run=execution.run();var job=execution.job();var scope=run.scope();
        if(!run.asyncJobId().equals(job.jobId()) || !scope.tenantId().equals(job.tenantId()) || !scope.sourceAppId().equals(job.sourceAppId())
                || job.executionScope()!=io.saasforge.security.ExecutionScope.APP || job.status()!=io.saasforge.asynctask.core.AsyncJobStatus.RUNNING || job.attempts()<1)
            throw new IllegalArgumentException("TOOL_DEBUG_RESOURCE_ORIGIN_INVALID");
        return new FileParseResourceContext(scope.tenantId(),scope.sourceAppId(),null,job.jobId(),identity,OwnerType.TOOL_DEBUG_RUN,run.id(),null);
    }
}
