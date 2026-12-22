package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeInspectionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeReadiness;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import java.util.Objects;

public final class FileParseFlowNativeReadinessService implements FileParseFlowNativeReadiness {
    private final FileParseFlowRecoveryRepository repository;
    private final FileParseFlowNativeInspectionPort inspection;
    public FileParseFlowNativeReadinessService(FileParseFlowRecoveryRepository repository,FileParseFlowNativeInspectionPort inspection) {
        this.repository=Objects.requireNonNull(repository);this.inspection=Objects.requireNonNull(inspection);
    }
    @Override public boolean isReady(FileParseFlowScope scope,Long requestId) {
        Objects.requireNonNull(scope);io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(requestId);
        try {
            long afterAttemptId=0;
            for(;;) {
                var calls=repository.nativeCallsForRequest(scope,requestId,afterAttemptId,100);
                for(var candidate:calls) {
                    if(candidate.attempt().id()<=afterAttemptId)return false;
                    afterAttemptId=candidate.attempt().id();
                    if(candidate.preparations().isEmpty())return false;
                    for(var preparation:candidate.preparations()) {
                        var outcome=inspection.inspect(candidate,preparation);
                        if(outcome==null || !outcome.reference().equals(preparation.reference()) || outcome instanceof NativeCallOutcome.Unknown)return false;
                    }
                }
                if(calls.size()<100)return true;
            }
        } catch(RuntimeException unavailable) {return false;}
    }
}
