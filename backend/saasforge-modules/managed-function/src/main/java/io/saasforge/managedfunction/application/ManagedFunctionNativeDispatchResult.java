package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker.ManagedFunctionInvocationOutcome;
import java.util.Objects;

/** Transport provenance is retained for native callers. A function-level FAILED envelope proves no absence of effects. */
public record ManagedFunctionNativeDispatchResult(Certainty certainty,ManagedFunctionInvokeResult result) {
    public enum Certainty { RETURNED, REJECTED_BEFORE_EXECUTION, ACCEPTED, UNKNOWN }
    public ManagedFunctionNativeDispatchResult {
        Objects.requireNonNull(certainty); Objects.requireNonNull(result);
        if(certainty==Certainty.RETURNED && result.executionStatus()!=ExecutionStatus.COMPLETED
                || certainty==Certainty.REJECTED_BEFORE_EXECUTION && result.executionStatus()!=ExecutionStatus.FAILED
                || certainty==Certainty.ACCEPTED && result.executionStatus()!=ExecutionStatus.ACCEPTED)
            throw new IllegalArgumentException("FUNCTION_NATIVE_DISPATCH_RESULT_INVALID");
    }
    static ManagedFunctionNativeDispatchResult observed(ManagedFunctionInvokeResult result,ManagedFunctionInvocationOutcome transport) {
        Certainty certainty;
        if(transport instanceof ManagedFunctionInvocationOutcome.Rejected) certainty=Certainty.REJECTED_BEFORE_EXECUTION;
        else if(transport instanceof ManagedFunctionInvocationOutcome.AcceptanceUnknown) certainty=Certainty.UNKNOWN;
        else if(transport instanceof ManagedFunctionInvocationOutcome.Accepted) certainty=Certainty.ACCEPTED;
        else certainty=result.executionStatus()==ExecutionStatus.COMPLETED?Certainty.RETURNED:Certainty.UNKNOWN;
        return new ManagedFunctionNativeDispatchResult(certainty,result);
    }
    public static ManagedFunctionNativeDispatchResult returned(ManagedFunctionInvokeResult result) {return new ManagedFunctionNativeDispatchResult(Certainty.RETURNED,result);}
    public static ManagedFunctionNativeDispatchResult unknown(ManagedFunctionInvokeResult result) {return new ManagedFunctionNativeDispatchResult(Certainty.UNKNOWN,result);}
}
