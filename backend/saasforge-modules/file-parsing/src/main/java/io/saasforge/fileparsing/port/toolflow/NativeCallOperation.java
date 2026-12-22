package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;

/** Registered capability adapter. prepare/verify use its own ledger and perform no external I/O. */
public interface NativeCallOperation {
    record Preparation(NativeReference reference, boolean dispatchGranted) {
        public Preparation { java.util.Objects.requireNonNull(reference); }
    }
    String nativeKind();
    io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant requiredGrant();
    /** Joins the short owner transaction and persists uncertainty before returning a real native ID. */
    Preparation prepare(String callIdentity, NativeCallPlan plan);
    /** Verifies tenant/App, exact immutable input, target, identity and original deadline in the native ledger. */
    void verify(NativeReference reference, String callIdentity, NativeCallPlan plan);
    /** Runs outside the Flow transaction and persists its native outcome before returning. */
    NativeCallOutcome dispatch(NativeReference reference, NativeCallPlan plan);
    /** Reads authoritative native facts; it must never dispatch or retry. */
    NativeCallOutcome lookup(NativeReference reference, NativeCallPlan plan);
}
