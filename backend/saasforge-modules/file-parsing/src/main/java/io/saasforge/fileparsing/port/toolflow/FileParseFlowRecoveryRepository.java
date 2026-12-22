package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import java.util.List;
import java.util.Map;

public interface FileParseFlowRecoveryRepository {
    record NativePreparation(Long decisionId,NativeCallPlan plan,FileParseFlowRuntimeRecords.NativeReference reference,String callIdentity) { }
    record Candidate(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseFlowRuntimeRecords.AttemptSnapshot attempt,List<NativePreparation> preparations) {
        public Candidate {preparations=List.copyOf(preparations);}
    }
    List<Candidate> candidates(FileParseFlowRunRef run,FlowExecutionAuthority authority);
    List<Candidate> nativeCallsForRequest(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope scope,Long requestId,long afterAttemptId,int limit);
    List<Candidate> nativeCallsForFlow(FileParseFlowRunRef run,long afterAttemptId,int limit);
    boolean recover(Candidate candidate,FlowExecutionAuthority authority,FileParseFlowPlan frozenPlan,FileParseToolDescriptor descriptor,
            Map<Long,NativeCallOutcome> authoritativeOutcomes);
}
