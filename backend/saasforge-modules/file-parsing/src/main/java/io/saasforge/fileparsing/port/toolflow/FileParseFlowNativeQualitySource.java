package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import java.math.BigDecimal;

/** Registered owning-ledger observations; returned Tool JSON is never a confidence authority. */
public interface FileParseFlowNativeQualitySource {
    String nativeKind();
    NativeMetrics observe(FileParseFlowRecoveryRepository.Candidate candidate,
            FileParseFlowRecoveryRepository.NativePreparation preparation,NativeCallOutcome.KnownReturned known);
    record NativeMetrics(int textLength,BigDecimal confidence) {
        public NativeMetrics {
            if(textLength<0 || confidence!=null && (confidence.signum()<0 || confidence.compareTo(BigDecimal.ONE)>0))
                throw new IllegalArgumentException("invalid original native quality observation");
        }
    }
}
