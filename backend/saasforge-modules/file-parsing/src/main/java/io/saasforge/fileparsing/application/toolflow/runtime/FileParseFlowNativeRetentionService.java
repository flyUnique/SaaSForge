package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeRetentionProbe;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadOnlyNativeInspection;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import java.util.Objects;

/** Original ledgers are readable after cancellation. Observing a known effect never grants a new dispatch or acceptance. */
public final class FileParseFlowNativeRetentionService implements FileParseFlowNativeRetentionProbe {
    private final FileParseFlowRecoveryRepository facts;
    private final FileParseFlowReadOnlyNativeInspection inspection;
    public FileParseFlowNativeRetentionService(FileParseFlowRecoveryRepository facts,FileParseFlowReadOnlyNativeInspection inspection) {
        this.facts=Objects.requireNonNull(facts);this.inspection=Objects.requireNonNull(inspection);
    }
    @Override public boolean hasUnresolved(FileParseFlowRunRef flow) {
        long after=0;int count=0;
        try {
            while(count<=150000) {
                var page=facts.nativeCallsForFlow(flow,after,100);
                if(page.isEmpty()) return false;
                count+=page.size();if(count>150000) return true;
                for(var candidate:page) {
                    if(!candidate.run().id().equals(flow.runId())||!candidate.run().owner().scope().equals(flow.scope())
                            ||candidate.preparations().isEmpty()) return true;
                    for(var preparation:candidate.preparations()) {
                        var outcome=inspection.readOnly(candidate,preparation);
                        if(outcome==null||outcome instanceof NativeCallOutcome.Unknown||!outcome.reference().equals(preparation.reference())) return true;
                    }
                }
                long next=page.getLast().attempt().id();if(next<=after) return true;after=next;
                if(page.size()<100) return false;
            }
        } catch(RuntimeException unavailable) {return true;}
        return true;
    }
}
