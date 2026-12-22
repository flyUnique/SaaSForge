package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeJobPayload;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeSchedulingPort;
import io.saasforge.security.PrincipalType;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

/** THREAD dispatch occurs after commit; durable scanning recovers lost or rejected wakeups. */
public final class FileParseFlowNodeJobSubmission implements FileParseFlowNodeSchedulingPort {
    private final AsyncJobService jobs;
    private final Clock clock;
    public FileParseFlowNodeJobSubmission(AsyncJobService jobs,Clock clock) { this.jobs=Objects.requireNonNull(jobs);this.clock=Objects.requireNonNull(clock); }
    @Override public Long ensureNodeJob(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node) {
        run.owner().scope().requireSame(node.scope());
        if(!node.flowRunId().equals(run.id()))throw new IllegalArgumentException("node Job belongs to another Flow");
        var timeout=Duration.between(clock.instant(),run.deadline());if(timeout.isZero() || timeout.isNegative())throw new IllegalStateException("FLOW_DEADLINE_EXCEEDED");
        String key="fp-flow-node:"+run.id()+"/"+run.generation()+"/"+run.executionWindowNo()+"/"+node.id()+"/"+node.activationNo();
        var command=new SubmitAsyncJobCommand(node.scope().tenantId(),node.scope().sourceAppId(),FileParseFlowNodeAsyncJobHandler.JOB_TYPE,"FILE_PARSE_FLOW_NODE",node.id().toString(),
                new FileParseFlowNodeJobPayload(run.id(),node.id()).toPayload(),3,key,AsyncJobTriggerMode.THREAD,0,null);
        var requester=new AsyncJobRequester(PrincipalType.valueOf(run.requester().actorType()),run.requester().actorId());
        return jobs.submitOrGetWithDeadline(command,requester,run.deadline()).jobId();
    }
}
