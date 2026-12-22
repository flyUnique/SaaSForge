package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** A pre-admitted CPU invocation, without File/provider ports or another executor/pool. */
public final class FileParseFlowPureInvocation implements FileParseFlowToolInvocationPort {
    private final FileParseResourceAdmission resources;
    private final FileParseResourcePolicy cpu;
    private final FileParseResourceCalls runner;
    public FileParseFlowPureInvocation(FileParseResourceAdmission resources,FileParseResourcePolicy cpu,FileParseResourceCalls runner) {
        this.resources=Objects.requireNonNull(resources);this.cpu=Objects.requireNonNull(cpu);this.runner=Objects.requireNonNull(runner);
    }
    @Override public Prepared prepare(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool tool,FileParseToolInput input,AsyncJob job,Instant deadline) {
        if(tool.descriptor().effectClass()!=FileParseToolDescriptor.EffectClass.PURE || !input.artifacts().isEmpty() || deadline.isAfter(run.deadline()))throw invalid();
        var context=FileParseResourceContext.forFlow(run,node,job,"pure-cpu:"+node.id()+":"+(node.currentAttempt()+1));
        var permit=Objects.requireNonNull(resources.tryAcquire(context,cpu,deadline));
        String inputDigest=CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(input));
        String toolDigest=FileParseFlowCompiler.descriptorDigest(tool.descriptor());
        return new Prepared() {
            private boolean executed,closed;
            private final AtomicBoolean finished=new AtomicBoolean();
            public FileParseToolInput input() {return input;}
            public FileParseToolResult execute(FileParseFlowNodeLease lease) {
                if(executed || closed || TransactionSynchronizationManager.isActualTransactionActive() || !lease.node().run().scope().equals(run.owner().scope())
                        || !lease.node().run().runId().equals(run.id()) || !lease.node().nodeId().equals(node.id())
                        || !lease.authority().childJobId().equals(job.jobId()) || lease.authority().childJobAttempt()!=job.attempts()
                        || lease.authority().ownerGeneration()!=run.ownerGeneration() || lease.authority().flowGeneration()!=run.generation()
                        || !lease.authority().parentJobId().equals(run.parentJobId()) || lease.authority().executionWindowNo()!=run.executionWindowNo()
                        || !lease.authority().leaseUntil().equals(deadline) || !lease.authority().inputDigest().equals(inputDigest) || !lease.authority().toolDigest().equals(toolDigest))throw invalid();
                executed=true;
                return runner.executeAdmitted(deadline,()->{
                    try {return tool.execute(input,new FileParseToolExecutionContext.Pure());}
                    finally {finished.set(true);}
                });
            }
            public boolean completedForAdmission() {return !executed || finished.get();}
            public void close() {
                if(closed)return;closed=true;resources.release(permit,!executed || finished.get());
            }
        };
    }
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_PURE_INVOCATION_ORIGIN_INVALID");}
}
