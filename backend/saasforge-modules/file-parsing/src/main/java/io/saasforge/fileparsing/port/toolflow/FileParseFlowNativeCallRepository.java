package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import java.util.Objects;

public interface FileParseFlowNativeCallRepository {
    record Reservation(NativeReference reference, NativeCallPlan nativePlan, String callIdentity, boolean dispatchGranted) {
        public Reservation {
            Objects.requireNonNull(reference); Objects.requireNonNull(nativePlan);
            if (callIdentity==null || !callIdentity.matches("[A-Za-z0-9:._-]{1,200}")) throw new IllegalArgumentException("native source identity is required");
        }
    }
    /** Fences and atomically binds native preparation to the actual attempt before any external effect. */
    Reservation reserve(FileParseFlowNodeLease lease, NativeCallPlan plan, NativeCallOperation operation);
    /** Immutable metadata receipt only. Native result persistence is owned by NativeCallOperation. */
    void observe(FileParseFlowNodeLease lease, Reservation reservation, NativeCallOutcome outcome);
}
